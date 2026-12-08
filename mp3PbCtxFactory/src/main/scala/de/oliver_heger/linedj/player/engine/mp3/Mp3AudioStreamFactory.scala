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

package de.oliver_heger.linedj.player.engine.mp3

import de.oliver_heger.linedj.player.engine.AudioStreamFactory
import de.oliver_heger.linedj.player.engine.AudioStreamFactory.AudioStreamPlaybackData
import javazoom.spi.PropertiesContainer

import java.io.InputStream
import javax.sound.sampled.{AudioFormat, AudioInputStream, AudioSystem}

object Mp3AudioStreamFactory:
  /** The expected file extension for audio files supported by this factory. */
  final val FileExtension = "mp3"

  /**
    * Constant for the amount of data that should be available in the audio
    * stream before the audio stream can be obtained.
    */
  private val Mp3StreamFactoryLimit = 1048570
end Mp3AudioStreamFactory

/**
  * An implementation of [[AudioStreamFactory]] that handles MP3 audio streams.
  *
  * This implementation requires additional libraries to be present in the
  * classpath that can encode MP3 audio data.
  */
class Mp3AudioStreamFactory extends AudioStreamFactory:
  import Mp3AudioStreamFactory.*
  
  override def playbackDataFor(uri: String): Option[AudioStreamPlaybackData] =
    if AudioStreamFactory.isFileExtensionIgnoreCase(uri, FileExtension) then
      val playbackData = AudioStreamPlaybackData(streamCreator = createAudioStream,
        streamFactoryLimit = Mp3StreamFactoryLimit,
        sourcePositionFunc = sourcePosition)
      Some(playbackData)
    else
      None

  /**
    * Determines the current position in the MP3 source stream based on the
    * frame information provided by the mp3spi decoder. The decoder reports the
    * number of bytes of all frames it has decoded so far. This value is not
    * affected by the read-ahead of the decoder. By subtracting the size of the
    * last decoded frame, the position is biased slightly backwards, so that a
    * resumed playback repeats at most one frame instead of skipping audio.
    *
    * @param stream the stream to query
    * @return the position in the source stream, or _None_ if the stream does
    *         not provide frame information
    */
  private def sourcePosition(stream: AudioInputStream): Option[Long] =
    stream match
      case container: PropertiesContainer =>
        val properties = container.properties()
        for
          position <- numberProperty(properties, "mp3.position.byte")
          frameSize <- numberProperty(properties, "mp3.frame.size.bytes")
        yield math.max(0L, position - frameSize)
      case _ => None

  /**
    * Reads a numeric property from the properties of an MP3 decoder.
    *
    * @param properties the properties map
    * @param key        the key of the property
    * @return the value of the property as ''Long''
    */
  private def numberProperty(properties: java.util.Map[?, ?], key: String): Option[Long] =
    Option(properties.get(key)).map(_.asInstanceOf[Number].longValue)

  /**
    * Creates an MP3 audio stream for the given input stream. Throws an
    * exception if the format cannot be encoded.
    *
    * @param stream the input stream
    * @return the MP3 audio stream for this input and the format to obtain a 
    *         line
    */
  private def createAudioStream(stream: InputStream): AudioInputStream =
    val in = AudioSystem getAudioInputStream stream
    val baseFormat = in.getFormat
    val decodedFormat = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED,
      baseFormat.getSampleRate, 16, baseFormat.getChannels, baseFormat.getChannels * 2,
      baseFormat.getSampleRate, false)
    AudioSystem.getAudioInputStream(decodedFormat, in)
