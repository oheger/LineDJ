/*
 * Copyright 2015-2026 The Developers Team.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package de.oliver_heger.linedj.archive.server

import de.oliver_heger.linedj.FileTestHelper
import de.oliver_heger.linedj.archive.server.MediaFileResolver.FileResolverFunc
import de.oliver_heger.linedj.archive.server.content.{ArchiveCommands, ArchiveContentActor}
import de.oliver_heger.linedj.archive.server.model.ArchiveModel
import de.oliver_heger.linedj.server.common.{ConfigSupport, ServerConfig, ServerController}
import de.oliver_heger.linedj.shared.actors.ManagingActorFactory
import de.oliver_heger.linedj.shared.archive.media.MediaFileUri
import de.oliver_heger.linedj.shared.archive.metadata.{Checksums, MediaMetadata}
import de.oliver_heger.linedj.utils.SystemPropertyAccess
import org.apache.pekko.Done
import org.apache.pekko.actor.testkit.typed.scaladsl.ActorTestKit
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.actor.typed.{ActorRef, Behavior}
import org.apache.pekko.http.scaladsl.model.headers.*
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives.*
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.testkit.ScalatestRouteTest
import org.apache.pekko.stream.scaladsl.{FileIO, Source}
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach, OptionValues}

import java.nio.file.{Path, Paths}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Future, Promise}
import scala.util.Success

object RoutesSpec:
  /** The archive configuration used by tests per default. */
  private val TestArchiveServerConfig = ArchiveServerConfig(
    ArchiveServerConfig.DefaultActorTimeout,
    ()
  )

  /** A test configuration. */
  private val TestServerConfig = ServerConfig(8088, None)

  /** The ID of a test medium. */
  private val TestMediumID = Checksums.MediumChecksum("test-medium-id")

  /** The ID of a test media file. */
  private val TestMediaFileID = "test-file-id"

  /** The name of the test MP3 file that is used to test skipping ID3 data. */
  private val TestMp3File = "testID3v2Data.mp3"

  /** The relative URI of the test MP3 file. */
  private val TestMp3Uri = MediaFileUri("/medium/artist/album/song.mp3")

  /** The name of the test archive. */
  private val TestArchiveName = "VeryCoolMusic"

  /** The test timestamp of the last update. */
  private val TestUpdateTimestamp = ArchiveCommands.ArchiveUpdateTime(20260607143025L)

  /** The header with the test ETag. */
  private val TestETagHeader = ETag(TestUpdateTimestamp.timestamp.toString)

  /** A test download info object using the test properties. */
  private val TestDownloadInfo = ArchiveModel.MediaFileDownloadInfo(
    fileUri = TestMp3Uri,
    archiveName = TestArchiveName
  )

  /** The actual data content of the test MP3 file. */
  private val TestMp3Data = "Lorem ipsum dolor sit amet, consetetur sadipscing " +
    "elitr, sed diam nonumy eirmod tempor invidunt ut labore et dolore " +
    "magna aliquyam erat, sed diam voluptua. At vero eos et accusam et justo duo"

  /** A default dummy file resolver function. */
  private val DefaultFileResolverFunc: MediaFileResolver.FileResolverFunc = (_, _) =>
    Future.failed(new UnsupportedOperationException("Unexpected call."))

  /**
    * Returns complete metadata based on the given index.
    *
    * @param index the index
    * @return an object with metadata derived from the index
    */
  private def createMetadata(index: Int): MediaMetadata =
    MediaMetadata(
      title = Some("Title" + index),
      artist = Some("Artist" + index),
      album = Some("Album" + index),
      inceptionYear = Some(1970 + index),
      trackNumber = Some(index),
      duration = Some(100 + index),
      size = 1000 + index,
      checksum = "media-file-" + index
    )

  /**
    * Generates a given number of test songs for an album which consistent
    * metadata.
    *
    * @param album  the owning album
    * @param artist the artist to be set for the songs
    * @param count  the number of songs to generate
    * @return a list with the generated test songs
    */
  private def createSongsForAlbum(album: ArchiveModel.AlbumInfo, artist: String, count: Int): List[MediaMetadata] =
    (1 to count).map(createMetadata).map: meta =>
      meta.copy(
        artist = Some(artist),
        album = Some(album.albumName),
        inceptionYear = Some(1985)
      )
    .toList

  /**
    * Returns a test [[ArchiveModel.AlbumInfo]] object based on the given
    * index.
    *
    * @param index the index
    * @return the album info derived from this index
    */
  private def createAlbumInfo(index: Int): ArchiveModel.AlbumInfo =
    ArchiveModel.AlbumInfo("alb" + index, "Album" + index, "Artist" + index)
end RoutesSpec

/**
  * Test class for the routes of the archive server.
  */
class RoutesSpec extends AnyFlatSpec with BeforeAndAfterAll with BeforeAndAfterEach with Matchers
  with ScalatestRouteTest with OptionValues with FileTestHelper with ArchiveModel.ArchiveJsonSupport:
  /** The test kit for typed actors. */
  private val testKit = ActorTestKit()

  override protected def afterAll(): Unit =
    testKit.shutdownTestKit()
    super.afterAll()

  override protected def afterEach(): Unit =
    tearDownTestFile()
    super.afterEach()

  import RoutesSpec.*

  /**
    * Returns a [[Route]] to be tested based on the given content actor. This
    * function obtains the route from the [[ArchiveController]], so that the
    * controller method creating the route is tested as well.
    *
    * @param contentActor       the content actor to use
    * @param config             the optional server configuration
    * @param resolver           the optional function to resolve files
    * @param optAdditionalRoute additional routing logic
    * @return the [[Route]] for being tested
    */
  private def testRoute(contentActor: ActorRef[ArchiveContentActor.ArchiveContentCommand],
                        config: ArchiveServerConfig[Unit] = TestArchiveServerConfig,
                        resolver: MediaFileResolver.FileResolverFunc = DefaultFileResolverFunc,
                        optAdditionalRoute: Option[Route] = None): Route =
    val controller = new ArchiveController with SystemPropertyAccess:
      override type ArchiveConfig = Unit

      override type ArchiveContext = Unit

      override def fileResolverFunc(context: Context)
                                   (using services: ServerController.ServerServices): FileResolverFunc =
        context.config should be(config)
        resolver

      override val defaultConfigFileName: String = "irrelevant"

      override def archiveConfigLoader: ConfigSupport.ConfigLoader[Unit] = _ => Success(())

      override def createArchiveContext(context: ArchiveController.ArchiveServerContext[ArchiveConfig, ArchiveContext])
                                       (using services: ServerController.ServerServices): Future[ArchiveContext] =
        Future.successful(())

      override def customRoute(context: Context)
                              (using services: ServerController.ServerServices): Option[Route] =
        super.customRoute(context) shouldBe empty
        context.config should be(config)
        context.serverConfig should be(TestServerConfig)
        optAdditionalRoute

    val archiveServerContext = ArchiveController.ArchiveServerContext(
      contentActor = contentActor,
      config = config,
      archiveContext = ()
    )
    val context = ConfigSupport.ConfigSupportContext(
      serverConfig = TestServerConfig,
      context = archiveServerContext,
      config = config
    )
    val services = ServerController.ServerServices(system, ManagingActorFactory.newDefaultManagingActorFactory)
    val shutdownPromise = Promise[Done]()
    controller.route(context, shutdownPromise)(using services)

  /**
    * Returns a functional file resolver function that resolves parameters
    * pointing to the test media file. The function returns a source that is
    * defined by the optional passed in path or - if undefined - is loaded from
    * the resources.
    *
    * @return the effective resolver function
    */
  private def resolverFunc(optPath: Option[Path] = None): MediaFileResolver.FileResolverFunc = (fileID, info) =>
    fileID should be(TestMediaFileID)
    info should be(TestDownloadInfo)
    Future:
      val filePath = optPath.getOrElse(resolveTestMp3File)
      FileIO.fromPath(filePath)

  /**
    * Returns a [[Path]] to the test MP3 file from the test resources.
    *
    * @return the path to the test MP3 file
    */
  private def resolveTestMp3File: Path = resolveResourceFile(TestMp3File)

  /**
    * Returns a behavior for a stub content actor that expects and handles a
    * request for download information for the test media file. The request is
    * answered with the test download information.
    *
    * @return the behavior of the stub actor
    */
  private def behaviorForDownloadRequest(): Behavior[ArchiveContentActor.ArchiveContentCommand] =
    Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetFileDownloadInfo(fileID, replyTo)
        if fileID == TestMediaFileID =>
        replyTo ! ArchiveCommands.GetFileResponse(fileID = fileID, optResult = Some(TestDownloadInfo))
        Behaviors.stopped

  "Routes" should "define a route for obtaining an overview over all media" in :
    val mediaOverview = List(
      ArchiveModel.MediumOverview(Checksums.MediumChecksum("c1"), "testMedium1"),
      ArchiveModel.MediumOverview(Checksums.MediumChecksum("c2"), "testMedium2"),
      ArchiveModel.MediumOverview(Checksums.MediumChecksum("c3"), "testMedium3")
    )
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetUpdateTime(replyTo) =>
        replyTo ! TestUpdateTimestamp
        Behaviors.same
      case ArchiveCommands.ReadArchiveContentCommand.GetMedia(replyTo) =>
        replyTo ! ArchiveCommands.GetMediaResponse(mediaOverview)
        Behaviors.same

    val contentActor = testKit.spawn(contentBehavior)
    Get("/api/archive/media") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      val actualMedia = responseAs[ArchiveModel.MediaOverview]
      actualMedia.media should contain theSameElementsAs mediaOverview

  it should "respect the configured timeout" in :
    val config = ArchiveServerConfig(
      actorTimeout = 10.millis,
      archiveConfig = ()
    )
    val contentBehavior = Behaviors.receivePartial[ArchiveContentActor.ArchiveContentCommand]:
      case (_, ArchiveCommands.ReadArchiveContentCommand.GetUpdateTime(replyTo)) =>
        replyTo ! TestUpdateTimestamp
        Behaviors.same
      case (context, ArchiveCommands.ReadArchiveContentCommand.GetMedia(replyTo)) =>
        context.scheduleOnce(500.millis, replyTo, ArchiveCommands.GetMediaResponse(Nil))
        Behaviors.same

    val contentActor = testKit.spawn(contentBehavior)
    Get("/api/archive/media") ~> testRoute(contentActor, config) ~> check:
      status should be(StatusCodes.InternalServerError)

  it should "return an ETag header for the last update of the media data" in :
    val mediaOverview = List(
      ArchiveModel.MediumOverview(Checksums.MediumChecksum("c1"), "testMedium1")
    )
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetUpdateTime(replyTo) =>
        replyTo ! TestUpdateTimestamp
        Behaviors.same
      case ArchiveCommands.ReadArchiveContentCommand.GetMedia(replyTo) =>
        replyTo ! ArchiveCommands.GetMediaResponse(mediaOverview)
        Behaviors.same

    val contentActor = testKit.spawn(contentBehavior)
    Get("/api/archive/media") ~> testRoute(contentActor) ~> check:
      header[ETag].value should be(TestETagHeader)

  it should "support HEAD requests for media data containing an E-Tag header" in :
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetUpdateTime(replyTo) =>
        replyTo ! TestUpdateTimestamp
        Behaviors.same

    val contentActor = testKit.spawn(contentBehavior)
    Head("/api/archive/media") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      header[ETag].value should be(TestETagHeader)

  it should "handle a non-matching If-None-Match header in HEAD requests to media" in :
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetUpdateTime(replyTo) =>
        replyTo ! TestUpdateTimestamp
        Behaviors.same

    val contentActor = testKit.spawn(contentBehavior)
    val noneMatchHeader = `If-None-Match`(EntityTag("non-matchin-header-value"))
    val request = HttpRequest(
      uri = "/api/archive/media",
      method = HttpMethods.HEAD,
      headers = Seq(noneMatchHeader)
    )
    request ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      header[ETag].value should be(TestETagHeader)

  it should "handle a matching If-None-Match header in HEAD requests to media" in :
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetUpdateTime(replyTo) =>
        replyTo ! TestUpdateTimestamp
        Behaviors.same

    val contentActor = testKit.spawn(contentBehavior)
    val noneMatchHeader = `If-None-Match`(TestETagHeader.etag)
    val request = HttpRequest(
      uri = "/api/archive/media",
      method = HttpMethods.HEAD,
      headers = Seq(noneMatchHeader)
    )
    request ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.NotModified)

  it should "handle a matching If-None-Match header in GET requests to media" in :
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetUpdateTime(replyTo) =>
        replyTo ! TestUpdateTimestamp
        Behaviors.same

    val contentActor = testKit.spawn(contentBehavior)
    val noneMatchHeader = `If-None-Match`(TestETagHeader.etag)
    val request = HttpRequest(
      uri = "/api/archive/media",
      headers = Seq(noneMatchHeader)
    )
    request ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.NotModified)
      responseEntity.isKnownEmpty shouldBe true

  it should "define a route to query the details of a medium" in :
    val medium = ArchiveModel.MediumDetails(
      overview = ArchiveModel.MediumOverview(TestMediumID, "someTestMedium"),
      description = "This is a test medium",
      orderMode = Some(ArchiveModel.OrderMode.Medium),
      archiveName = "someTestArchive"
    )
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetMedium(id, replyTo) if id == medium.id =>
        replyTo ! ArchiveCommands.GetMediumResponse(id, Some(medium))
        Behaviors.same

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      val actualMedium = responseAs[ArchiveModel.MediumDetails]
      actualMedium should be(medium)

  it should "handle a request for the details of a non-existing medium" in :
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetMedium(id, replyTo) if id == TestMediumID =>
        replyTo ! ArchiveCommands.GetMediumResponse(id, None)
        Behaviors.same

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.NotFound)

  it should "define a route to query the artists contained on a medium" in :
    val artists = List(
      ArchiveModel.ArtistInfo("art1", "The artist formally known as..."),
      ArchiveModel.ArtistInfo("art2", "Some other artist"),
      ArchiveModel.ArtistInfo("art3", "Another artist")
    )
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetArtists(id, replyTo) if id == TestMediumID =>
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, Some(artists))
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/artists") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      val artistData = responseAs[ArchiveModel.ItemsResult[ArchiveModel.ArtistInfo]]
      artistData.items should contain theSameElementsInOrderAs artists

  it should "handle a request for the artists of a non-existing medium" in :
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetArtists(id, replyTo) if id == TestMediumID =>
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, None)
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/artists") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.NotFound)

  it should "define a route to query the albums contained on a medium" in :
    val albums = List(
      ArchiveModel.AlbumInfo("alb1", "Brothers in arms", "art1"),
      ArchiveModel.AlbumInfo("alb2", "Tales of mystery and imaginations", "art2"),
      ArchiveModel.AlbumInfo("alb3", "Tubular bells", "art3")
    )

    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetAlbums(id, replyTo) if id == TestMediumID =>
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, Some(albums))
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/albums") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      val artistData = responseAs[ArchiveModel.ItemsResult[ArchiveModel.AlbumInfo]]
      artistData.items should contain theSameElementsInOrderAs albums

  it should "handle a request for the albums of a non-existing medium" in :
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetAlbums(id, replyTo) if id == TestMediumID =>
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, None)
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/albums") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.NotFound)

  it should "define a route to query the songs of an artist from a medium" in :
    val songs = List(
      MediaMetadata(title = Some("test song 1"), size = 2124, checksum = "chk-song-1"),
      MediaMetadata(title = Some("test song 2"), size = 2125, checksum = "chk-song-2"),
      MediaMetadata(title = Some("test song 3"), size = 2126, checksum = "chk-song-3")
    )
    val ArtistID = "test-artist"

    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetSongsForArtist(mediumID, artistID, replyTo) =>
        mediumID should be(TestMediumID)
        artistID should be(ArtistID)
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, Some(songs))
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/artists/$ArtistID/songs") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      val songData = responseAs[ArchiveModel.ItemsResult[MediaMetadata]]
      songData.items should contain theSameElementsInOrderAs songs

  it should "handle a failed result for the songs of an artist from a medium" in :
    val ArtistID = "missing-artist"
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetSongsForArtist(mediumID, artistID, replyTo) =>
        mediumID should be(TestMediumID)
        artistID shouldBe ArtistID
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, None)
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/artists/$ArtistID/songs") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.NotFound)

  it should "define a route to query the songs of an album from a medium" in :
    val songs = List(
      MediaMetadata(title = Some("test song 1"), size = 2124, checksum = "chk-song-1"),
      MediaMetadata(title = Some("test song 2"), size = 2125, checksum = "chk-song-2"),
      MediaMetadata(title = Some("test song 3"), size = 2126, checksum = "chk-song-3")
    )
    val AlbumID = "test-album"

    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetSongsForAlbum(mediumID, albumID, replyTo) =>
        mediumID should be(TestMediumID)
        albumID should be(AlbumID)
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, Some(songs))
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/albums/$AlbumID/songs") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      val songData = responseAs[ArchiveModel.ItemsResult[MediaMetadata]]
      songData.items should contain theSameElementsInOrderAs songs

  it should "handle a failed result for the songs of an album from a medium" in :
    val AlbumID = "missing-artist"
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetSongsForAlbum(mediumID, albumID, replyTo) =>
        mediumID should be(TestMediumID)
        albumID shouldBe AlbumID
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, None)
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/albums/$AlbumID/songs") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.NotFound)

  it should "define a route to query the albums of an artist" in :
    val ArtistID = "art_dire_straits"
    val albums = List(
      ArchiveModel.AlbumInfo("alb1", "Brothers in arms", "art1"),
      ArchiveModel.AlbumInfo("alb2", "Dire Straits", "art1"),
      ArchiveModel.AlbumInfo("alb3", "Love over gold", "art1")
    )

    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetAlbumsForArtist(id, artistID, replyTo) =>
        id should be(TestMediumID)
        artistID should be(ArtistID)
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, Some(albums))
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/artists/$ArtistID/albums") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      val artistData = responseAs[ArchiveModel.ItemsResult[ArchiveModel.AlbumInfo]]
      artistData.items should contain theSameElementsInOrderAs albums

  it should "handle a request for the albums of an artist on an unknown medium" in :
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetAlbumsForArtist(_, _, replyTo) =>
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, None)
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/artists/someArtist/albums") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.NotFound)

  it should "define a route to query the song IDs of a medium" in :
    val songIDs = List("song1", "song2", "anotherSong")
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetSongIDs(id, replyTo) =>
        id should be(TestMediumID)
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, Some(songIDs))
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/songids") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      val songData = responseAs[ArchiveModel.ItemsResult[String]]
      songData.items should contain theSameElementsInOrderAs songIDs

  it should "handle a request for the song IDs of an unknown medium" in :
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case req@ArchiveCommands.ReadMediumContentCommand.GetSongIDs(id, replyTo) =>
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, None)
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/media/${TestMediumID.checksum}/songids") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.NotFound)

  it should "define a route to query information about a media file" in :
    val fileInfo = ArchiveModel.MediaFileInfo(
      metadata = MediaMetadata(title = Some("Test song"), size = 10000, checksum = TestMediaFileID),
      fileUri = MediaFileUri("some/path/to/test-song.mp3"),
      mediumID = TestMediumID
    )
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetFileInfo(fileID, replyTo) if fileID == TestMediaFileID =>
        replyTo ! ArchiveCommands.GetFileResponse(fileID = TestMediaFileID, optResult = Some(fileInfo))
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/files/$TestMediaFileID/info") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      val fileResponse = responseAs[ArchiveModel.MediaFileInfo]
      fileResponse should be(fileInfo)

  it should "ignore requests for a fileID without another path segment" in :
    val contentActor = testKit.spawn(ArchiveContentActor.behavior())
    Get(s"/api/archive/files$TestMediaFileID") ~> testRoute(contentActor) ~> check:
      handled shouldBe false

  it should "handle a request for information about a non-existing file" in :
    val contentActor = testKit.spawn(ArchiveContentActor.behavior())
    Get(s"/api/archive/files/$TestMediaFileID/info") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.NotFound)

  it should "define a route to download a media file" in :
    val testPath = writeFileContent(createPathInDirectory("test.mp3"), FileTestHelper.TestData)
    val resolver = resolverFunc(Some(testPath))
    val contentBehavior = behaviorForDownloadRequest()

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/files/$TestMediaFileID/download") ~> testRoute(contentActor, resolver = resolver) ~> check:
      status should be(StatusCodes.OK)
      val fileData = responseAs[String]
      fileData should be(FileTestHelper.TestData)
      val contentDispoHeader = header[`Content-Disposition`].value
      contentDispoHeader.dispositionType should be(ContentDispositionTypes.attachment)
      contentDispoHeader.params("filename") should be(Paths.get(TestDownloadInfo.fileUri.path).getFileName.toString)

  it should "handle a download request for a non-existing media file" in :
    val contentActor = testKit.spawn(ArchiveContentActor.behavior())
    Get(s"/api/archive/files/$TestMediaFileID/download") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.NotFound)

  it should "handle a download request for a non-resolvable media file" in :
    val contentBehavior = behaviorForDownloadRequest()
    val resolver: MediaFileResolver.FileResolverFunc = (_, _) =>
      Future.failed(new MediaFileResolver.UnresolvableFileException(TestMediaFileID))

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/files/$TestMediaFileID/download") ~> testRoute(contentActor, resolver = resolver) ~> check:
      status should be(StatusCodes.NotFound)

  /**
    * Checks a download request for the MP3 test file which should yield the
    * content of the file without ID3 metadata.
    *
    * @param skipParameter the value of the skip parameter
    */
  private def checkDownloadWithoutMetadata(skipParameter: String): Unit =
    val contentBehavior = behaviorForDownloadRequest()

    val contentActor = testKit.spawn(contentBehavior)
    val requestUri = s"/api/archive/files/$TestMediaFileID/download?stripMetadata=$skipParameter"
    Get(requestUri) ~> testRoute(contentActor, resolver = resolverFunc()) ~> check:
      status should be(StatusCodes.OK)
      val fileData = responseAs[String]
      fileData should be(TestMp3Data)

  /**
    * Checks a download request for the MP3 test file which should yield the
    * full file, including ID3 metadata.
    *
    * @param requestUri the request URI to send to the archive
    */
  private def checkDownloadWithMetadata(requestUri: String): Unit =
    val contentBehavior = behaviorForDownloadRequest()

    val contentActor = testKit.spawn(contentBehavior)
    Get(requestUri) ~> testRoute(contentActor, resolver = resolverFunc()) ~> check:
      status should be(StatusCodes.OK)
      val fileData = responseAs[String]
      fileData should have size 3273

  it should "handle a download request with skipped metadata" in :
    checkDownloadWithoutMetadata("true")

  it should "interpret the skip metadata parameter in a case-insensitive way" in :
    checkDownloadWithoutMetadata("TRUE")

  it should "not skip metadata if the parameter is missing" in :
    checkDownloadWithMetadata(s"/api/archive/files/$TestMediaFileID/download")

  it should "not skip metadata if the parameter has a non-true value" in :
    checkDownloadWithMetadata(s"/api/archive/files/$TestMediaFileID/download?stripMetadata=donotcare")

  it should "drop the specified number of bytes when using the offset parameter" in :
    val testPath = writeFileContent(createPathInDirectory("test.mp3"), FileTestHelper.TestData)
    val resolver = resolverFunc(Some(testPath))
    val contentBehavior = behaviorForDownloadRequest()
    val offset = 10

    val contentActor = testKit.spawn(contentBehavior)
    val requestUri = s"/api/archive/files/$TestMediaFileID/download?offset=$offset"
    Get(requestUri) ~> testRoute(contentActor, resolver = resolver) ~> check:
      status should be(StatusCodes.OK)
      val fileData = responseAs[String]
      fileData should be(FileTestHelper.TestData.drop(offset))

  it should "apply the offset parameter after stripping metadata" in :
    val contentBehavior = behaviorForDownloadRequest()
    val offset = 10

    val contentActor = testKit.spawn(contentBehavior)
    val requestUri = s"/api/archive/files/$TestMediaFileID/download?stripMetadata=true&offset=$offset"
    Get(requestUri) ~> testRoute(contentActor, resolver = resolverFunc()) ~> check:
      status should be(StatusCodes.OK)
      val fileData = responseAs[String]
      fileData should be(TestMp3Data.drop(offset))

  it should "define a route to query statistics" in :
    val serverStatistics = ArchiveModel.ServerStatistics(
      aggregatedStatistics = ArchiveModel.ArchiveStatistics(
        numberOfFiles = 159,
        size = 20261213212330L,
        playbackDuration = 88.hours,
        unknownDuration = false
      ),
      archiveStatistics = Map.empty
    )
    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetStatistics(replyTo) =>
        replyTo ! serverStatistics
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/statistics") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      responseAs[ArchiveModel.ServerStatistics] should be(serverStatistics)

  it should "define a route for validation of metadata of media files" in :
    val meta1 = createMetadata(1).copy(duration = None)
    val meta2 = createMetadata(2).copy(artist = None)
    val meta3 = createMetadata(3).copy(trackNumber = None)
    val album1 = createAlbumInfo(1)
    val album2 = createAlbumInfo(2)
    val album3 = createAlbumInfo(3)
    val otherMediumID = Checksums.MediumChecksum("other-medium")
    val iterationData = List(
      ArchiveCommands.MediaFileIterationItem(
        mediumID = TestMediumID,
        album = album1,
        songs = List(meta1)
      ),
      ArchiveCommands.MediaFileIterationItem(
        mediumID = TestMediumID,
        album = album2,
        songs = List(meta2)
      ),
      ArchiveCommands.MediaFileIterationItem(
        mediumID = otherMediumID,
        album = album3,
        songs = List(meta3)
      ),
      ArchiveCommands.MediaFileIterationItem(
        mediumID = otherMediumID,
        album = createAlbumInfo(4),
        songs = List(createMetadata(4))
      )
    )
    val expectedValidationFailures = List(
      ArchiveModel.MetadataValidationFailure(
        itemID = meta1.checksum,
        mediumID = TestMediumID,
        name = meta1.title.get,
        context = meta1.album.get,
        error = ArchiveModel.MetadataError.NoDuration
      ),
      ArchiveModel.MetadataValidationFailure(
        itemID = meta2.checksum,
        mediumID = TestMediumID,
        name = meta2.title.get,
        context = meta2.album.get,
        error = ArchiveModel.MetadataError.NoArtist
      ),
      ArchiveModel.MetadataValidationFailure(
        itemID = meta3.checksum,
        mediumID = otherMediumID,
        name = meta3.title.get,
        context = meta3.album.get,
        error = ArchiveModel.MetadataError.NoTrackNo
      )
    )

    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetMediaFilesSource(replyTo) =>
        val source = Source(iterationData)
        replyTo ! ArchiveCommands.MediaFilesSource(source)
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/statistics/metadata-validation/files") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      val failures = responseAs[List[ArchiveModel.MetadataValidationFailure]]
      failures should contain theSameElementsAs expectedValidationFailures

  it should "define a route for validation of metadata for albums" in :
    val album1 = createAlbumInfo(1)
    val album2 = createAlbumInfo(2)
    val album3 = createAlbumInfo(3)
    val album1Songs = createSongsForAlbum(album1, "Artist1", 8)
      .appended(createMetadata(9).copy(album = Some(album1.albumName), artist = Some("Artist1")))
    val album2Songs = createSongsForAlbum(album2, "Artist2", 10).drop(1)
    val iterationData = List(
      ArchiveCommands.MediaFileIterationItem(TestMediumID, album1, album1Songs),
      ArchiveCommands.MediaFileIterationItem(TestMediumID, album2, album2Songs),
      ArchiveCommands.MediaFileIterationItem(
        Checksums.MediumChecksum("other-medium"),
        album3,
        createSongsForAlbum(album3, "Artist3", 7)
      )
    )
    val expectedValidationFailures = List(
      ArchiveModel.MetadataValidationFailure(
        itemID = album1.id,
        mediumID = TestMediumID,
        name = album1.albumName,
        context = "Artist1",
        error = ArchiveModel.MetadataError.InconsistentInceptionYear
      ),
      ArchiveModel.MetadataValidationFailure(
        itemID = album2.id,
        mediumID = TestMediumID,
        name = album2.albumName,
        context = "Artist2",
        error = ArchiveModel.MetadataError.MinimumTrackNumberNotOne
      )
    )

    val contentBehavior = Behaviors.receiveMessagePartial[ArchiveContentActor.ArchiveContentCommand]:
      case ArchiveCommands.ReadArchiveContentCommand.GetMediaFilesSource(replyTo) =>
        val source = Source(iterationData)
        replyTo ! ArchiveCommands.MediaFilesSource(source)
        Behaviors.stopped

    val contentActor = testKit.spawn(contentBehavior)
    Get(s"/api/archive/statistics/metadata-validation/albums") ~> testRoute(contentActor) ~> check:
      status should be(StatusCodes.OK)
      val failures = responseAs[List[ArchiveModel.MetadataValidationFailure]]
      failures should contain theSameElementsAs expectedValidationFailures

  it should "support a custom route" in :
    val contentActor = testKit.spawn(ArchiveContentActor.behavior())
    val customRoute = pathPrefix("test"):
      get:
        complete("success")
    val requestUri = "/api/archive/test"

    Get(requestUri) ~> testRoute(contentActor, optAdditionalRoute = Some(customRoute)) ~> check:
      status should be(StatusCodes.OK)
      responseAs[String] should be("success")
