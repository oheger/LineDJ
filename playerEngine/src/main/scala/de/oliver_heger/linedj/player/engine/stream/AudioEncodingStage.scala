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

package de.oliver_heger.linedj.player.engine.stream

import de.oliver_heger.linedj.io.DynamicInputStream
import de.oliver_heger.linedj.player.engine.{AudioStreamFactory, PlaybackOffset, PlaybackOffsetType}
import de.oliver_heger.linedj.player.engine.stream.AudioEncodingStage.{AudioChunk, AudioData, AudioStreamHeader, MaxEmptyReads}
import org.apache.pekko.stream.stage.{GraphStage, GraphStageLogic, InHandler, OutHandler, StageLogging}
import org.apache.pekko.stream.{Attributes, FlowShape, Inlet, Outlet}
import org.apache.pekko.util.ByteString

import javax.sound.sampled.{AudioFormat, AudioInputStream}
import scala.annotation.tailrec

object AudioEncodingStage:
  /** The default size of the in-memory buffer used by the stage. */
  final val DefaultInMemoryBufferSize: Int = 2 * 1024 * 1024

  /**
    * The maximum number of consecutive empty reads from the encoder stream
    * that are tolerated before the input buffer is considered invalid.
    *
    * Decoders for compressed audio formats may temporarily return no data when
    * playback starts at an arbitrary position, for instance because they have
    * to resynchronize or because they need some frames to fill their internal
    * buffers. Such an empty read is not an error; discarding the buffered input
    * in this situation would skip a large part of the audio stream. If the
    * decoder did not consume any input for an empty read, it is retried up to
    * this number of times.
    */
  private val MaxEmptyReads = 16

  /**
    * A class defining the header of an audio stream. An instance of this class
    * is sent as very first element of the stream to following stages. The
    * information stored here can be used to set up the infrastructure for 
    * playing audio.
    *
    * @param format the [[AudioFormat]] for the audio data
    */
  final case class AudioStreamHeader(format: AudioFormat)

  /**
    * A class defining a chunk of audio data in an audio stream. An instance
    * includes the raw audio data. After the initial header (an instance of
    * [[AudioStreamHeader]]), all following elements in the stream are objects
    * of this class.
    *
    * @param data           the actual audio data
    * @param sourcePosition the position in the source stream of this chunk
    */
  final case class AudioChunk(data: ByteString, sourcePosition: PlaybackOffset)

  /**
    * Definition for the type of the objects sent through an audio stream. This
    * is the output type of [[AudioEncodingStage]].
    */
  type AudioData = AudioStreamHeader | AudioChunk
end AudioEncodingStage

/**
  * A [[GraphStage]] implementation that handles the encoding of audio data for
  * audio playback.
  *
  * The stage is configured with a data object that includes a function for
  * creating an _AudioInputStream_ for a provided stream returning the data
  * from the source. The data passed downstream is read from this encoding
  * stream. It can be fed into a line for audio playback. To enable a dynamic
  * setup of a line, the data format supports a header with a format 
  * description of the audio data that follows. This is reflected in the output
  * type of this stage. Except for a single header, objects of type
  * [[AudioChunk]] are passed downstream. Such objects contain a chunk of data
  * and the position of this data in the encoded source stream. The latter is
  * needed to produce correct playback progress events. If playback is resumed,
  * the corresponding start offset needs to be added to these positions (since
  * they are relative to the data that flow through this state). Therefore, the
  * start offset can be passed as a parameter to the constructor. The position
  * is determined via the [[AudioStreamFactory.SourcePositionFunc]] of the
  * playback data if available; otherwise, it is based on the number of decoded
  * bytes produced by this stage. In the latter case, playback has to start at
  * the beginning of the source, since the decoded position refers to the start
  * of the decoded stream.
  *
  * The stage manages a buffer with audio data obtained from upstream. Only if 
  * this buffer is sufficiently filled (what this means exactly depends on the
  * audio format), data can be read from the _AudioInputStream_ and passed
  * downstream. The maximum size of this buffer can be configured via a
  * constructor argument.
  *
  * @param playbackData       information how to encode and play the audio data
  * @param inMemoryBufferSize the size of the buffer in memory
  * @param startOffset        the start offset where playback is resumed; for a
  *                           byte position, the value is added to the positions
  *                           reported by the source position function
  */
class AudioEncodingStage(playbackData: AudioStreamFactory.AudioStreamPlaybackData,
                         inMemoryBufferSize: Int = DefaultInMemoryBufferSize,
                         startOffset: PlaybackOffset = PlaybackOffset.Zero)
  extends GraphStage[FlowShape[ByteString, AudioData]]:
  private val in = Inlet[ByteString]("AudioEncoding.in")
  private val out = Outlet[AudioData]("AudioEncoding.out")

  override def shape: FlowShape[ByteString, AudioData] = FlowShape.of(in, out)

  override def createLogic(inheritedAttributes: Attributes): GraphStageLogic =
    new GraphStageLogic(shape) with StageLogging:
      /** A stream serving as buffer for data from upstream. */
      private val dataStream = new DynamicInputStream

      /** The stream implementing the encode operation. */
      private var optEncodedStream: Option[AudioInputStream] = None

      /** The current limit of available data. */
      private var limit = playbackData.streamFactoryLimit

      /**
        * The buffer for reading from the encoder stream. It is created when
        * the audio buffer size can be determined from the audio format to be
        * played.
        */
      private var buffer: Array[Byte] = _

      /**
        * A flag whether the header for the audio stream has already been
        * pushed downstream. This needs to be done once before actual encoded
        * audio data is pushed.
        */
      private var headerPushed = false

      /**
        * The number of consecutive empty reads from the encoder stream.
        */
      private var emptyReadCount = 0

      /**
        * A counter for the decoded bytes that have been produced so far. It is
        * used to determine the playback position if the audio stream factory
        * cannot provide an exact position in the compressed source stream.
        */
      private var decodedBytes = 0L

      override def preStart(): Unit =
        super.preStart()
        if playbackData.streamFactoryLimit > inMemoryBufferSize then
          val exception = new IllegalArgumentException(
            s"Invalid parameters for AudioEncodingStage. Stream factory limit ${playbackData.streamFactoryLimit} " +
              s"is greater than memory buffer size $inMemoryBufferSize."
          )
          log.error(exception, "Terminating audio stream.")
          failStage(exception)

      setHandler(in, new InHandler {
        override def onUpstreamFinish(): Unit =
          dataStream.complete()
          pushIfPossible()

        override def onPush(): Unit =
          dataStream.append(grab(in))
          pushIfPossible()
          pullIfPossible()
      })

      setHandler(out, new OutHandler {
        override def onPull(): Unit =
          pushIfPossible()
          pullIfPossible()
      })

      /**
        * Checks all conditions for pushing a new element downstream. If these
        * are fulfilled, an element is actually pushed. This function also
        * detects the end of the stream.
        */
      @tailrec private def pushIfPossible(): Unit =
        if dataStream.completed && dataStream.available() == 0 then
          complete(out)
        else if isAvailable(out) then
          if dataStream.completed || dataStream.available() >= limit then
            val stream = getOrCreateEncodedStream()
            if !headerPushed then
              push(out, AudioStreamHeader(stream.getFormat))
              headerPushed = true
            else
              val consumedBeforeRead = dataStream.bytesConsumed
              val size = stream.read(buffer)
              if size > 0 then
                emptyReadCount = 0
                val position = playbackData.sourcePositionFunc(stream) match
                  case Some(bytePosition) =>
                    val startValue = startOffset.offsetType match
                      case PlaybackOffsetType.BytePosition => startOffset.value
                      case PlaybackOffsetType.DecodedPosition => 0L
                    PlaybackOffset.bytePosition(startValue + bytePosition)
                  case None =>
                    PlaybackOffset.decodedPosition(decodedBytes)
                decodedBytes += size
                push(out, AudioChunk(ByteString.fromArray(buffer, 0, size), position))
              else if dataStream.bytesConsumed == consumedBeforeRead && emptyReadCount < MaxEmptyReads then
                // An empty read during which the decoder did not consume any
                // input is not necessarily an error: decoders for compressed
                // formats may need a few attempts to resynchronize or to fill
                // their internal buffers. Retry without discarding buffered
                // input, since this could skip a large part of the stream.
                emptyReadCount += 1
                pushIfPossible()
              else if dataStream.completed then
                completeStage()
              else
                // The encoder stream keeps returning no data although input is
                // available (or it consumed input without producing output).
                // Consider the buffered data invalid and clear it, in the hope
                // that further data from upstream can be encoded.
                emptyReadCount = 0
                log.info("Clearing buffer, since playback has stalled.")
                dataStream.clear()

      /**
        * Checks all conditions for pulling a new element from upstream. Here
        * especially the free capacity of the in-memory buffer needs to be
        * checked. If possible, the ''in'' port is pulled.
        */
      private def pullIfPossible(): Unit =
        if !hasBeenPulled(in) && !isClosed(in) then
          if dataStream.available() < inMemoryBufferSize then
            pull(in)

      /**
        * Returns the stream for encoding data. Creates it using the factory if
        * it has not yet been obtained.
        *
        * @return the encoding stream
        */
      private def getOrCreateEncodedStream(): AudioInputStream =
        optEncodedStream match
          case Some(stream) =>
            stream
          case None =>
            log.info("Creating audio stream with a buffer of {} bytes.", dataStream.available())
            val stream = playbackData.streamCreator(dataStream)
            val format = stream.getFormat
            buffer = new Array(AudioStreamFactory.audioBufferSize(format))
            limit = buffer.length
            optEncodedStream = Some(stream)
            stream
