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

import de.oliver_heger.linedj.platform.comm.{MessageBus, MessageBusListener}
import de.oliver_heger.linedj.platform.radio.{RadioPlayerCommands, RadioPlayerState}
import de.oliver_heger.linedj.platform.ui.RotatingTextController
import de.oliver_heger.linedj.player.server.model.RadioModel
import net.sf.jguiraffe.gui.builder.action.ActionStore
import net.sf.jguiraffe.gui.builder.components.model.ListComponentHandler
import net.sf.jguiraffe.gui.builder.event.{FormChangeEvent, FormChangeListener}
import net.sf.jguiraffe.gui.builder.window.{WindowEvent, WindowListener}
import org.apache.pekko.actor.Actor.Receive

import scala.annotation.tailrec

object RadioController:
  /** The name of the start playback action. */
  private val ActionStartPlayback = "startPlaybackAction"

  /** The name of the stop playback action. */
  private val ActionStopPlayback = "stopPlaybackAction"
end RadioController

/**
  * A controller class responsible for the main window of the radio player
  * application.
  *
  * The controller consumes
  * [[de.oliver_heger.linedj.platform.radio.RadioPlayerState RadioPlayerState]]
  * messages published by the radio platform. It fills the source combo box and
  * updates metadata, status, and actions. User interactions are forwarded to the
  * platform by publishing
  * [[de.oliver_heger.linedj.platform.radio.RadioPlayerCommands RadioPlayerCommands]]
  * on the message bus.
  *
  * @param actionStore          the object for accessing actions
  * @param comboSources         the combo box with the radio sources
  * @param metadataText         handler for the field to display metadata
  * @param statusLineController the controller for the status line
  * @param messageBus           the message bus
  * @param shutdownServer       flag whether to shut down the server on exit
  */
class RadioController(actionStore: ActionStore,
                      comboSources: ListComponentHandler,
                      metadataText: RotatingTextController,
                      statusLineController: RadioStatusLineController,
                      messageBus: MessageBus,
                      shutdownServer: Boolean)
  extends FormChangeListener, MessageBusListener, WindowListener:

  import RadioController.*

  /** Stores the currently available radio sources. */
  private var sources: List[RadioModel.RadioSource] = Nil

  /**
    * A flag that indicates that radio sources are currently updated. In this
    * mode change events from the combo box have to be ignored.
    */
  private var sourcesUpdating = false

  override def windowActivated(event: WindowEvent): Unit = ()

  override def windowClosing(event: WindowEvent): Unit = ()

  override def windowClosed(event: WindowEvent): Unit =
    if shutdownServer then
      messageBus.publish(RadioPlayerCommands.Shutdown)

  override def windowDeactivated(event: WindowEvent): Unit = ()

  override def windowDeiconified(event: WindowEvent): Unit = ()

  override def windowIconified(event: WindowEvent): Unit = ()

  override def windowOpened(event: WindowEvent): Unit = ()

  /**
    * @inheritdoc This implementation publishes a command to switch to the
    *             currently selected radio source.
    */
  override def elementChanged(formChangeEvent: FormChangeEvent): Unit =
    if !sourcesUpdating then
      val source = comboSources.getData.asInstanceOf[RadioModel.RadioSource]
      if source != null then
        metadataText.setText("")
        messageBus.publish(RadioPlayerCommands.SelectRadioSource(source.id))

  /**
    * Notifies this controller that a playback action has been triggered. The
    * actions are disabled until the platform publishes an updated state.
    */
  def playerActionTriggered(): Unit =
    enableAction(ActionStartPlayback, false)
    enableAction(ActionStopPlayback, false)

  /**
    * @inheritdoc This implementation reacts on new radio player states from
    *             the platform.
    */
  override def receive: Receive =
    case state: RadioPlayerState =>
      applyState(state)

  /**
    * Applies a state received from the radio platform to the UI. This method
    * runs in the event thread.
    *
    * @param state the updated radio player state
    */
  private def applyState(state: RadioPlayerState): Unit =
    sources = state.radioSources
    statusLineController.updateState(state)
    sourcesUpdating = true
    try
      updateSourceCombo(sources)
      state.optCurrentSource.foreach(selectSource)

      metadataText.setText(state.optTitle.getOrElse(""))
      updatePlaybackActions(state.playbackEnabled)
    finally sourcesUpdating = false

  /**
    * Updates the combo box with the radio sources from the platform.
    *
    * @param srcs the list of currently available radio sources
    */
  private def updateSourceCombo(srcs: List[RadioModel.RadioSource]): Unit =
    clearSourceCombo()
    srcs.zipWithIndex.foreach: (source, index) =>
      comboSources.addItem(index, source.name, source)

  /**
    * Clears the combo box with radio sources.
    */
  private def clearSourceCombo(): Unit =
    @tailrec def removeComboEntry(idx: Int): Unit =
      if idx >= 0 then
        comboSources.removeItem(idx)
        removeComboEntry(idx - 1)

    removeComboEntry(comboSources.getListModel.size() - 1)

  /**
    * Selects the given source in the combo box.
    *
    * @param source the source to select
    */
  private def selectSource(source: RadioModel.RadioSource): Unit =
    comboSources.setData(source)

  /**
    * Enables the playback actions based on the current state.
    *
    * @param playbackEnabled flag whether playback is currently active
    */
  private def updatePlaybackActions(playbackEnabled: Boolean): Unit =
    enableAction(ActionStartPlayback, !playbackEnabled && sources.nonEmpty)
    enableAction(ActionStopPlayback, playbackEnabled)

  /**
    * Sets the state of an action.
    *
    * @param name    the action's name
    * @param enabled the new enabled state
    */
  private def enableAction(name: String, enabled: Boolean): Unit =
    actionStore.getAction(name).setEnabled(enabled)
