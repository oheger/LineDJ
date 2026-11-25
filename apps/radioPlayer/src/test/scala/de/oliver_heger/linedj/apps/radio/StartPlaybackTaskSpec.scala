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

package de.oliver_heger.linedj.apps.radio

import de.oliver_heger.linedj.platform.comm.MessageBus
import de.oliver_heger.linedj.platform.radio.RadioPlayerCommands
import org.mockito.Mockito.*
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatestplus.mockito.MockitoSugar

/**
  * Test class for [[StartPlaybackTask]].
  */
class StartPlaybackTaskSpec extends AnyFlatSpec with MockitoSugar:
  "A StartPlaybackTask" should "publish the start command" in:
    val controller = mock[RadioController]
    val messageBus = mock[MessageBus]
    val task = new StartPlaybackTask(controller, messageBus)

    task.run()

    verify(controller).playerActionTriggered()
    verify(messageBus).publish(RadioPlayerCommands.StartPlayback)
