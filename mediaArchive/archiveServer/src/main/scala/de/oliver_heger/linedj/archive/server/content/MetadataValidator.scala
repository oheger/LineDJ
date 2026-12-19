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
import org.apache.pekko.stream.scaladsl.Source

import scala.collection.immutable.Seq

/**
  * A module providing functionality to validate the metadata of media files.
  *
  * The archive server has endpoints to query information about inconsistent
  * or incomplete metadata in the media files it manages. This object
  * implements the validation rules to detect such issues. The general idea is
  * that the validation logic uses a stream to iterate over all media files
  * known to the server. This object has functions to convert the iteration
  * source to a source of validation errors of a specific type.
  */
object MetadataValidator:
  /**
    * Constant for the ID used to indicate an undefined album. Such albums are
    * excluded from the album metadata validation.
    */
  private val UndefinedAlbumID = "alb0"

  /** Constant for an undefined album property in internal consistency checks. */
  private val UndefinedAlbum = "Undefined"

  /** The track number assumed for songs without a defined track number. */
  private val UndefinedTrackNo = 1

  /** The inception year assumed for songs without a defined inception year. */
  private val UndefinedInceptionYear = 0

  /**
    * An internally used data class for storing information about an album that
    * is needed during validation.
    *
    * @param albumNames     a set with album names
    * @param inceptionYears a set with inception years
    * @param missingData    flag whether there are files with missing metadata
    * @param minTrackNo     the minimum track number of an album file
    * @param maxTrackNo     the maximum track number of an album file
    */
  private case class AlbumValidationData(albumNames: Set[String],
                                         inceptionYears: Set[Int],
                                         missingData: Boolean,
                                         minTrackNo: Int,
                                         maxTrackNo: Int):
    /**
      * Updates the information stored in this instance with the given metadata
      * object. After this method has been called for all files belonging
      * to the album, the complete validation information is available.
      *
      * @param data the metadata of a file
      * @return the updated [[AlbumValidationData]]
      */
    def update(data: MediaMetadata): AlbumValidationData =
      val track = data.trackNumber getOrElse UndefinedTrackNo
      AlbumValidationData(
        albumNames = albumNames + data.album.getOrElse(UndefinedAlbum),
        inceptionYears = inceptionYears + data.inceptionYear.getOrElse(UndefinedInceptionYear),
        missingData = missingData || isAlbumMetadataMissing(data),
        minTrackNo = math.min(minTrackNo, track),
        maxTrackNo = math.max(maxTrackNo, track)
      )

  /**
    * An empty object with album validation data. This is used as starting
    * point of a new validation operation.
    */
  private val EmptyAlbumValidationData = AlbumValidationData(
    albumNames = Set.empty,
    inceptionYears = Set.empty,
    missingData = false,
    minTrackNo = Int.MaxValue,
    maxTrackNo = 1
  )

  /**
    * Returns a [[Source]] for validation errors on metadata of media files
    * based on a [[Source]] to iterate over all albums and the files they
    * contain.
    *
    * @param source the source for the iteration
    * @return the source yielding the found validation errors
    */
  def validateMediaFiles(source: Source[ArchiveCommands.MediaFileIterationItem, NotUsed]):
  Source[ArchiveModel.MetadataValidationFailure, NotUsed] =
    source.mapConcat: item =>
      item.songs.flatMap(song => validateFileMetadata(item.mediumID, item.album.albumName, song))

  /**
    * Checks the metadata of a media file for missing data and returns a list
    * with the detected validation failures.
    *
    * @param mediumID the ID of the owning medium
    * @param album    the name of the owning album
    * @param metadata the metadata to check
    * @return a list with validation failures
    */
  def validateFileMetadata(mediumID: Checksums.MediumChecksum, album: String, metadata: MediaMetadata):
  List[ArchiveModel.MetadataValidationFailure] =
    def failure(error: ArchiveModel.MetadataError): ArchiveModel.MetadataValidationFailure =
      ArchiveModel.MetadataValidationFailure(
        itemID = metadata.checksum,
        mediumID = mediumID,
        name = metadata.title.getOrElse(metadata.checksum),
        context = album,
        error = error
      )

    val checks = List(
      metadata.title.isEmpty -> ArchiveModel.MetadataError.NoTitle,
      metadata.artist.isEmpty -> ArchiveModel.MetadataError.NoArtist,
      metadata.album.isEmpty -> ArchiveModel.MetadataError.NoAlbum,
      metadata.duration.isEmpty -> ArchiveModel.MetadataError.NoDuration,
      metadata.trackNumber.isEmpty -> ArchiveModel.MetadataError.NoTrackNo,
      metadata.inceptionYear.isEmpty -> ArchiveModel.MetadataError.NoInceptionYear
    )

    checks.collect:
      case (true, error) => failure(error)

  /**
    * Returns a [[Source]] for validation errors on album metadata based on a
    * [[Source]] to iterate over all albums and the files they contain.
    *
    * @param source the source for the iteration
    * @return the source yielding the found album validation errors
    */
  def validateAlbums(source: Source[ArchiveCommands.MediaFileIterationItem, NotUsed]):
  Source[ArchiveModel.MetadataValidationFailure, NotUsed] =
    source.mapConcat: item =>
      validateAlbumMetadata(item.mediumID, item.album, item.songs)

  /**
    * Checks the metadata of the files of an album for inconsistencies and
    * returns a list with the detected validation failures.
    *
    * @param mediumID the ID of the owning medium
    * @param album    the album information
    * @param songs    the metadata of the songs on this album
    * @return a list with validation failures
    */
  def validateAlbumMetadata(mediumID: Checksums.MediumChecksum,
                            album: ArchiveModel.AlbumInfo,
                            songs: Seq[MediaMetadata]): List[ArchiveModel.MetadataValidationFailure] =
    if songs.isEmpty || album.id == UndefinedAlbumID then
      Nil
    else
      val data = songs.foldLeft(EmptyAlbumValidationData)(_.update(_))
      val artistName = songs.find(_.artist.isDefined).flatMap(_.artist).getOrElse("")

      def failure(error: ArchiveModel.MetadataError): ArchiveModel.MetadataValidationFailure =
        ArchiveModel.MetadataValidationFailure(
          itemID = album.id,
          mediumID = mediumID,
          name = album.albumName,
          context = artistName,
          error = error
        )

      val checks = List(
        (data.albumNames.size != 1) -> ArchiveModel.MetadataError.InconsistentAlbum,
        data.missingData -> ArchiveModel.MetadataError.MissingFileMetadata,
        (data.maxTrackNo - data.minTrackNo + 1 != songs.size) -> ArchiveModel.MetadataError.InconsistentTrackNumber,
        (data.minTrackNo != 1) -> ArchiveModel.MetadataError.MinimumTrackNumberNotOne,
        (data.inceptionYears.size != 1) -> ArchiveModel.MetadataError.InconsistentInceptionYear
      )

      checks.collect:
        case (true, error) => failure(error)

  /**
    * Checks whether relevant metadata is missing in the given object. This is
    * used to detect missing data in the files of an album.
    *
    * @param data the metadata
    * @return **true** if data is missing; **false** otherwise
    */
  private def isAlbumMetadataMissing(data: MediaMetadata): Boolean =
    data.album.isEmpty || data.title.isEmpty || data.artist.isEmpty || data.duration.isEmpty ||
      data.inceptionYear.isEmpty || data.trackNumber.isEmpty
