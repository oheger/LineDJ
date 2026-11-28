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

package de.oliver_heger.linedj.platform.ui

import de.oliver_heger.linedj.platform.ui.UITimer.Consumer
import net.sf.jguiraffe.gui.builder.components.model.StaticTextHandler
import org.mockito.ArgumentMatchers.{any, anyString}
import org.mockito.Mockito.*
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatestplus.mockito.MockitoSugar

object RotatingTextControllerSpec:
  /** The threshold used by most tests. */
  val Threshold = 5

  /** The separator used by most tests. */
  val Separator = " * "

  /** A text longer than the threshold. */
  val Text = "0123456789"
end RotatingTextControllerSpec

/**
  * Test class for [[RotatingTextController]].
  */
class RotatingTextControllerSpec extends AnyFlatSpec, Matchers, MockitoSugar:

  import RotatingTextControllerSpec.*

  "A RotatingTextController" should "pass a short text directly to the handler" in :
    val helper = new ControllerTestHelper

    helper.controller.setText("abc")

    helper.verifyText("abc").verifyNoTimerActivity()

  it should "activate the timer and display the start of a long text" in :
    val helper = new ControllerTestHelper

    helper.controller.setText(Text)

    helper.verifyText("01234").verifyConsumerAdded()

  it should "activate the timer if the text length equals the threshold" in :
    val helper = new ControllerTestHelper

    helper.controller.setText("01234")

    helper.verifyText("01234").verifyConsumerAdded()
    helper.tick().verifyText("1234 ")

  it should "rotate the text by one character per timer tick" in :
    val helper = new ControllerTestHelper
    helper.controller.setText(Text)

    helper.tick().verifyText("12345")
    helper.tick(2).verifyText("34567")

  it should "wrap around at the end of the rotated text" in :
    val helper = new ControllerTestHelper
    helper.controller.setText(Text)

    helper.tick(Text.length + Separator.length).verifyText("01234")

  it should "support a custom separator" in :
    val helper = new ControllerTestHelper(separator = "-")
    helper.controller.setText(Text)

    helper.verifyText("01234")
    helper.tick(6).verifyText("6789-")

  it should "reset the tick counter when new text is set" in :
    val helper = new ControllerTestHelper
    helper.controller.setText(Text)
    helper.tick(3)

    helper.controller.setText(Text)

    helper.verifyText("01234")
    helper.tick().verifyText("12345")

  it should "not register at the timer twice for another long text" in :
    val helper = new ControllerTestHelper
    helper.controller.setText(Text)
    helper.tick(2)

    helper.controller.setText("abcde12345")

    helper.verifyText("abcde").verifyConsumerAdded()
    helper.tick().verifyText("bcde1")

  it should "deactivate the timer when a short text is set" in :
    val helper = new ControllerTestHelper
    helper.controller.setText(Text)

    helper.controller.setText("abc")

    helper.verifyText("abc").verifyConsumerRemoved()
    helper.tick().verifyText("abc")

  it should "reactivate the timer when a long text is set again" in :
    val helper = new ControllerTestHelper
    helper.controller.setText(Text)
    helper.controller.setText("abc")

    helper.controller.setText(Text)

    helper.verifyText("01234")
      .verifyConsumerAdded(expectedCount = 2)
      .verifyConsumerRemoved()
    helper.tick().verifyText("12345")

  /**
    * A test helper class managing a test instance and its dependencies.
    *
    * @param threshold the threshold for starting text rotation
    * @param separator the separator used when wrapping the text
    */
  private class ControllerTestHelper(threshold: Int = Threshold, separator: String = Separator):
    /** Mock for the timer. */
    private val timer = createTimer()

    /** Mock for the text handler. */
    private val handler = createTextHandler()

    /** The controller under test. */
    val controller = new RotatingTextController(timer, handler, threshold, separator)

    /** The consumer currently registered at the timer. */
    private var registeredConsumer: Option[Consumer] = None

    /** The text currently stored in the text handler. */
    private var currentText = ""

    /**
      * Triggers the given number of timer ticks.
      *
      * @param count the number of ticks to trigger
      * @return this helper
      */
    def tick(count: Int = 1): ControllerTestHelper =
      val consumer = registeredConsumer.getOrElse:
        throw new IllegalStateException("No consumer registered at the timer")
      (1 to count).foreach: _ =>
        consumer.tick()
      this

    /**
      * Verifies the text in the handler.
      *
      * @param expected the expected text
      * @return this helper
      */
    def verifyText(expected: String): ControllerTestHelper =
      currentText should be(expected)
      this

    /**
      * Verifies that a consumer was registered at the timer.
      *
      * @param expectedCount the expected number of registrations
      * @return this helper
      */
    def verifyConsumerAdded(expectedCount: Int = 1): ControllerTestHelper =
      verify(timer, times(expectedCount)).addConsumer(any[Consumer]())
      this

    /**
      * Verifies that the registered consumer was removed from the timer.
      *
      * @return this helper
      */
    def verifyConsumerRemoved(): ControllerTestHelper =
      verify(timer).removeConsumer(registeredConsumer.get)
      this

    /**
      * Verifies that there was no interaction with the timer.
      *
      * @return this helper
      */
    def verifyNoTimerActivity(): ControllerTestHelper =
      verify(timer, never()).addConsumer(any[Consumer]())
      verify(timer, never()).removeConsumer(any[Consumer]())
      this

    /**
      * Creates a mock for the timer and prepares it to expect consumer
      * registrations. The consumer passed to the timer is recorded, so that it
      * can be invoked later.
      *
      * @return the mock for the timer
      */
    private def createTimer(): UITimer =
      val timerMock = mock[UITimer]
      doAnswer: invocation =>
        registeredConsumer = Some(invocation.getArgument(0))
        null
      .when(timerMock).addConsumer(any[Consumer]())
      timerMock

    /**
      * Creates a mock for the static text handler and prepares it to expect
      * text changes. The current text is recorded, so that it can be tested.
      *
      * @return the mock text handler
      */
    private def createTextHandler(): StaticTextHandler =
      val handlerMock = mock[StaticTextHandler]
      doAnswer: invocation =>
        currentText = invocation.getArgument(0)
        null
      .when(handlerMock).setText(anyString())
      handlerMock
