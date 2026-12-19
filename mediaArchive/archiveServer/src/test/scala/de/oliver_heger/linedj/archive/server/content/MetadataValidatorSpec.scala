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

package de.oliver_heger.linedj.archive.server.content

import de.oliver_heger.linedj.archive.server.model.ArchiveModel
import de.oliver_heger.linedj.archive.server.model.ArchiveModel.MetadataError
import de.oliver_heger.linedj.shared.archive.metadata.{Checksums, MediaMetadata}
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.{Sink, Source}
import org.apache.pekko.testkit.TestKit
import org.scalatest.BeforeAndAfterAll
import org.scalatest.flatspec.AsyncFlatSpecLike
import org.scalatest.matchers.should.Matchers

object MetadataValidatorSpec:
  /** The ID of a test medium. */
  private val TestMediumID = Checksums.MediumChecksum("test-medium")

  /** The name of a test album. */
  private val AlbumName = "TestAlbum"

  /** The name of a test artist. */
  private val ArtistName = "TestArtist"

  /**
    * Creates a [[MediaMetadata]] object with all properties defined. Single
    * properties can be overridden to simulate missing data.
    *
    * @param title             the optional title
    * @param artist            the optional artist
    * @param album             the optional album
    * @param inceptionYear     the optional inception year
    * @param trackNumber       the optional track number
    * @param duration          the optional duration
    * @param formatDescription the optional format description
    * @param size              the file size
    * @param checksum          the checksum
    * @return the resulting [[MediaMetadata]]
    */
  private def createMetadata(title: Option[String] = Some("TestTitle"),
                             artist: Option[String] = Some(ArtistName),
                             album: Option[String] = Some(AlbumName),
                             inceptionYear: Option[Int] = Some(2024),
                             trackNumber: Option[Int] = Some(8),
                             duration: Option[Int] = Some(345000),
                             formatDescription: Option[String] = Some("320kbps"),
                             size: Long = 12345678L,
                             checksum: String = "test-checksum"): MediaMetadata =
    MediaMetadata(
      title = title,
      artist = artist,
      album = album,
      inceptionYear = inceptionYear,
      trackNumber = trackNumber,
      duration = duration,
      formatDescription = formatDescription,
      size = size,
      checksum = checksum
    )

  /**
    * Creates an expected validation failure for the given parameters.
    *
    * @param error    the error code
    * @param metadata the metadata of the affected file
    * @param mediumID the medium ID
    * @param album    the album name
    * @return the failure
    */
  private def createFailure(error: MetadataError,
                            metadata: MediaMetadata = createMetadata(),
                            mediumID: Checksums.MediumChecksum = TestMediumID,
                            album: String = AlbumName): ArchiveModel.MetadataValidationFailure =
    ArchiveModel.MetadataValidationFailure(
      itemID = metadata.checksum,
      mediumID = mediumID,
      name = metadata.title.getOrElse(metadata.checksum),
      context = album,
      error = error
    )
end MetadataValidatorSpec

/**
  * Test class for [[MetadataValidator]].
  */
class MetadataValidatorSpec(testSystem: ActorSystem) extends TestKit(testSystem), AsyncFlatSpecLike, BeforeAndAfterAll,
  Matchers:
  def this() = this(ActorSystem("MetadataValidatorSpec"))

  override protected def afterAll(): Unit =
    TestKit.shutdownActorSystem(system)
    super.afterAll()

  import MetadataValidatorSpec.*

  "MetadataValidator.validateFileMetadata" should "return an empty list for complete metadata" in :
    val metadata = createMetadata()

    MetadataValidator.validateFileMetadata(TestMediumID, AlbumName, metadata) shouldBe empty

  it should "report a missing title" in :
    val metadata = createMetadata(title = None)

    MetadataValidator.validateFileMetadata(TestMediumID, AlbumName, metadata) should contain only
      createFailure(MetadataError.NoTitle, metadata)

  it should "report a missing artist" in :
    val metadata = createMetadata(artist = None)

    MetadataValidator.validateFileMetadata(TestMediumID, AlbumName, metadata) should contain only
      createFailure(MetadataError.NoArtist, metadata)

  it should "report a missing album" in :
    val metadata = createMetadata(album = None)

    MetadataValidator.validateFileMetadata(TestMediumID, AlbumName, metadata) should contain only
      createFailure(MetadataError.NoAlbum, metadata)

  it should "report a missing duration" in :
    val metadata = createMetadata(duration = None)

    MetadataValidator.validateFileMetadata(TestMediumID, AlbumName, metadata) should contain only
      createFailure(MetadataError.NoDuration, metadata)

  it should "report a missing track number" in :
    val metadata = createMetadata(trackNumber = None)

    MetadataValidator.validateFileMetadata(TestMediumID, AlbumName, metadata) should contain only
      createFailure(MetadataError.NoTrackNo, metadata)

  it should "report a missing inception year" in :
    val metadata = createMetadata(inceptionYear = None)

    MetadataValidator.validateFileMetadata(TestMediumID, AlbumName, metadata) should contain only
      createFailure(MetadataError.NoInceptionYear, metadata)

  it should "report multiple missing properties" in :
    val metadata = createMetadata(
      title = None,
      artist = None,
      album = None,
      duration = None,
      trackNumber = None,
      inceptionYear = None
    )

    MetadataValidator.validateFileMetadata(TestMediumID, AlbumName, metadata) should contain theSameElementsAs List(
      createFailure(MetadataError.NoTitle, metadata),
      createFailure(MetadataError.NoArtist, metadata),
      createFailure(MetadataError.NoAlbum, metadata),
      createFailure(MetadataError.NoDuration, metadata),
      createFailure(MetadataError.NoTrackNo, metadata),
      createFailure(MetadataError.NoInceptionYear, metadata)
    )

  it should "set the properties of the validation failure correctly" in :
    val mediumID = Checksums.MediumChecksum("another-medium")
    val album = "Another Album"
    val metadata = createMetadata(title = Some("Song Title"), checksum = "song-checksum", artist = None)

    MetadataValidator.validateFileMetadata(mediumID, album, metadata) should contain only
      ArchiveModel.MetadataValidationFailure(
        itemID = "song-checksum",
        mediumID = mediumID,
        name = "Song Title",
        context = album,
        error = MetadataError.NoArtist
      )

  "MetadataValidator.validateMediaFiles" should "map a source of media files to validation failures" in :
    val medium1 = Checksums.MediumChecksum("medium-1")
    val medium2 = Checksums.MediumChecksum("medium-2")
    val album1 = ArchiveModel.AlbumInfo(id = "alb-1", albumName = "Album1", artistId = "art-1")
    val album2 = ArchiveModel.AlbumInfo(id = "alb-2", albumName = "Album2", artistId = "art-2")

    val completeSong = createMetadata(title = Some("Complete"), checksum = "c1")
    val missingArtist = createMetadata(title = Some("No artist"), artist = None, checksum = "c2")
    val missingTitleAndDuration = createMetadata(title = None, duration = None, checksum = "c3")
    val anotherComplete = createMetadata(title = Some("Also complete"), checksum = "c4")

    val items = List(
      ArchiveCommands.MediaFileIterationItem(
        mediumID = medium1,
        album = album1,
        songs = List(completeSong, missingArtist)
      ),
      ArchiveCommands.MediaFileIterationItem(
        mediumID = medium2,
        album = album2,
        songs = List(missingTitleAndDuration, anotherComplete)
      )
    )

    MetadataValidator.validateMediaFiles(Source(items)).runWith(Sink.seq) map : result =>
      result should contain theSameElementsInOrderAs List(
        createFailure(MetadataError.NoArtist, missingArtist, medium1, "Album1"),
        createFailure(MetadataError.NoTitle, missingTitleAndDuration, medium2, "Album2"),
        createFailure(MetadataError.NoDuration, missingTitleAndDuration, medium2, "Album2")
      )

  "MetadataValidator.validateAlbumMetadata" should "return an empty list for a consistent album" in :
    val album = ArchiveModel.AlbumInfo(id = "alb-1", albumName = AlbumName, artistId = "art-1")
    val songs = List(
      createMetadata(title = Some("t1"), checksum = "c1", trackNumber = Some(1), inceptionYear = Some(2024)),
      createMetadata(title = Some("t2"), checksum = "c2", trackNumber = Some(2), inceptionYear = Some(2024))
    )

    MetadataValidator.validateAlbumMetadata(TestMediumID, album, songs) shouldBe empty

  it should "report an inconsistent album name" in :
    val album = ArchiveModel.AlbumInfo(id = "alb-1", albumName = AlbumName, artistId = "art-1")
    val songs = List(
      createMetadata(checksum = "c1", album = Some("Album A"), trackNumber = Some(1)),
      createMetadata(checksum = "c2", album = Some("Album B"), trackNumber = Some(2))
    )

    MetadataValidator.validateAlbumMetadata(TestMediumID, album, songs) should contain only
      ArchiveModel.MetadataValidationFailure(
        itemID = "alb-1",
        mediumID = TestMediumID,
        name = AlbumName,
        context = ArtistName,
        error = MetadataError.InconsistentAlbum
      )

  it should "report missing file metadata" in :
    val album = ArchiveModel.AlbumInfo(id = "alb-1", albumName = AlbumName, artistId = "art-1")
    val songs = List(
      createMetadata(checksum = "c1", trackNumber = Some(1)),
      createMetadata(checksum = "c2", trackNumber = Some(2), title = None)
    )

    MetadataValidator.validateAlbumMetadata(TestMediumID, album, songs) should contain only
      ArchiveModel.MetadataValidationFailure(
        itemID = "alb-1",
        mediumID = TestMediumID,
        name = AlbumName,
        context = ArtistName,
        error = MetadataError.MissingFileMetadata
      )

  it should "report inconsistent track numbers" in :
    val album = ArchiveModel.AlbumInfo(id = "alb-1", albumName = AlbumName, artistId = "art-1")
    val songs = List(
      createMetadata(checksum = "c1", trackNumber = Some(1)),
      createMetadata(checksum = "c2", trackNumber = Some(2)),
      createMetadata(checksum = "c3", trackNumber = Some(4))
    )

    MetadataValidator.validateAlbumMetadata(TestMediumID, album, songs) should contain only
      ArchiveModel.MetadataValidationFailure(
        itemID = "alb-1",
        mediumID = TestMediumID,
        name = AlbumName,
        context = ArtistName,
        error = MetadataError.InconsistentTrackNumber
      )

  it should "report a minimum track number not equal to 1" in :
    val album = ArchiveModel.AlbumInfo(id = "alb-1", albumName = AlbumName, artistId = "art-1")
    val songs = List(
      createMetadata(checksum = "c1", trackNumber = Some(2)),
      createMetadata(checksum = "c2", trackNumber = Some(3)),
      createMetadata(checksum = "c3", trackNumber = Some(4))
    )

    MetadataValidator.validateAlbumMetadata(TestMediumID, album, songs) should contain only
      ArchiveModel.MetadataValidationFailure(
        itemID = "alb-1",
        mediumID = TestMediumID,
        name = AlbumName,
        context = ArtistName,
        error = MetadataError.MinimumTrackNumberNotOne
      )

  it should "report an inconsistent inception year" in :
    val album = ArchiveModel.AlbumInfo(id = "alb-1", albumName = AlbumName, artistId = "art-1")
    val songs = List(
      createMetadata(checksum = "c1", trackNumber = Some(1), inceptionYear = Some(2023)),
      createMetadata(checksum = "c2", trackNumber = Some(2), inceptionYear = Some(2024))
    )

    MetadataValidator.validateAlbumMetadata(TestMediumID, album, songs) should contain only
      ArchiveModel.MetadataValidationFailure(
        itemID = "alb-1",
        mediumID = TestMediumID,
        name = AlbumName,
        context = ArtistName,
        error = MetadataError.InconsistentInceptionYear
      )

  it should "report multiple album validation errors" in :
    val album = ArchiveModel.AlbumInfo(id = "alb-1", albumName = AlbumName, artistId = "art-1")
    val songs = List(
      createMetadata(checksum = "c1", album = Some("A"), trackNumber = Some(2), inceptionYear = Some(2023)),
      createMetadata(checksum = "c2", album = Some("B"), trackNumber = Some(4), inceptionYear = Some(2024), title = None)
    )

    MetadataValidator.validateAlbumMetadata(TestMediumID, album, songs) should contain theSameElementsAs List(
      ArchiveModel.MetadataValidationFailure(
        itemID = "alb-1",
        mediumID = TestMediumID,
        name = AlbumName,
        context = ArtistName,
        error = MetadataError.InconsistentAlbum
      ),
      ArchiveModel.MetadataValidationFailure(
        itemID = "alb-1",
        mediumID = TestMediumID,
        name = AlbumName,
        context = ArtistName,
        error = MetadataError.MissingFileMetadata
      ),
      ArchiveModel.MetadataValidationFailure(
        itemID = "alb-1",
        mediumID = TestMediumID,
        name = AlbumName,
        context = ArtistName,
        error = MetadataError.InconsistentTrackNumber
      ),
      ArchiveModel.MetadataValidationFailure(
        itemID = "alb-1",
        mediumID = TestMediumID,
        name = AlbumName,
        context = ArtistName,
        error = MetadataError.MinimumTrackNumberNotOne
      ),
      ArchiveModel.MetadataValidationFailure(
        itemID = "alb-1",
        mediumID = TestMediumID,
        name = AlbumName,
        context = ArtistName,
        error = MetadataError.InconsistentInceptionYear
      )
    )

  it should "return an empty list for an album without songs" in :
    val album = ArchiveModel.AlbumInfo(id = "alb-1", albumName = AlbumName, artistId = "art-1")

    MetadataValidator.validateAlbumMetadata(TestMediumID, album, Nil) shouldBe empty

  it should "return an empty list for an undefined album" in :
    val album = ArchiveModel.AlbumInfo(id = "alb0", albumName = "", artistId = "art-1")
    val songs = List(
      createMetadata(checksum = "c1", album = None, trackNumber = Some(2), inceptionYear = Some(2023)),
      createMetadata(checksum = "c2", album = None, trackNumber = Some(4), inceptionYear = Some(2024), title = None)
    )

    MetadataValidator.validateAlbumMetadata(TestMediumID, album, songs) shouldBe empty

  it should "use an empty artist name if no artist information is available" in :
    val album = ArchiveModel.AlbumInfo(id = "alb-1", albumName = AlbumName, artistId = "art-1")
    val songs = List(
      createMetadata(checksum = "c1", trackNumber = Some(1), inceptionYear = Some(2023), artist = None),
      createMetadata(checksum = "c2", trackNumber = Some(2), inceptionYear = Some(2023), artist = None)
    )

    MetadataValidator.validateAlbumMetadata(TestMediumID, album, songs) should contain only
      ArchiveModel.MetadataValidationFailure(
        itemID = "alb-1",
        mediumID = TestMediumID,
        name = AlbumName,
        context = "",
        error = MetadataError.MissingFileMetadata
      )

  "MetadataValidator.validateAlbums" should "map a source of media files to album validation failures" in :
    val medium1 = Checksums.MediumChecksum("medium-1")
    val medium2 = Checksums.MediumChecksum("medium-2")
    val album1 = ArchiveModel.AlbumInfo(id = "alb-1", albumName = "Album1", artistId = "art-1")
    val album2 = ArchiveModel.AlbumInfo(id = "alb-2", albumName = "Album2", artistId = "art-2")
    val album3 = ArchiveModel.AlbumInfo(id = "alb-3", albumName = "Album3", artistId = "art-3")

    val items = List(
      ArchiveCommands.MediaFileIterationItem(
        mediumID = medium1,
        album = album1,
        songs = List(
          createMetadata(checksum = "c1", trackNumber = Some(1), inceptionYear = Some(2024)),
          createMetadata(checksum = "c2", trackNumber = Some(3), inceptionYear = Some(2024))
        )
      ),
      ArchiveCommands.MediaFileIterationItem(
        mediumID = medium1,
        album = album2,
        songs = List(
          createMetadata(checksum = "c3", trackNumber = Some(1), inceptionYear = Some(2024)),
          createMetadata(checksum = "c4", trackNumber = Some(2), inceptionYear = Some(2024))
        )
      ),
      ArchiveCommands.MediaFileIterationItem(
        mediumID = medium2,
        album = album3,
        songs = List(
          createMetadata(checksum = "c5", trackNumber = Some(1), inceptionYear = Some(2021), artist = Some("A")),
          createMetadata(checksum = "c6", trackNumber = Some(2), inceptionYear = Some(2022), artist = Some("A"))
        )
      )
    )

    MetadataValidator.validateAlbums(Source(items)).runWith(Sink.seq) map : result =>
      result should contain theSameElementsInOrderAs List(
        ArchiveModel.MetadataValidationFailure(
          itemID = "alb-1",
          mediumID = medium1,
          name = "Album1",
          context = ArtistName,
          error = MetadataError.InconsistentTrackNumber
        ),
        ArchiveModel.MetadataValidationFailure(
          itemID = "alb-3",
          mediumID = medium2,
          name = "Album3",
          context = "A",
          error = MetadataError.InconsistentInceptionYear
        )
      )
