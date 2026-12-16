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
import de.oliver_heger.linedj.shared.archive.metadata.{Checksums, MediaMetadata}
import org.apache.pekko.NotUsed
import org.apache.pekko.actor.typed.scaladsl.{ActorContext, Behaviors}
import org.apache.pekko.actor.typed.{ActorRef, ActorSystem, Behavior}
import org.apache.pekko.actor.typed.scaladsl.AskPattern.*
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.Timeout

import scala.concurrent.ExecutionContext
import scala.concurrent.duration.DurationInt
import scala.util.{Failure, Success}

/**
  * An object providing an actor implementation for managing the content of a
  * media archive.
  *
  * The actor receives commands during archive processing that add data about
  * media and the songs they contain. This data is kept in memory and organized
  * for quick access based on various criteria.
  */
object ArchiveContentActor:
  /**
    * Type alias for the commands supported by this actor implementation.
    */
  type ArchiveContentCommand = ArchiveCommands.ReadArchiveContentCommand |
    ArchiveCommands.UpdateArchiveContentCommand |
    ArchiveCommands.ReadMediumContentCommand

  /**
    * Type alias for a map that stores content actors for the managed media.
    */
  private type MediaContentMap = Map[Checksums.MediumChecksum, ActorRef[MediumContentActor.MediumContentCommand]]

  /** The prefix used for IDs generated for artists. */
  private val ArtistIDPrefix = "art"

  /** The prefix used for IDs generated for albums. */
  private val AlbumIDPrefix = "alb"

  /**
    * An enumeration class defining internal commands the actor sends to
    * itself to handle other commands.
    */
  private enum InternalArchiveContentCommand:
    /**
      * A command to construct a [[ArchiveModel.MediaFileDownloadInfo]] object
      * based on information that has already been retrieved.
      *
      * @param fileInfoResponse the response for file information
      * @param replyTo          the actor to receive the response
      */
    case ConstructDownloadInfo(fileInfoResponse: ArchiveCommands.GetFileResponse[ArchiveModel.MediaFileInfo],
                               replyTo: ActorRef[ArchiveCommands.GetFileResponse[ArchiveModel.MediaFileDownloadInfo]])
  end InternalArchiveContentCommand

  /**
    * An internally used data class to associate an actor to manage the content
    * of a medium with the ID of this medium.
    *
    * @param mediumID    the medium ID
    * @param mediumActor the actor responsible for this medium
    */
  private case class MediumWithActor(mediumID: Checksums.MediumChecksum,
                                     mediumActor: ActorRef[MediumContentActor.MediumContentCommand])

  /**
    * A type collecting all commands this actor needs to handle. This is the
    * combination of the public commands and the internal commands.
    */
  private type CommandType = ArchiveContentCommand | InternalArchiveContentCommand

  /**
    * A factory trait for creating new instances of the archive content actor.
    */
  trait Factory:
    /**
      * Returns a [[Behavior]] for creating a new actor instance.
      *
      * @param fileActorFactory  the factory for the media files actor
      * @param statsActorFactory the factory for the statistics actor
      * @return the [[Behavior]] for the new actor instance
      */
    def apply(fileActorFactory: MediaFileActor.Factory = MediaFileActor.behavior,
              statsActorFactory: ArchiveStatisticsActor.Factory = ArchiveStatisticsActor.behavior):
    Behavior[ArchiveContentCommand]
  end Factory

  /**
    * A default [[Factory]] instance that can be used to create new actor
    * instances.
    */
  final val behavior: Factory = (fileActorFactory, statsActorFactory) =>
    setUpBehavior(fileActorFactory, statsActorFactory).narrow

  /**
    * Returns the [[Behavior]] of a new actor instance.
    *
    * @param fileActorFactory  the factory to create a media file actor
    * @param statsActorFactory the factory for the statistics actor
    * @return the [[Behavior]] of the new instance
    */
  private def setUpBehavior(fileActorFactory: MediaFileActor.Factory,
                            statsActorFactory: ArchiveStatisticsActor.Factory): Behavior[CommandType] =
    Behaviors.setup[CommandType]: ctx =>
      import ctx.executionContext
      val artistIdManager = ctx.spawn(IdManagerActor.newInstance(ArtistIDPrefix), "artistIdManager")
      val albumIdManager = ctx.spawn(IdManagerActor.newInstance(AlbumIDPrefix), "albumIdManager")
      val fileManager = ctx.spawn(fileActorFactory(), "fileActor")
      val statisticsActor = ctx.spawn(statsActorFactory(), "statisticsActor")

      given ActorSystem[?] = ctx.system

      // A large timeout for ask operations. Timeouts are actually handled by clients of this actor.
      given Timeout(1.hour)

      /**
        * The main command handler function for the archive content actor.
        *
        * @param mediaOverviews the current list of available media
        * @param media          a map with medium details for all known media
        * @param mediaContent   a map with actors for the content of media
        * @return the updated behavior
        */
      def handle(mediaOverviews: List[ArchiveModel.MediumOverview],
                 media: Map[Checksums.MediumChecksum, ArchiveModel.MediumDetails],
                 mediaContent: MediaContentMap,
                 updateTime: Long): Behavior[CommandType] =
        Behaviors.receiveMessage:
          case ArchiveCommands.UpdateArchiveContentCommand.AddMedium(medium) =>
            ctx.log.info("Added medium {}.", medium.overview)
            statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMedium(medium.id, medium.archiveName)
            val (_, nextMediaContent) = contentActorFor(ctx, mediaContent, medium.id, artistIdManager, albumIdManager)
            handle(medium.overview :: mediaOverviews, media + (medium.id -> medium), nextMediaContent, now)

          case ArchiveCommands.UpdateArchiveContentCommand.AddMediaFile(mediumID, fileUri, metadata) =>
            statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(mediumID, metadata)
            val (actor, nextMediaContent) = contentActorFor(
              ctx,
              mediaContent,
              mediumID,
              artistIdManager,
              albumIdManager
            )
            actor ! metadata
            fileManager ! MediaFileActor.MediaFileCommand.AddFile(mediumID, fileUri, metadata)
            handle(mediaOverviews, media, nextMediaContent, now)

          case ArchiveCommands.ReadArchiveContentCommand.GetMedia(replyTo) =>
            replyTo ! ArchiveCommands.GetMediaResponse(mediaOverviews)
            Behaviors.same

          case ArchiveCommands.ReadArchiveContentCommand.GetMedium(id, replyTo) =>
            replyTo ! ArchiveCommands.GetMediumResponse(id, media.get(id))
            Behaviors.same

          case ArchiveCommands.ReadArchiveContentCommand.GetFileInfo(fileID, replyTo) =>
            fileManager ! MediaFileActor.MediaFileCommand.GetFileInfo(fileID, replyTo)
            Behaviors.same

          case ArchiveCommands.ReadArchiveContentCommand.GetFileDownloadInfo(fileID, replyTo) =>
            ctx.ask[MediaFileActor.MediaFileCommand, ArchiveCommands.GetFileResponse[ArchiveModel.MediaFileInfo]](
              fileManager,
              ref => MediaFileActor.MediaFileCommand.GetFileInfo(fileID, ref)
            ):
              case Success(response) =>
                InternalArchiveContentCommand.ConstructDownloadInfo(response, replyTo)
              case Failure(exception) =>
                // This should actually not happen.
                ctx.log.error("Failed to retrieve file information.", exception)
                InternalArchiveContentCommand.ConstructDownloadInfo(
                  ArchiveCommands.GetFileResponse(fileID, None),
                  replyTo
                )
            Behaviors.same

          case ArchiveCommands.ReadArchiveContentCommand.GetUpdateTime(replyTo) =>
            replyTo ! ArchiveCommands.ArchiveUpdateTime(updateTime)
            Behaviors.same

          case ArchiveCommands.ReadArchiveContentCommand.GetStatistics(replyTo) =>
            statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.GetStatistics(replyTo)
            Behaviors.same

          case ArchiveCommands.ReadArchiveContentCommand.GetMediaFilesSource(replyTo) =>
            val source = createMediaFilesSource(mediaContent)
            replyTo ! ArchiveCommands.MediaFilesSource(source)
            Behaviors.same

          case req@ArchiveCommands.ReadMediumContentCommand.GetArtists(mediumID, replyTo) =>
            handleMediumRequest(req, mediumID, replyTo, mediaContent)

          case req@ArchiveCommands.ReadMediumContentCommand.GetAlbums(mediumID, replyTo) =>
            handleMediumRequest(req, mediumID, replyTo, mediaContent)

          case req@ArchiveCommands.ReadMediumContentCommand.GetSongsForArtist(mediumID, _, replyTo) =>
            handleMediumRequest(req, mediumID, replyTo, mediaContent)

          case req@ArchiveCommands.ReadMediumContentCommand.GetSongsForAlbum(mediumID, _, replyTo) =>
            handleMediumRequest(req, mediumID, replyTo, mediaContent)

          case req@ArchiveCommands.ReadMediumContentCommand.GetAlbumsForArtist(mediumID, _, replyTo) =>
            handleMediumRequest(req, mediumID, replyTo, mediaContent)

          case req@ArchiveCommands.ReadMediumContentCommand.GetSongIDs(mediumID, replyTo) =>
            handleMediumRequest(req, mediumID, replyTo, mediaContent)

          case c: InternalArchiveContentCommand.ConstructDownloadInfo =>
            val result = for
              fileInfo <- c.fileInfoResponse.optResult
              medium <- media.get(fileInfo.mediumID)
            yield ArchiveModel.MediaFileDownloadInfo(fileInfo.fileUri, medium.archiveName)
            c.replyTo ! ArchiveCommands.GetFileResponse(c.fileInfoResponse.fileID, result)
            Behaviors.same

      handle(Nil, Map.empty, Map.empty, now)

  /**
    * Obtains the content actor for a specific medium from the given map. If it
    * does not exist, it is created now. Result is the actor and the map, which
    * may have been updated.
    *
    * @param ctx             the actor context
    * @param map             the map with actors
    * @param id              the ID of the affected medium
    * @param artistIdManager the actor managing artist IDs
    * @param albumIdManager  the actor managing album IDs
    * @return the actor and the possibly updated map
    */
  private def contentActorFor(ctx: ActorContext[CommandType],
                              map: MediaContentMap,
                              id: Checksums.MediumChecksum,
                              artistIdManager: ActorRef[IdManagerActor.QueryIdCommand],
                              albumIdManager: ActorRef[IdManagerActor.QueryIdCommand]):
  (ActorRef[MediumContentActor.MediumContentCommand], MediaContentMap) =
    map.get(id) match
      case Some(actor) =>
        (actor, map)
      case None =>
        val actor = ctx.spawn(
          MediumContentActor(id.checksum, artistIdManager, albumIdManager),
          "mediumContent_" + id.checksum
        )
        (actor, map + (id -> actor))

  /**
    * Handles a request for data of a specific medium in a generic way. If the
    * affected medium is known, this function passes the request to the actor
    * managing the content of this medium. Otherwise, it sends a response with
    * an empty (''None'') dataset.
    *
    * @param req          the request to be processed
    * @param mediumID     the ID of the affected medium
    * @param replyTo      the actor to send the response to
    * @param mediaContent the map with content actors for media
    * @tparam DATA the type of the requested data
    * @return the next behavior
    */
  private def handleMediumRequest[DATA](req: ArchiveCommands.ReadMediumContentCommand,
                                        mediumID: Checksums.MediumChecksum,
                                        replyTo: ActorRef[ArchiveCommands.GetMediumDataResponse[DATA]],
                                        mediaContent: MediaContentMap): Behavior[CommandType] =
    mediaContent.get(mediumID) match
      case Some(actor) =>
        actor ! req
      case None =>
        replyTo ! ArchiveCommands.GetMediumDataResponse(req, None)
    Behaviors.same

  /**
    * Returns the current time which is used to set the timestamp of the last
    * update of the archive's content.
    *
    * @return the current time
    */
  private def now: Long = System.nanoTime()

  /**
    * Creates a [[Source]] that allows the iteration over all albums and songs
    * managed by the provided content actors.
    *
    * @param contentActors the content actors for the known media
    * @param timeout       the timeout for querying actors
    * @param system        the actor system
    * @param ec            the execution context
    * @return the [[Source]] for the iteration
    */
  private def createMediaFilesSource(contentActors: MediaContentMap)
                                    (using timeout: Timeout, system: ActorSystem[?], ec: ExecutionContext):
  Source[ArchiveCommands.MediaFileIterationItem, NotUsed] =
    Source(contentActors.toList)
      .mapAsync(8): (medium, actor) =>
        actor.ask[ArchiveCommands.GetMediumDataResponse[ArchiveModel.AlbumInfo]]: ref =>
          ArchiveCommands.ReadMediumContentCommand.GetAlbums(medium, ref)
        .map(_ -> MediumWithActor(medium, actor))
      .mapConcat: (albums, mediumActor) =>
        albums.optResult.getOrElse(Nil).map(_ -> mediumActor)
      .mapAsync(4): (album, mediumActor) =>
        mediumActor.mediumActor.ask[ArchiveCommands.GetMediumDataResponse[MediaMetadata]]: ref =>
          ArchiveCommands.ReadMediumContentCommand.GetSongsForAlbum(mediumActor.mediumID, album.id, ref)
        .map: response =>
          ArchiveCommands.MediaFileIterationItem(mediumActor.mediumID, album, response.optResult.getOrElse(Nil))
