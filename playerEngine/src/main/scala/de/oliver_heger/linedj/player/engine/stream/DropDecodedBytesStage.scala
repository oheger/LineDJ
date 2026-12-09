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

import de.oliver_heger.linedj.player.engine.stream.AudioEncodingStage.{AudioChunk, AudioData, AudioStreamHeader}
import org.apache.pekko.stream.stage.{GraphStage, GraphStageLogic, InHandler, OutHandler}
import org.apache.pekko.stream.{Attributes, FlowShape, Inlet, Outlet}

/**
  * A flow stage that drops a given number of decoded bytes from an audio
  * stream.
  *
  * This stage is used when playback is resumed at a position that is only
  * known in the decoded audio stream. In this case, the complete source has to
  * be decoded from the beginning, and the already played part has to be
  * discarded. Unlike [[de.oliver_heger.linedj.io.stream.DropBytesStage]], this
  * stage operates on [[AudioData]]. The source positions of the chunks are not
  * changed, because they already refer to the beginning of the complete
  * decoded stream.
  *
  * The header of the stream is passed through unchanged. Once the configured
  * number of bytes has been dropped, all remaining chunks are forwarded as
  * they are.
  *
  * @param offset the number of decoded bytes to drop
  */
private class DropDecodedBytesStage(offset: Long) extends GraphStage[FlowShape[AudioData, AudioData]]:
  private val in = Inlet[AudioData]("DropDecodedBytesStage.in")
  private val out = Outlet[AudioData]("DropDecodedBytesStage.out")

  override def shape: FlowShape[AudioData, AudioData] = FlowShape.of(in, out)

  override def createLogic(inheritedAttributes: Attributes): GraphStageLogic =
    new GraphStageLogic(shape):
      /** The number of decoded bytes still to drop. */
      private var remaining: Long = offset

      setHandler(in, new InHandler:
        override def onPush(): Unit =
          grab(in) match
            case header: AudioStreamHeader =>
              push(out, header)
            case chunk: AudioChunk =>
              if remaining <= 0 then
                push(out, chunk)
              else if chunk.data.size <= remaining then
                remaining -= chunk.data.size
                pull(in)
              else
                val dropped = remaining.toInt
                remaining = 0
                push(out, chunk.copy(data = chunk.data.drop(dropped)))
      )

      setHandler(out, new OutHandler:
        override def onPull(): Unit = pull(in)
      )
end DropDecodedBytesStage
