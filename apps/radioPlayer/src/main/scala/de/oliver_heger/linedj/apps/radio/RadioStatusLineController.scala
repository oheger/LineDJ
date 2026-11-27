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

import de.oliver_heger.linedj.platform.radio.RadioPlayerState
import net.sf.jguiraffe.gui.app.ApplicationContext
import net.sf.jguiraffe.gui.builder.components.WidgetHandler
import net.sf.jguiraffe.gui.builder.components.model.StaticTextHandler
import net.sf.jguiraffe.resources.Message

object RadioStatusLineController:
  /** Resource key for the status text for normal playback. */
  private val ResKeyStatusPlaybackNormal = "txt_status_playback"

  /** Resource key for the status text for replacement playback. */
  private val ResKeyStatusPlaybackReplace = "txt_status_replacement"

  /** Resource key for a connection error message with an error code. */
  private val ResKeyStatusConnectionError = "txt_status_connection_error"
end RadioStatusLineController

/**
  * A helper class to manage the status line of the radio player application.
  *
  * The controller is updated with the current [[RadioPlayerState]]. It then
  * updates all managed UI controls to reflect this state.
  *
  * This method must be invoked in the event thread only.
  *
  * @param applicationContext the application context
  * @param statusText         the handler for the status line
  * @param errorIndicator     handler to the error indicator field
  */
class RadioStatusLineController(applicationContext: ApplicationContext,
                                 statusText: StaticTextHandler,
                                 errorIndicator: WidgetHandler):

  import RadioStatusLineController.*

  /**
    * Updates the status line to reflect the given radio player state.
    *
    * @param state the current state of the radio player
    */
  def updateState(state: RadioPlayerState): Unit =
    val sourceNames = state.radioSources.map(source => source.id -> source.name).toMap
    val errorState = state.optError.isDefined

    updateErrorIndicator(errorState)
    state.optError match
      case Some(errorCode) =>
        statusText.setText(applicationContext.getResourceText(
          new Message(null, ResKeyStatusConnectionError, errorCode)))
      case None =>
        updateStatusText(state, sourceNames)

  /**
    * Updates the status text based on the given radio player state.
    *
    * @param state       the current state of the radio player
    * @param sourceNames a mapping from source IDs to source names
    */
  private def updateStatusText(state: RadioPlayerState, sourceNames: Map[String, String]): Unit =
    state.optReplacementID.orElse(state.optCurrentSourceID) match
      case Some(sourceID) if !state.optCurrentSourceID.contains(sourceID) =>
        val name = sourceNames.getOrElse(sourceID, sourceID)
        statusText.setText(applicationContext.getResourceText(
          new Message(null, ResKeyStatusPlaybackReplace, name)))
      case _ =>
        statusText.setText(applicationContext.getResourceText(ResKeyStatusPlaybackNormal))

  /**
    * Changes the visibility of the error indicator to match the given error
    * state. If the visibility already corresponds to the error state, no
    * action is taken.
    *
    * @param errorState the current error state
    */
  private def updateErrorIndicator(errorState: Boolean): Unit =
    if errorIndicator.isVisible != errorState then
      errorIndicator.setVisible(errorState)
