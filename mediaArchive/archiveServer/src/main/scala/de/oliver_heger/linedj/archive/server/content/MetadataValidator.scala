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
