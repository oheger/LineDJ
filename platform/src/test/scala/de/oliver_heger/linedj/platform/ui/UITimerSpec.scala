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
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.{any, anyLong, eq as eqArg}
import org.mockito.Mockito.*
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatestplus.mockito.MockitoSugar

import java.util.concurrent.{ScheduledExecutorService, ScheduledFuture, TimeUnit}
import scala.concurrent.duration.*

/**
  * Test class for [[UITimer]].
  */
class UITimerSpec extends AnyFlatSpec, Matchers, MockitoSugar:
  "UITimer" should "schedule a task when the first consumer is added" in :
    val helper = new TimerTestHelper

    helper.addConsumer()

    helper.verifyTaskScheduled()

  it should "not schedule another task when a second consumer is added" in :
    val helper = new TimerTestHelper

    helper.addConsumer()
    helper.addConsumer()

    verify(helper.executor, times(1)).scheduleAtFixedRate(any[Runnable](), anyLong(), anyLong(),
      any[TimeUnit]())

  it should "dispatch timer ticks to all registered consumers on the UI thread" in :
    val helper = new TimerTestHelper
    val consumer1 = helper.addConsumer()
    val consumer2 = helper.addConsumer()

    helper.triggerTimerTask()

    verify(helper.sync).asyncInvoke(any[Runnable]())
    verify(consumer1).tick()
    verify(consumer2).tick()

  it should "cancel the scheduled task when the last consumer is removed" in :
    val helper = new TimerTestHelper
    val consumer = helper.addConsumer()

    helper.timer.removeConsumer(consumer)

    verify(helper.scheduledFuture).cancel(false)

  it should "not cancel the task when other consumers remain" in :
    val helper = new TimerTestHelper
    val consumer1 = helper.addConsumer()
    helper.addConsumer()

    helper.timer.removeConsumer(consumer1)

    verify(helper.scheduledFuture, never()).cancel(false)

  it should "schedule a new task when a consumer is added again after all were removed" in :
    val helper = new TimerTestHelper
    val consumer = helper.addConsumer()
    helper.timer.removeConsumer(consumer)

    helper.addConsumer()

    helper.verifyTaskScheduled(expectedCount = 2)

  it should "cancel the task and shutdown the executor on close()" in :
    val helper = new TimerTestHelper
    helper.addConsumer()

    helper.timer.close()

    verify(helper.scheduledFuture).cancel(false)
    verify(helper.executor).shutdown()

  it should "shutdown the executor on close() even if no task is running" in :
    val helper = new TimerTestHelper

    helper.timer.close()

    verify(helper.executor).shutdown()
    verify(helper.scheduledFuture, never()).cancel(false)

  it should "handle removal of an unknown consumer gracefully" in :
    val helper = new TimerTestHelper
    helper.addConsumer()

    helper.timer.removeConsumer(mock[Consumer])

    verify(helper.scheduledFuture, never()).cancel(false)

  /**
    * A test helper class managing a test instance and its dependencies.
    */
  private class TimerTestHelper:
    /** The delay used for the timer. */
    private val Delay = 500.millis

    /** Mock for the scheduled future returned by the executor. */
    val scheduledFuture: ScheduledFuture[AnyRef] = mock

    /** Mock for the executor service. */
    val executor: ScheduledExecutorService = createExecutor()

    /** Mock for the GUI synchronizer. */
    val sync: GUISynchronizer = createSynchronizer()

    /** The timer under test. */
    val timer = new UITimer(Delay, sync, executor)

    /**
      * Creates the mock for the [[ScheduledExecutorService]].
      *
      * @return the mock for the executor service
      */
    private def createExecutor(): ScheduledExecutorService =
      val executorService = mock[ScheduledExecutorService]
      when(executorService.scheduleAtFixedRate(any[Runnable](), anyLong(), anyLong(), any[TimeUnit]()))
        .thenReturn(scheduledFuture.asInstanceOf[ScheduledFuture[Nothing]])
      executorService

    /**
      * Creates a mock for the [[GUISynchronizer]] used by the tests. It is
      * prepared to just run any passed in [[java.lang.Runnable]].
      *
      * @return the mock synchronizer
      */
    private def createSynchronizer(): GUISynchronizer =
      val syncMock = mock[GUISynchronizer]
      when(syncMock.asyncInvoke(any[Runnable]())).thenAnswer: invocation =>
        invocation.getArgument[Runnable](0).run()
        null
      syncMock

    /**
      * Adds a mock consumer to the timer and returns it.
      *
      * @return the newly added consumer mock
      */
    def addConsumer(): Consumer =
      val consumer = mock[Consumer]
      timer.addConsumer(consumer)
      consumer

    /**
      * Verifies that a periodic task was scheduled with the correct parameters.
      */
    def verifyTaskScheduled(expectedCount: Int = 1): Unit =
      verify(executor, times(expectedCount))
        .scheduleAtFixedRate(
          any[Runnable](),
          eqArg(Delay.toMillis),
          eqArg(Delay.toMillis),
          eqArg(TimeUnit.MILLISECONDS)
        )

    /**
      * Triggers the task that was scheduled at the executor.
      */
    def triggerTimerTask(): Unit =
      val captor = ArgumentCaptor.forClass(classOf[Runnable])
      verify(executor).scheduleAtFixedRate(captor.capture(), anyLong(), anyLong(), any[TimeUnit]())
      captor.getValue.run()
