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

import de.oliver_heger.linedj.platform.radio.{RadioPlayerCommands, RadioPlayerState}
import de.oliver_heger.linedj.platform.ui.RotatingTextController
import de.oliver_heger.linedj.platform.{ActionTestHelper, MessageBusTestImpl}
import de.oliver_heger.linedj.player.server.model.RadioModel
import net.sf.jguiraffe.gui.builder.action.ActionStore
import net.sf.jguiraffe.gui.builder.components.model.{ListComponentHandler, ListModel}
import net.sf.jguiraffe.gui.builder.event.FormChangeEvent
import net.sf.jguiraffe.gui.builder.window.WindowEvent
import org.mockito.Mockito.*
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatestplus.mockito.MockitoSugar

import scala.concurrent.duration.DurationInt

object RadioControllerSpec:
  /** The name of the start playback action. */
  private val ActionStartPlayback = "startPlaybackAction"

  /** The name of the stop playback action. */
  private val ActionStopPlayback = "stopPlaybackAction"

  /**
    * Creates a radio player state.
    *
    * @param srcs               the available radio sources
    * @param optCurrentSourceID the ID of the current source
    * @param optReplacementID   the ID of a replacement source
    * @param playbackEnabled    the playback state
    * @param optTitle           the current title
    * @param optError           the connection error code
    * @return the radio player state
    */
  private def state(srcs: List[RadioModel.RadioSource],
                    optCurrentSourceID: Option[String] = None,
                    optReplacementID: Option[String] = None,
                    playbackEnabled: Boolean = false,
                    optTitle: Option[String] = None,
                    optError: Option[String] = None): RadioPlayerState =
    RadioPlayerState(srcs, optCurrentSourceID, optReplacementID, playbackEnabled, optTitle, optError)

  /**
    * Creates a radio source with the given index.
    *
    * @param idx the index
    * @return the radio source
    */
  private def source(idx: Int): RadioModel.RadioSource =
    RadioModel.RadioSource(s"source-$idx", s"Source $idx", idx)
end RadioControllerSpec

/**
  * Test class for [[RadioController]].
  */
class RadioControllerSpec extends AnyFlatSpec, Matchers, MockitoSugar:

  import RadioControllerSpec.*

  "A RadioController" should "add the available sources to the combo box" in :
    val srcs = List(source(1), source(2))
    val helper = new ControllerTestHelper

    helper.publishState(state(srcs))

    verify(helper.comboSources).addItem(0, srcs.head.name, srcs.head)
    verify(helper.comboSources).addItem(1, srcs(1).name, srcs(1))
    verify(helper.statusLineController).updateState(state(srcs))

  it should "not select a source if the state has no current source" in :
    val srcs = List(source(1), source(2))
    val helper = new ControllerTestHelper

    helper.publishState(state(srcs))

    srcs.foreach: source =>
      verify(helper.comboSources, never()).setData(source)
    verify(helper.statusLineController).updateState(state(srcs))
    helper.messageBus.expectNoMessage()

  it should "select the current source reported by the platform" in :
    val srcs = List(source(1), source(2))
    val helper = new ControllerTestHelper

    helper.publishState(state(srcs, optCurrentSourceID = Some(srcs(1).id)))

    verify(helper.comboSources).setData(srcs(1))
    verify(helper.statusLineController).updateState(state(srcs, optCurrentSourceID = Some(srcs(1).id)))
    helper.messageBus.expectNoMessage()

  it should "enable the start action and disable the stop action if there are sources" in :
    val helper = new ControllerTestHelper

    helper.publishState(state(List(source(1))))

    helper.verifyActionsEnabled(ActionStartPlayback)

  it should "enable the stop action if playback is active" in :
    val helper = new ControllerTestHelper

    helper.publishState(state(List(source(1)), playbackEnabled = true))

    helper.verifyActionsEnabled(ActionStopPlayback)

  it should "disable both actions if there are no sources" in :
    val helper = new ControllerTestHelper

    helper.publishState(state(Nil))

    helper.verifyActionsEnabled()

  it should "publish a command on a selection change in the combo box" in :
    val srcs = List(source(1), source(2))
    val helper = new ControllerTestHelper
    helper.publishState(state(srcs, optCurrentSourceID = Some(srcs.head.id)))
    helper.messageBus.clearMessages()
    clearInvocations(helper.metadataText)
    clearInvocations(helper.statusLineController)
    when(helper.comboSources.getData).thenReturn(srcs(1))

    helper.controller.elementChanged(mock[FormChangeEvent])

    helper.expectCommand(RadioPlayerCommands.SelectRadioSource(srcs(1).id))
    verifyNoInteractions(helper.statusLineController)
    verify(helper.metadataText).setText("")

  it should "ignore a selection change if there is no selected source" in :
    val srcs = List(source(1))
    val helper = new ControllerTestHelper
    helper.publishState(state(srcs, optCurrentSourceID = Some(srcs.head.id)))
    helper.messageBus.clearMessages()
    when(helper.comboSources.getData).thenReturn(null)

    helper.controller.elementChanged(mock[FormChangeEvent])

    helper.messageBus.expectNoMessage()

  it should "disable both actions when a playback action was triggered" in :
    val helper = new ControllerTestHelper

    helper.controller.playerActionTriggered()

    helper.verifyActionsEnabled()

  it should "apply replacement and title information from a state" in :
    val srcs = List(source(1), source(2))
    val helper = new ControllerTestHelper
    val updatedState = state(srcs,
      optCurrentSourceID = Some(srcs.head.id),
      optReplacementID = Some(srcs(1).id),
      playbackEnabled = true,
      optTitle = Some("Some title"))

    helper.publishState(updatedState)

    verify(helper.statusLineController).updateState(updatedState)
    verify(helper.metadataText).setText("Some title")
    helper.verifyActionsEnabled(ActionStopPlayback)

  it should "clear the metadata text if the state has no title" in :
    val srcs = List(source(1))
    val helper = new ControllerTestHelper
    helper.publishState(state(srcs,
      optCurrentSourceID = Some(srcs.head.id),
      optTitle = Some("Old title")))
    clearInvocations(helper.metadataText)

    helper.publishState(state(srcs,
      optCurrentSourceID = Some(srcs.head.id),
      optTitle = None))

    verify(helper.metadataText).setText("")

  it should "display a connection error reported by the platform" in :
    val helper = new ControllerTestHelper
    val errorState = state(Nil, optError = Some("404"))

    helper.publishState(errorState)

    verify(helper.statusLineController).updateState(errorState)

  it should "provide empty implementations of window listener methods" in :
    val event = mock[WindowEvent]
    val helper = new ControllerTestHelper

    helper.controller.windowActivated(event)
    helper.controller.windowClosed(event)
    helper.controller.windowClosing(event)
    helper.controller.windowDeactivated(event)
    helper.controller.windowDeiconified(event)
    helper.controller.windowIconified(event)
    helper.controller.windowOpened(event)

    verifyNoInteractions(event)
    helper.messageBus.expectNoMessage(100.millis)

  it should "send a shutdown command when the window is closed if configured" in :
    val helper = new ControllerTestHelper(shutdownServer = true)

    helper.controller.windowClosed(mock)

    helper.messageBus.expectMessageType[RadioPlayerCommands] should be(RadioPlayerCommands.Shutdown)

  /**
    * A test helper class managing a test instance and its dependencies.
    *
    * @param shutdownServer the shutdown flag to pass to the controller
    */
  private class ControllerTestHelper(shutdownServer: Boolean = false) extends ActionTestHelper, MockitoSugar:
    /** Mock for the action store. */
    private val actionStore = createActionsAndActionStore()

    /** Mock for the combo box with radio sources. */
    val comboSources: ListComponentHandler = createComboHandlerMock()

    /** Mock for the metadata text field controller. */
    val metadataText: RotatingTextController = mock

    /** Mock for the status line controller. */
    val statusLineController: RadioStatusLineController = mock

    /** The test message bus. */
    val messageBus = new MessageBusTestImpl

    /** The controller to be tested. */
    val controller = new RadioController(
      actionStore,
      comboSources,
      metadataText,
      statusLineController,
      messageBus,
      shutdownServer
    )

    messageBus.registerListener(controller.receive)

    /**
      * Delivers a radio player state directly to the controller.
      *
      * @param state the state to deliver
      */
    def publishState(state: RadioPlayerState): Unit =
      messageBus.publishDirectly(state)

    /**
      * Expects the given command on the message bus.
      *
      * @param command the expected command
      */
    def expectCommand(command: RadioPlayerCommands): Unit =
      messageBus.findMessageType[RadioPlayerCommands] should be(command)

    /**
      * Verifies that exactly the specified actions are enabled.
      *
      * @param enabledActions the names of the actions that should be enabled
      */
    def verifyActionsEnabled(enabledActions: String*): Unit =
      val enabled = enabledActions.toSet
      isActionEnabled(ActionStartPlayback) shouldBe enabled.contains(ActionStartPlayback)
      isActionEnabled(ActionStopPlayback) shouldBe enabled.contains(ActionStopPlayback)

    /**
      * Creates a mock for the combo box handler.
      *
      * @return the mock combo box handler
      */
    private def createComboHandlerMock(): ListComponentHandler =
      val handler = mock[ListComponentHandler]
      val model = mock[ListModel]
      when(handler.getListModel).thenReturn(model)
      when(model.size()).thenReturn(0)
      handler

    /**
      * Creates the mock actions for this controller and the action store.
      *
      * @return the test action store
      */
    private def createActionsAndActionStore(): ActionStore =
      createActions(ActionStartPlayback, ActionStopPlayback)
      createActionStore()