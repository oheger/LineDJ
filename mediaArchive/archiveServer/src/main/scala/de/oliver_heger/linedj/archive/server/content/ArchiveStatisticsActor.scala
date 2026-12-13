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
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.actor.typed.{ActorRef, Behavior}

import scala.concurrent.duration.DurationInt

/**
  * An object providing an actor implementation for calculating statistics
  * about the media files hosted in the archives managed by a server.
  *
  * An actor instance is passed messages about the media and the single media
  * files the server can serve. It builds up information by aggregating some of
  * the metadata properties that can be queried by another command.
  */
object ArchiveStatisticsActor:
  /**
    * An enumeration defining the commands supported by this actor.
    */
  enum StatisticsCommand:
    /**
      * A command notifying this actor that a medium is hosted in a specific
      * archive managed by this server.
      *
      * This actor is actually only interested in metadata about media files,
      * but it also aggregates statistics about single archives. The metadata
      * of media files does not contain an information about the archive the
      * file belongs to, but only the ID of the contained medium. Therefore,
      * this command is required to construct an association between media and
      * archives. Note that the order of commands is not guaranteed. So,
      * commands about media files may be received before the information
      * about the owning medium and its archive arrives.
      *
      * @param mediumID    the ID of the medium
      * @param archiveName the name of the archive hosting this medium
      */
    case AddMedium(mediumID: Checksums.MediumChecksum,
                   archiveName: String)

    /**
      * A command notifying this actor that a media file belonging to a
      * specific medium is hosted by this server.
      *
      * @param mediumID the ID of the owning medium
      * @param metadata the metadata of the media file
      */
    case AddMediaFile(mediumID: Checksums.MediumChecksum,
                      metadata: MediaMetadata)

    /**
      * A command that queries the currently aggregated statistics information.
      * The actor reacts by sending the current server statistics to the
      * referenced recipient.
      *
      * @param replyTo to actor to send the response to
      */
    case GetStatistics(replyTo: ActorRef[ArchiveModel.ServerStatistics])

  /**
    * Constant for an initial archive statistics that represents an empty
    * archive without any media files.
    */
  private val InitialArchiveStatistics = ArchiveModel.ArchiveStatistics(
    numberOfFiles = 0,
    size = 0,
    playbackDuration = 0.millis,
    unknownDuration = false
  )

  /**
    * Constant for an initial server statistics object representing the state
    * before any data has been added to this actor.
    */
  private val InitialServerStatistics = ArchiveModel.ServerStatistics(InitialArchiveStatistics, Map.empty)

  /** Constant for the initial actor state. */
  private val InitialState = StatisticsState(InitialServerStatistics, Map.empty, Nil)

  /**
    * An internal data class storing the information managed by this actor. It
    * also provides methods to update the state when new information comes in.
    * Since information about media and the archives they belong to can arrive
    * after media file information referring to those media, it may be the case
    * that _AddMediaFile_ messages cannot be fully processed immediately. They
    * have to be stored until it is known to which archive they belong.
    *
    * @param statistics      the current aggregated server statistics
    * @param mediumMapping   a mapping from medium IDs to archive names
    * @param pendingAddMedia messages that cannot yet be processed
    */
  private case class StatisticsState(statistics: ArchiveModel.ServerStatistics,
                                     mediumMapping: Map[Checksums.MediumChecksum, String],
                                     pendingAddMedia: List[(Checksums.MediumChecksum, MediaMetadata)]):
    /**
      * Updates this state with information about a medium. The association
      * between the medium and its archive is recorded. If there are files
      * pending for this medium, they can now be processed.
      *
      * @param mediumID    the medium ID
      * @param archiveName the archive this medium belongs to
      * @return the updated state
      */
    def updateForMedium(mediumID: Checksums.MediumChecksum, archiveName: String): StatisticsState =
      val nextMediumMapping = mediumMapping + (mediumID -> archiveName)
      val (pending, other) = pendingAddMedia.partition(_._1 == mediumID)
      val oldArchiveStats = statistics.archiveStatistics.getOrElse(archiveName, InitialArchiveStatistics)
      val archiveStats = pending.foldRight(oldArchiveStats): (p, stats) =>
        updateStatistics(stats, p._2)
      val nextStatistics = statistics.copy(
        archiveStatistics = statistics.archiveStatistics + (archiveName -> archiveStats)
      )
      StatisticsState(nextStatistics, nextMediumMapping, other)

    /**
      * Updates this state with information about a media file. The aggregated
      * server statistics can always been updated. Whether the new information
      * can be fully processed depends on the current medium mapping: if the
      * name of the archive is already known, the corresponding archive's
      * statistics can be updated; otherwise, the data has to be stored until
      * this information becomes available.
      *
      * @param mediumID the medium ID
      * @param metadata the metadata of the new file
      * @return the updated state
      */
    def updateForFile(mediumID: Checksums.MediumChecksum, metadata: MediaMetadata): StatisticsState =
      val nextAggregatedStats = updateStatistics(statistics.aggregatedStatistics, metadata)
      mediumMapping.get(mediumID) match
        case Some(archiveName) =>
          val nextArchiveStats = updateStatistics(statistics.archiveStatistics(archiveName), metadata)
          val nextStatistics = ArchiveModel.ServerStatistics(
            aggregatedStatistics = nextAggregatedStats,
            archiveStatistics = statistics.archiveStatistics + (archiveName -> nextArchiveStats)
          )
          copy(statistics = nextStatistics)

        case None =>
          val nextStatistics = statistics.copy(aggregatedStatistics = nextAggregatedStats)
          copy(
            statistics = nextStatistics,
            pendingAddMedia = (mediumID, metadata) :: pendingAddMedia
          )
  end StatisticsState

  /**
    * A factory trait for creating new instances of this actor implementation.
    */
  trait Factory:
    /**
      * Returns the [[Behavior]] for creating a new actor instance.
      *
      * @return the behavior for the new actor
      */
    def apply(): Behavior[StatisticsCommand]

  /** A default factory for creating new actor instances. */
  final val behavior: Factory = () => handleCommand(InitialState)

  /**
    * The main command handler function of this actor.
    *
    * @param state the current state of this actor
    * @return the next behavior of this actor
    */
  private def handleCommand(state: StatisticsState): Behavior[StatisticsCommand] =
    Behaviors.receiveMessage:
      case StatisticsCommand.GetStatistics(replyTo) =>
        replyTo ! state.statistics
        Behaviors.same

      case StatisticsCommand.AddMedium(mediumID, archiveName) =>
        handleCommand(state.updateForMedium(mediumID, archiveName))

      case StatisticsCommand.AddMediaFile(mediumID, metadata) =>
        handleCommand(state.updateForFile(mediumID, metadata))

  /**
    * Returns a new statistics object that adds the information of another
    * media file with the provided metadata.
    *
    * @param statistics the statistics to update
    * @param metadata   the metadata of another file in this archive
    * @return the updated statistics
    */
  private def updateStatistics(statistics: ArchiveModel.ArchiveStatistics, metadata: MediaMetadata):
  ArchiveModel.ArchiveStatistics =
    ArchiveModel.ArchiveStatistics(
      numberOfFiles = statistics.numberOfFiles + 1,
      size = statistics.size + metadata.size,
      playbackDuration = metadata.duration.map(ms => statistics.playbackDuration + ms.millis)
        .getOrElse(statistics.playbackDuration),
      unknownDuration = if metadata.duration.isEmpty then true else statistics.unknownDuration
    )
