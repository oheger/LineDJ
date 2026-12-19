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

import de.oliver_heger.linedj.archive.server.content.{ArchiveCommands, MetadataValidator}
import de.oliver_heger.linedj.archive.server.model.ArchiveModel
import de.oliver_heger.linedj.extract.id3.stream.ID3SkipStage
import de.oliver_heger.linedj.io.stream.{DropBytesStage, ListSeparatorStage}
import de.oliver_heger.linedj.shared.archive.metadata.{Checksums, MediaMetadata}
import org.apache.pekko.{NotUsed, actor as classics}
import org.apache.pekko.actor.typed.scaladsl.AskPattern.Askable
import org.apache.pekko.actor.typed.scaladsl.adapter.*
import org.apache.pekko.actor.typed.{ActorRef, ActorSystem}
import org.apache.pekko.http.scaladsl.marshalling.ToResponseMarshaller
import org.apache.pekko.http.scaladsl.model.headers.{ContentDispositionTypes, EntityTag, `Content-Disposition`}
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives.*
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.{ByteString, Timeout}

import java.nio.file.Paths
import scala.concurrent.Future
import scala.concurrent.duration.FiniteDuration
import scala.util.Try

/**
  * An object defining the routes supported by the archive server.
  *
  * The routes allow accessing the content of the archive in various ways.
  */
object Routes extends ArchiveModel.ArchiveJsonSupport:
  /**
    * The name of the query parameter that controls whether to strip ID3
    * metadata when downloading a media file.
    */
  private val ParamStripMetadata = "stripMetadata"

  /**
    * The name of the query parameter that defines an offset in bytes from the
    * beginning of a media file to skip when downloading. This is used to
    * resume playback at a specific position. If ID3 metadata is stripped, the
    * offset is applied to the stream after the metadata removal, so that
    * positions already refer to the stripped audio data.
    */
  private val ParamOffset = "offset"

  /**
    * Constant for the value of a boolean parameter that is interpreted as
    * **true** (ignoring case). All other values are considered to mean
    * **false**.
    */
  private val ParamTrueValue = "true"

  /**
    * Returns the top-level route of the archive server.
    *
    * @param actorTimeout   the timeout when querying actors
    * @param contentActor   the actor managing the content of the archive
    * @param resolver       the function to resolve media files in the archive
    * @param optCustomRoute an optional custom route to be inserted
    * @return the top-level route of the server
    */
  def route(actorTimeout: FiniteDuration,
            contentActor: ActorRef[ArchiveCommands.ArchiveQueryCommand],
            resolver: MediaFileResolver.FileResolverFunc,
            optCustomRoute: Option[Route] = None)
           (using system: classics.ActorSystem): Route =
    given ActorSystem[Nothing] = system.toTyped

    given Timeout(actorTimeout)
    import org.apache.pekko.actor.typed.scaladsl.AskPattern.schedulerFromActorSystem
    import system.dispatcher

    /** The route to query all known media. */
    val mediaRoute = pathEnd:
      val futUpdateTime = contentActor.ask[ArchiveCommands.ArchiveUpdateTime](
        ArchiveCommands.ReadArchiveContentCommand.GetUpdateTime(_)
      )
      onSuccess(futUpdateTime): updateTime =>
        val etag = EntityTag(updateTime.timestamp.toString)
        conditional(etag):
          concat(
            get:
              val futMediaOverview = contentActor.ask[ArchiveCommands.GetMediaResponse](
                ArchiveCommands.ReadArchiveContentCommand.GetMedia(_)
              )
              onSuccess(futMediaOverview): mediaResponse =>
                complete(ArchiveModel.MediaOverview(mediaResponse.media)),
            head:
              complete(StatusCodes.OK)
          )

    /**
      * Handles a request for data of a specific medium. The data is queried
      * from the content handler actor. Invalid parameters lead to a 404
      * response.
      *
      * @param mediumID   the ID of the medium in question
      * @param cmd        a function to create the command to the actor
      * @param marshaller an implicit marshaller for the result type
      * @tparam DATA the type of the result
      * @return the query route
      */
    def handleMediumQuery[DATA](mediumID: String)
                               (cmd: ActorRef[ArchiveCommands.GetMediumDataResponse[DATA]] =>
                                 ArchiveCommands.ArchiveQueryCommand)
                               (using marshaller: ToResponseMarshaller[ArchiveModel.ItemsResult[DATA]]): Route =
      val futResponse =
        contentActor.ask[ArchiveCommands.GetMediumDataResponse[DATA]](cmd)
      onSuccess(futResponse): response =>
        response.optResult match
          case Some(result) =>
            complete(ArchiveModel.ItemsResult(result))
          case None =>
            complete(StatusCodes.NotFound)

    /**
      * Returns the route to query details of a medium.
      *
      * @param mediumID the ID of the medium
      * @return the medium details route
      */
    def mediumDetailsRoute(mediumID: String): Route =
      get:
        val futMediumDetails = contentActor.ask[ArchiveCommands.GetMediumResponse](ref =>
          ArchiveCommands.ReadArchiveContentCommand.GetMedium(Checksums.MediumChecksum(mediumID), ref)
        )
        onSuccess(futMediumDetails): mediumResponse =>
          mediumResponse.optDetails match
            case Some(details) =>
              complete(details)
            case None =>
              complete(StatusCodes.NotFound)

    /**
      * Returns a route to query the IDs of all songs contained on a medium.
      *
      * @param mediumID the ID of the medium
      * @return the route
      */
    def mediumSongsRoute(mediumID: String): Route =
      get:
        handleMediumQuery(mediumID): replyTo =>
          ArchiveCommands.ReadMediumContentCommand.GetSongIDs(Checksums.MediumChecksum(mediumID), replyTo)

    /**
      * Returns routes to query information about the artists of a medium.
      *
      * @param mediumID the ID of the medium
      * @return the route
      */
    def mediumArtistsRoutes(mediumID: String): Route =
      concat(
        pathEnd:
          get:
            handleMediumQuery(mediumID): replyTo =>
              ArchiveCommands.ReadMediumContentCommand.GetArtists(Checksums.MediumChecksum(mediumID), replyTo),
        pathPrefix(Segment): artistID =>
          concat(
            path("songs"):
              get:
                handleMediumQuery[MediaMetadata](mediumID): replyTo =>
                  ArchiveCommands.ReadMediumContentCommand.GetSongsForArtist(
                    mediumID = Checksums.MediumChecksum(mediumID),
                    artistID = artistID,
                    replyTo = replyTo
                  ),
            path("albums"):
              get:
                handleMediumQuery[ArchiveModel.AlbumInfo](mediumID): replyTo =>
                  ArchiveCommands.ReadMediumContentCommand.GetAlbumsForArtist(
                    mediumID = Checksums.MediumChecksum(mediumID),
                    artistID = artistID,
                    replyTo = replyTo
                  )
          )
      )

    /**
      * Returns routes to query information about the albums of a medium.
      *
      * @param mediumID the ID of the medium
      * @return the route
      */
    def mediumAlbumRoutes(mediumID: String): Route =
      concat(
        pathEnd:
          get:
            handleMediumQuery(mediumID): replyTo =>
              ArchiveCommands.ReadMediumContentCommand.GetAlbums(Checksums.MediumChecksum(mediumID), replyTo),
        path(Segment / "songs"): albumID =>
          get:
            handleMediumQuery[MediaMetadata](mediumID): replyTo =>
              ArchiveCommands.ReadMediumContentCommand.GetSongsForAlbum(
                mediumID = Checksums.MediumChecksum(mediumID),
                albumID = albumID,
                replyTo = replyTo
              )
      )

    /**
      * Returns routes to query information about media files stored in the
      * archive and to download them.
      *
      * @param fileID the ID of the requested media file
      * @return the route
      */
    def mediaFilesRoute(fileID: String): Route =
      concat(
        path("info"):
          get:
            val futFileInfo = contentActor.ask[ArchiveCommands.GetFileResponse[ArchiveModel.MediaFileInfo]]: ref =>
              ArchiveCommands.ReadArchiveContentCommand.GetFileInfo(fileID, ref)
            onSuccess(futFileInfo): response =>
              response.optResult match
                case Some(fileInfo) =>
                  complete(fileInfo)
                case None =>
                  complete(StatusCodes.NotFound),
        path("download"):
          get:
            parameter(ParamStripMetadata.optional): optStrip =>
              parameter(ParamOffset.optional): optOffset =>
                val futOptSource = for
                  downloadInfo <- contentActor.ask[ArchiveCommands.GetFileResponse[ArchiveModel.MediaFileDownloadInfo]]:
                    ref => ArchiveCommands.ReadArchiveContentCommand.GetFileDownloadInfo(fileID, ref)
                  source <- resolveDownloadSource(fileID, downloadInfo.optResult)
                yield source
                onSuccess(futOptSource):
                  case Some((downloadInfo, source)) =>
                    val optOffsetBytes = optOffset.flatMap(s => Try(s.toLong).toOption)
                    val strippedSource = if optStrip.exists(_.equalsIgnoreCase(ParamTrueValue)) then
                      source.via(new ID3SkipStage)
                    else
                      source
                    val byteSkippedSource = optOffsetBytes match
                      case Some(offsetBytes) if offsetBytes > 0 =>
                        strippedSource.via(new DropBytesStage(offsetBytes))
                      case _ =>
                        strippedSource
                    val fileName = Paths.get(downloadInfo.fileUri.path).getFileName.toString
                    val response = HttpResponse(
                      entity = HttpEntity(ContentTypes.`application/octet-stream`, byteSkippedSource),
                      headers = Seq(
                        `Content-Disposition`(
                          dispositionType = ContentDispositionTypes.attachment,
                          params = Map("filename" -> fileName)
                        )
                      )
                    )
                    complete(response)
                  case None =>
                    complete(StatusCodes.NotFound)
      )

    /**
      * Handles the response for a download info request and invokes the 
      * resolver function configured for this server.
      *
      * @param fileID          the ID of the affected file
      * @param optDownloadInfo the download info for this file
      * @return a [[Future]] with the optional download source and the download
      *         info
      */
    def resolveDownloadSource(fileID: String, optDownloadInfo: Option[ArchiveModel.MediaFileDownloadInfo]):
    Future[Option[(ArchiveModel.MediaFileDownloadInfo, Source[ByteString, Any])]] =
      optDownloadInfo.fold(Future.successful(None)): downloadInfo =>
        MediaFileResolver.toOptionalSource(resolver(fileID, downloadInfo)).map: optSource =>
          optSource.map(src => (downloadInfo, src))

    /**
      * Returns a [[Route]] for metadata validation based on the given
      * validation function. Constructs a [[Source]] to iterate over all known
      * albums and their songs. This source is then mapped to a validation
      * source using the provided function.
      *
      * @param valid the function to generate the validation source
      * @return the validation route
      */
    def validationRoute(valid: Source[ArchiveCommands.MediaFileIterationItem, NotUsed] =>
      Source[ArchiveModel.MetadataValidationFailure, NotUsed]): Route =
      val futSource = contentActor.ask[ArchiveCommands.MediaFilesSource]: ref =>
        ArchiveCommands.ReadArchiveContentCommand.GetMediaFilesSource(ref)
      .map: source =>
        val validationSource = valid(source.source)
        validationSource.via(ListSeparatorStage.jsonStage[ArchiveModel.MetadataValidationFailure])
      onSuccess(futSource): source =>
        val response = HttpResponse(
          entity = HttpEntity(ContentTypes.`application/json`, source)
        )
        complete(response)

    /** The route to query statistics information. */
    val statisticsRoute = concat(
      pathEnd:
        get:
          val futStatistics = contentActor.ask[ArchiveModel.ServerStatistics]: ref =>
            ArchiveCommands.ReadArchiveContentCommand.GetStatistics(ref)
          onSuccess(futStatistics): statistics =>
            complete(statistics),
      pathPrefix("metadata-validation"):
        concat(
          path("files"):
            get:
              validationRoute(MetadataValidator.validateMediaFiles),
          path("albums"):
            get:
              validationRoute(MetadataValidator.validateAlbums)
        )
    )

    val baseRoute = concat(
      pathPrefix("media"):
        concat(
          mediaRoute,
          pathPrefix(Segment): mediumID =>
            concat(
              pathEnd:
                mediumDetailsRoute(mediumID),
              pathPrefix("artists"):
                mediumArtistsRoutes(mediumID),
              pathPrefix("albums"):
                mediumAlbumRoutes(mediumID),
              pathPrefix("songids"):
                mediumSongsRoute(mediumID)
            )
        ),
      pathPrefix("files" / Segment): fileID =>
        mediaFilesRoute(fileID),
      pathPrefix("statistics"):
        statisticsRoute
    )
    val archiveRoute = optCustomRoute.fold(baseRoute): customRoute =>
      concat(baseRoute, customRoute)

    pathPrefix("api"):
      pathPrefix("archive"):
        archiveRoute
