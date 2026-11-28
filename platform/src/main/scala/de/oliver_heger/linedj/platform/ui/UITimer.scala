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
import net.sf.jguiraffe.gui.builder.utils.GUISynchronizer

import java.util.concurrent.{Executors, ScheduledExecutorService, ScheduledFuture, TimeUnit}
import scala.concurrent.duration.FiniteDuration

object UITimer:
  /**
    * A trait defining the consumers of the timer. A consumer has to provide a
    * single function that is called when the timer ticks.
    */
  trait Consumer:
    /**
      * Notifies this consumer about a timer tick. This function is called in
      * the event dispatch thread. So, access to UI elements is possible.
      */
    def tick(): Unit
end UITimer

/**
  * A class providing basic timer functionality for UI-related functionality.
  *
  * An instance invokes registered consumers periodically with a given delay in
  * the event dispatch thread. Consumers can be added and removed dynamically,
  * but this has to be done in the event dispatch thread as well. The
  * underlying timer is active only if there are currently consumers registered
  * at the timer.
  *
  * @param delay    the delay for triggering consumers
  * @param sync     the object to access the event dispatch thread
  * @param executor the executor service
  */
class UITimer(delay: FiniteDuration,
              sync: GUISynchronizer,
              executor: ScheduledExecutorService) extends AutoCloseable:
  def this(delay: FiniteDuration, sync: GUISynchronizer) =
    this(delay, sync, Executors.newSingleThreadScheduledExecutor())

  /** The currently registered consumers. */
  private var consumers = List.empty[Consumer]

  /** The handle to the currently scheduled periodic task. */
  private var scheduledTask: Option[ScheduledFuture[?]] = None

  /**
    * Adds the given [[Consumer]] to this timer. The consumer will be triggered
    * periodically when the timer ticks. This method has to be called in the
    * event dispatch thread.
    *
    * @param c the [[Consumer]] to be added
    */
  def addConsumer(c: Consumer): Unit =
    consumers = c :: consumers
    if consumers.size == 1 then
      startTimer()

  /**
    * Removes the given [[Consumer]] from this timer.
    *
    * @param c the [[Consumer]] to remove
    */
  def removeConsumer(c: Consumer): Unit =
    consumers = consumers filterNot (_ == c)
    if consumers.isEmpty then
      stopTimer()

  /**
    * Closes this timer and releases all resources. This method must be called
    * when the timer is no longer needed.
    */
  override def close(): Unit =
    stopTimer()
    executor.shutdown()

  /**
    * Starts the periodic timer task if it is not yet running.
    */
  private def startTimer(): Unit =
    if scheduledTask.isEmpty then
      val task = new Runnable:
        override def run(): Unit =
          sync.asyncInvoke(() => consumers foreach (_.tick()))
      scheduledTask = Some(
        executor.scheduleAtFixedRate(task, delay.toMillis, delay.toMillis, TimeUnit.MILLISECONDS)
      )

  /**
    * Stops the periodic timer task if it is currently running.
    */
  private def stopTimer(): Unit =
    scheduledTask foreach (_.cancel(false))
    scheduledTask = None
