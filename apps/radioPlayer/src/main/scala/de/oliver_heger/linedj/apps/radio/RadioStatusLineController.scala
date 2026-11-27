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

import de.oliver_heger.linedj.player.server.model.RadioModel
import net.sf.jguiraffe.gui.app.ApplicationContext
import net.sf.jguiraffe.gui.builder.components.WidgetHandler
import net.sf.jguiraffe.gui.builder.components.model.StaticTextHandler
import net.sf.jguiraffe.resources.Message

object RadioStatusLineController:
  /** Resource key for the status text for normal playback. */
  private val ResKeyStatusPlaybackNormal = "txt_status_playback"

  /** Resource key for the status text for replacement playback. */
  private val ResKeyStatusPlaybackReplace = "txt_status_replacement"

  /** Resource key for the initialization error message. */
  private val ResKeyStatusPlayerInitError = "txt_status_error"

  /** Resource key for a connection error message with an error code. */
  private val ResKeyStatusConnectionError = "txt_status_connection_error"
end RadioStatusLineController

/**
  * A helper class to manage the status line of the radio player application.
  *
  * An instance is notified about certain changes in the status of radio
  * playback, such as the source that is currently played, replacement sources,
  * or errors. It is then responsible for updating the status line accordingly.
  *
  * All functions must be invoked in the event thread only.
  *
  * @param applicationContext the application context
  * @param statusText         the handler for the status line
  * @param errorIndicator     handler to the error indicator field
  */
class RadioStatusLineController(applicationContext: ApplicationContext,
                                statusText: StaticTextHandler,
                                errorIndicator: WidgetHandler):

  import RadioStatusLineController.*

  /** A mapping from radio source IDs to their names. */
  private var sourceNames = Map.empty[String, String]

  /** Stores the ID of the currently selected source. */
  private var currentSourceID: Option[String] = None

  /**
    * Stores the ID of the source that is currently played. This is not
    * necessarily the selected source, but could also be a replacement.
    */
  private var playedSourceID: Option[String] = None

  /**
    * Stores a flag whether an error was recorded when playing the selected
    * source. In this state, the error indicator is displayed until the
    * selected source could be played successfully again.
    */
  private var errorState = false

  /**
    * Sets the radio sources available on the server. This information is used
    * to resolve the names of sources for the status line.
    *
    * @param sources the available radio sources
    */
  def setSources(sources: List[RadioModel.RadioSource]): Unit =
    sourceNames = sources.map(source => source.id -> source.name).toMap

  /**
    * Notifies this object of a change in the selected radio source.
    *
    * @param sourceID the ID of the new current radio source
    */
  def updateCurrentSource(sourceID: Option[String]): Unit =
    currentSourceID = sourceID

  /**
    * Notifies this object that playback of the given source has started. This
    * can be the current source or a replacement source.
    *
    * @param sourceID the ID of the source that is played
    */
  def sourceChanged(sourceID: String): Unit =
    setPlayedSource(sourceID)

  /**
    * Notifies this object that a replacement source has become active.
    *
    * @param sourceID the ID of the replacement source
    */
  def replacementStart(sourceID: String): Unit =
    setPlayedSource(sourceID)

  /**
    * Notifies this object that playback switched back to the current source.
    *
    * @param sourceID the ID of the current source
    */
  def replacementEnd(sourceID: String): Unit =
    setPlayedSource(sourceID)

  /**
    * Notifies this object that playback has been stopped.
    *
    * @param sourceID the ID of the last source that has been played
    */
  def playbackStopped(sourceID: String): Unit =
    setPlayedSource(sourceID)

  /**
    * Notifies this object about a playback error. This causes the error
    * indicator to be displayed.
    */
  def playbackError(): Unit =
    errorState = true
    updateErrorIndicator()

  /**
    * Notifies this object that the radio player client could not be
    * initialized. The controller then displays a corresponding message in the
    * status line.
    */
  def playerInitializationFailed(): Unit =
    statusText.setText(applicationContext.getResourceText(ResKeyStatusPlayerInitError))

  /**
    * Notifies this object that the connection to the radio player server
    * failed. The status line displays the given error code.
    *
    * @param errorCode the code describing the connection error
    */
  def connectionFailed(errorCode: String): Unit =
    errorState = true
    updateErrorIndicator()
    statusText.setText(applicationContext.getResourceText(
      new Message(null, ResKeyStatusConnectionError, errorCode)))

  /**
    * Sets the source that is currently played and updates the status line
    * accordingly.
    *
    * @param sourceID the ID of the played source
    */
  private def setPlayedSource(sourceID: String): Unit =
    playedSourceID = Some(sourceID)
    if currentSourceID.contains(sourceID) then
      errorState = false
    updateErrorIndicator()
    updateStatusText()

  /**
    * Updates the text of the status line based on the current and the played
    * source.
    */
  private def updateStatusText(): Unit =
    if playedSourceID == currentSourceID then
      statusText.setText(applicationContext.getResourceText(ResKeyStatusPlaybackNormal))
    else
      playedSourceID match
        case Some(id) =>
          val name = sourceNames.getOrElse(id, id)
          statusText.setText(applicationContext.getResourceText(
            new Message(null, ResKeyStatusPlaybackReplace, name))
          )
        case None =>
          statusText.setText(applicationContext.getResourceText(ResKeyStatusPlaybackNormal))

  /**
    * Changes the visibility of the error indicator to match the current error
    * state. If the visibility already corresponds to the error state, no
    * action is taken.
    */
  private def updateErrorIndicator(): Unit =
    if errorIndicator.isVisible != errorState then
      errorIndicator.setVisible(errorState)
