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

/**
  * An action task class for starting radio playback.
  *
  * The task disables the playback actions in the UI and publishes the start
  * command on the message bus so that it is processed by the radio platform.
  *
  * @param controller the radio controller
  * @param messageBus the system message bus
  */
class StartPlaybackTask(controller: RadioController, messageBus: MessageBus) extends Runnable:
  override def run(): Unit =
    controller.playerActionTriggered()
    messageBus.publish(RadioPlayerCommands.StartPlayback)
