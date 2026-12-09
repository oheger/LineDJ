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

package de.oliver_heger.linedj.player.engine

/**
  * An enumeration defining the meaning of a [[PlaybackOffset]] value.
  */
enum PlaybackOffsetType:
  /**
    * The offset refers to a position in the compressed source stream, for
    * instance the number of bytes of an MP3 file. Such an offset can be
    * passed directly to the archive when requesting a media file, so that
    * playback can start at this position without decoding the beginning of
    * the file.
    */
  case BytePosition

  /**
    * The offset refers to a position in the decoded audio stream. To resume
    * playback at such a position, the whole source has to be decoded, and the
    * already played part has to be dropped.
    */
  case DecodedPosition
end PlaybackOffsetType

object PlaybackOffset:
  /** A playback offset at the beginning of a source based on byte positions. */
  final val Zero = PlaybackOffset(0L, PlaybackOffsetType.BytePosition)

  /**
    * Creates a [[PlaybackOffset]] that refers to a compressed byte position.
    *
    * @param value the offset value
    * @return the playback offset
    */
  def bytePosition(value: Long): PlaybackOffset =
    PlaybackOffset(value, PlaybackOffsetType.BytePosition)

  /**
    * Creates a [[PlaybackOffset]] that refers to a decoded position.
    *
    * @param value the offset value
    * @return the playback offset
    */
  def decodedPosition(value: Long): PlaybackOffset =
    PlaybackOffset(value, PlaybackOffsetType.DecodedPosition)
end PlaybackOffset

/**
  * A data class describing a position at which playback can be resumed.
  *
  * The type of the offset determines how playback has to be started. A byte
  * position can be passed to the archive, so that it only delivers the data
  * starting at this position. A decoded position requires the full media file
  * to be decoded and the already played data to be dropped.
  *
  * @param value      the offset value
  * @param offsetType the type of this offset
  */
final case class PlaybackOffset(value: Long, offsetType: PlaybackOffsetType)
