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
import de.oliver_heger.linedj.player.server.model.RadioModel
import net.sf.jguiraffe.gui.app.ApplicationContext
import net.sf.jguiraffe.gui.builder.components.WidgetHandler
import net.sf.jguiraffe.gui.builder.components.model.StaticTextHandler
import net.sf.jguiraffe.resources.Message
import org.mockito.ArgumentMatchers.anyBoolean
import org.mockito.Mockito.*
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatestplus.mockito.MockitoSugar

object RadioStatusLineControllerSpec:
  /** A test status text. */
  private val StatusText = "Status text"

  /** The ID of the current test source. */
  private val CurrentSourceID = "current-source"

  /** The name of the current test source. */
  private val CurrentSourceName = "Current source"

  /** The ID of a replacement source. */
  private val ReplacementSourceID = "replacement-source"

  /** The name of the replacement source. */
  private val ReplacementSourceName = "Replacement source"

  /** The current test source. */
  private val CurrentSource = RadioModel.RadioSource(CurrentSourceID, CurrentSourceName, 1)

  /** The test replacement source. */
  private val ReplacementSource = RadioModel.RadioSource(ReplacementSourceID, ReplacementSourceName, 2)

  /**
    * Creates a radio player state for testing.
    *
    * @param optCurrentSourceID the ID of the current source
    * @param optReplacementID   the ID of a replacement source
    * @param playbackEnabled    the playback state
    * @param optError           the connection error code
    * @param sources            the available sources
    * @return the test state
    */
  private def state(optCurrentSourceID: Option[String] = Some(CurrentSourceID),
                    optReplacementID: Option[String] = None,
                    playbackEnabled: Boolean = true,
                    optError: Option[String] = None,
                    sources: List[RadioModel.RadioSource] = List(CurrentSource, ReplacementSource)): RadioPlayerState =
    RadioPlayerState(sources, optCurrentSourceID, optReplacementID, playbackEnabled, None, optError)
end RadioStatusLineControllerSpec

/**
  * Test class for [[RadioStatusLineController]].
  */
class RadioStatusLineControllerSpec extends AnyFlatSpec, Matchers, MockitoSugar:

  import RadioStatusLineControllerSpec.*

  "A RadioStatusLineController" should "display the normal status text for the current source" in :
    val helper = new StatusLineControllerTestHelper
    helper.expectResource("txt_status_playback")

    helper.controller.updateState(state())

    helper.verifyStatusText()

  it should "display a replacement source with its name" in :
    val msg = new Message(null, "txt_status_replacement", ReplacementSourceName)
    val helper = new StatusLineControllerTestHelper
    helper.expectMessageResource(msg)

    helper.controller.updateState(state(optReplacementID = Some(ReplacementSourceID)))

    helper.verifyStatusText()

  it should "display a replacement source with its ID if the name is unknown" in :
    val msg = new Message(null, "txt_status_replacement", ReplacementSourceID)
    val helper = new StatusLineControllerTestHelper
    helper.expectMessageResource(msg)

    helper.controller.updateState(state(
      optReplacementID = Some(ReplacementSourceID),
      sources = List(CurrentSource)))

    helper.verifyStatusText()

  it should "display the normal status text when no replacement is active" in :
    val helper = new StatusLineControllerTestHelper
    helper.expectResource("txt_status_playback")

    helper.controller.updateState(state(optReplacementID = Some(ReplacementSourceID)))
    helper.controller.updateState(state())

    helper.verifyStatusText()

  it should "display the normal status text after playback was stopped" in :
    val helper = new StatusLineControllerTestHelper
    helper.expectResource("txt_status_playback")

    helper.controller.updateState(state(playbackEnabled = false))

    helper.verifyStatusText()

  it should "display a connection error with its error code" in :
    val msg = new Message(null, "txt_status_connection_error", "404")
    val helper = new StatusLineControllerTestHelper
    helper.expectMessageResource(msg)

    helper.controller.updateState(state(optError = Some("404")))

    helper.verifyStatusText()
    verify(helper.errorIndicator).setVisible(true)

  it should "hide the error indicator when a subsequent state has no error" in :
    val helper = new StatusLineControllerTestHelper
    when(helper.errorIndicator.isVisible).thenReturn(true)

    helper.controller.updateState(state(optError = Some("404")))
    helper.controller.updateState(state())

    verify(helper.errorIndicator).setVisible(false)

  it should "not update the error indicator if the visibility is unchanged" in :
    val helper = new StatusLineControllerTestHelper
    when(helper.errorIndicator.isVisible).thenReturn(false)

    helper.controller.updateState(state())

    verify(helper.errorIndicator, never()).setVisible(anyBoolean())

  /**
    * A test helper class managing a test instance and its dependencies.
    */
  private class StatusLineControllerTestHelper:
    /** Mock for the application context. */
    private val applicationContext: ApplicationContext = mock[ApplicationContext]

    /** Mock for the status line handler. */
    private val statusHandler: StaticTextHandler = mock[StaticTextHandler]

    /** Mock for the error indicator. */
    val errorIndicator: WidgetHandler = mock[WidgetHandler]

    /** The controller to be tested. */
    val controller = new RadioStatusLineController(applicationContext, statusHandler, errorIndicator)

    /**
      * Prepares the application context mock to return a specific text for the
      * given resource key.
      *
      * @param key the resource key
      * @return this test helper
      */
    def expectResource(key: AnyRef): StatusLineControllerTestHelper =
      when(applicationContext.getResourceText(key)).thenReturn(StatusText)
      this

    /**
      * Prepares the application context mock to return a specific text for the
      * given message.
      *
      * @param msg the message
      * @return this test helper
      */
    def expectMessageResource(msg: Message): StatusLineControllerTestHelper =
      when(applicationContext.getResourceText(msg)).thenReturn(StatusText)
      this

    /**
      * Verifies that the status text has been updated.
      */
    def verifyStatusText(): Unit =
      verify(statusHandler).setText(StatusText)
