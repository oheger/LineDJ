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

object RotatingTextController:
  /** The default separator to use for rotating text. */
  private val DefaultRotationSeparator = " * "
end RotatingTextController

/**
  * A class that supports rotating a text in a static text control.
  *
  * This class can be used to display a long text in a text control with a
  * restricted width. If the text to display is shorter than a given threshold,
  * it is directly passed to the control. Otherwise, the controller registers
  * itself at a timer and performs a text rotation by one letter for each timer
  * tick. (So, the delay configured for the timer determines the speed in which
  * letters scroll through the text control.)
  *
  * Clients that want to use this functionality just set the text at the
  * controller and not at the associated text control.
  *
  * @param timer     the timer to control the rotation speed
  * @param handler   the handler to the text control
  * @param threshold the threshold (in characters) when to start rotation
  * @param separator the separator when wrapping the text
  */
class RotatingTextController(timer: UITimer,
                             handler: StaticTextHandler,
                             threshold: Int,
                             separator: String = RotatingTextController.DefaultRotationSeparator):
  /** The number of timer ticks since the current text was set. */
  private var tickCount = 0

  /** The text currently managed by this controller. */
  private var currentText = ""

  /**
    * Flag whether text rotation is currently active. This also reflects the
    * registration state of this controller at the timer.
    */
  private var rotationActive = false

  /** The consumer registered at the timer while rotation is active. */
  private val timerConsumer = new Consumer:
    override def tick(): Unit =
      if rotationActive then
        tickCount += 1
        handler.setText(rotatedText())

  /**
    * Sets the text to be displayed by the associated text control. If the
    * text is too long to be displayed completely, it is rotated by one
    * character on every tick of the timer. This method must be called on the
    * event dispatch thread.
    *
    * @param text the new text
    */
  def setText(text: String): Unit =
    tickCount = 0
    currentText = text
    val rotate = text.length >= threshold
    if rotate != rotationActive then
      if rotate then timer.addConsumer(timerConsumer)
      else timer.removeConsumer(timerConsumer)
      rotationActive = rotate
    handler.setText(if rotate then rotatedText() else text)

  /**
    * Returns the rotated text to be displayed. A window of _threshold_
    * characters is selected from the text doubled with the separator; the
    * window starts at the offset determined by the tick count.
    *
    * @return the rotated text
    */
  private def rotatedText(): String =
    val rotationLength = currentText.length + separator.length
    val offset = tickCount % rotationLength
    (currentText + separator + currentText).substring(offset, offset + threshold)
