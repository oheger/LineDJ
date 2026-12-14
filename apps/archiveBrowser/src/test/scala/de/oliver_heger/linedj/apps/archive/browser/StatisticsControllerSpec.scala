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

package de.oliver_heger.linedj.apps.archive.browser

import de.oliver_heger.linedj.archive.server.model.ArchiveModel
import de.oliver_heger.linedj.platform.archiveclient.ArchiveService
import net.sf.jguiraffe.gui.app.ApplicationContext
import net.sf.jguiraffe.gui.builder.components.model.{StaticTextHandler, TableHandler}
import net.sf.jguiraffe.gui.builder.event.FormActionEvent
import net.sf.jguiraffe.gui.builder.utils.GUISynchronizer
import net.sf.jguiraffe.gui.builder.window.{Window, WindowEvent}
import net.sf.jguiraffe.gui.forms.ComponentHandler
import org.mockito.ArgumentMatchers.{any, eq as argEq}
import org.mockito.Mockito.*
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatestplus.mockito.MockitoSugar

import java.util
import scala.concurrent.duration.*
import scala.concurrent.{ExecutionContext, Future, Promise}

object StatisticsControllerSpec:
  /** The label for the days unit. */
  private val UnitDays = "d"

  /** The label for the hours unit. */
  private val UnitHours = "h"

  /** The label for the minutes unit. */
  private val UnitMinutes = "m"

  /** The label for the seconds unit. */
  private val UnitSeconds = "s"

  /** The text marking an incomplete duration. */
  private val DurationIncomplete = "(incomplete)"

  /** The status text displayed while statistics are loaded. */
  private val LoadingStatus = "Loading statistics..."

  /** The status text displayed if loading statistics failed. */
  private val ErrorStatus = "Failed to load statistics."

  /** A test playback duration of one day, two hours, three minutes, four seconds. */
  private val TestDuration = ((24 + 2) * 60 * 60 + 3 * 60 + 4).seconds

  /** Statistics for the first test archive. */
  private val Archive1Statistics = ArchiveModel.ArchiveStatistics(
    numberOfFiles = 100,
    size = 3 * 1024 * 1024 / 2,
    playbackDuration = TestDuration,
    unknownDuration = false
  )

  /** Statistics for the second test archive. */
  private val Archive2Statistics = ArchiveModel.ArchiveStatistics(
    numberOfFiles = 50,
    size = 1024 * 1024 / 2,
    playbackDuration = 0.seconds,
    unknownDuration = true
  )

  /** The aggregated statistics of the test server. */
  private val AggregatedStatistics = ArchiveModel.ArchiveStatistics(
    numberOfFiles = 150,
    size = 2 * 1024 * 1024,
    playbackDuration = TestDuration,
    unknownDuration = true
  )

  /** Statistics returned by the test archive server. */
  private val TestStatistics = ArchiveModel.ServerStatistics(
    aggregatedStatistics = AggregatedStatistics,
    archiveStatistics = Map(
      "archive2" -> Archive2Statistics,
      "archive1" -> Archive1Statistics
    )
  )
end StatisticsControllerSpec

/**
  * Test class for [[StatisticsController]].
  */
class StatisticsControllerSpec extends AnyFlatSpec with Matchers with MockitoSugar:

  import StatisticsControllerSpec.*

  "A StatisticsController" should "query statistics and show a loading status when opened" in :
    val helper = new StatisticsControllerTestHelper
    helper.expectStatistics(Promise[ArchiveModel.ServerStatistics]().future)

    helper.openWindow()

    verify(helper.archiveService).queryData(argEq(StatisticsController.StatisticsUrl))(using any())
    helper.verifyStatus(LoadingStatus)
    helper.statisticsModel.isEmpty shouldBe true

  it should "display the aggregated statistics and the data of the archives" in :
    val helper = new StatisticsControllerTestHelper
    helper.expectStatistics(Future.successful(TestStatistics))

    helper.openWindow()

    helper.verifySummary(AggregatedStatistics)
      .verifyTableRows()
      .verifyStatus("")

  it should "mark an incomplete playback duration" in :
    val helper = new StatisticsControllerTestHelper
    helper.expectStatistics(Future.successful(TestStatistics))

    helper.openWindow()

    verify(helper.txtPlaybackDuration).setText(s"1d 2h 3m 4s $DurationIncomplete")

  it should "show an error status if statistics cannot be loaded" in :
    val helper = new StatisticsControllerTestHelper
    helper.expectStatistics(Future.failed(new RuntimeException("test exception")))

    helper.openWindow()

    helper.verifyStatus(ErrorStatus)
    helper.statisticsModel.isEmpty shouldBe true

  it should "close the dialog when the close button is clicked" in :
    val helper = new StatisticsControllerTestHelper
    helper.expectStatistics(Future.successful(TestStatistics))

    helper.openWindow()
      .clickClose()

    verify(helper.window).close(false)

  it should "ignore a response that arrives after the dialog was closed" in :
    val statisticsPromise = Promise[ArchiveModel.ServerStatistics]()
    val helper = new StatisticsControllerTestHelper
    helper.expectStatistics(statisticsPromise.future)

    helper.openWindow()
      .notifyWindowClosed()
    statisticsPromise.success(TestStatistics)

    helper.statisticsModel.isEmpty shouldBe true
    verify(helper.txtNumberOfFiles, never()).setText(AggregatedStatistics.numberOfFiles.toString)

  /**
    * A test helper class managing a controller to be tested and its
    * dependencies.
    */
  private class StatisticsControllerTestHelper:
    /** The application context. */
    private val applicationContext = createApplicationContext()

    /** A mock for the archive service. */
    val archiveService: ArchiveService = mock[ArchiveService]

    /** The text field for the number of files. */
    val txtNumberOfFiles: StaticTextHandler = mock[StaticTextHandler]

    /** The text field for the file size. */
    private val txtFileSize: StaticTextHandler = mock[StaticTextHandler]

    /** The text field for the playback duration. */
    val txtPlaybackDuration: StaticTextHandler = mock[StaticTextHandler]

    /** The model of the statistics table. */
    val statisticsModel: util.ArrayList[AnyRef] = new util.ArrayList[AnyRef]

    /** The handler of the statistics table. */
    private val tableStatistics = createTableHandler()

    /** The text field for status messages. */
    private val txtStatus: StaticTextHandler = mock[StaticTextHandler]

    /** The close button. */
    private val btnClose: ComponentHandler[Boolean] = mock[ComponentHandler[Boolean]]

    /** The dialog window. */
    val window: Window = mock[Window]

    /** The controller to be tested. */
    private lazy val controller = new StatisticsController(
      applicationContext,
      archiveService,
      ExecutionContext.parasitic,
      new TestGuiSynchronizer,
      txtNumberOfFiles,
      txtFileSize,
      txtPlaybackDuration,
      tableStatistics,
      txtStatus,
      btnClose
    )

    /**
      * Prepares the mock archive service to answer the statistics request with
      * the given result.
      *
      * @param result the result of the request
      * @return this test helper
      */
    def expectStatistics(result: Future[ArchiveModel.ServerStatistics]): StatisticsControllerTestHelper =
      doReturn(result).when(archiveService).queryData(argEq(StatisticsController.StatisticsUrl))(using any())
      this

    /**
      * Simulates opening the dialog.
      *
      * @return this test helper
      */
    def openWindow(): StatisticsControllerTestHelper =
      controller.windowOpened(windowEvent())
      this

    /**
      * Simulates closing the dialog window.
      *
      * @return this test helper
      */
    def notifyWindowClosed(): StatisticsControllerTestHelper =
      controller.windowClosed(windowEvent())
      this

    /**
      * Simulates a click on the close button.
      *
      * @return this test helper
      */
    def clickClose(): StatisticsControllerTestHelper =
      simulateButtonClick(btnClose)

    /**
      * Checks whether the status field displays the given text.
      *
      * @param text the expected status text
      * @return this test helper
      */
    def verifyStatus(text: String): StatisticsControllerTestHelper =
      verify(txtStatus).setText(text)
      this

    /**
      * Checks whether the summary text fields display the given statistics.
      *
      * @param statistics the expected statistics
      * @return this test helper
      */
    def verifySummary(statistics: ArchiveModel.ArchiveStatistics): StatisticsControllerTestHelper =
      verify(txtNumberOfFiles).setText(statistics.numberOfFiles.toString)
      verify(txtFileSize).setText(StatisticsController.formatSize(statistics.size))
      verify(txtPlaybackDuration).setText("1d 2h 3m 4s (incomplete)")
      this

    /**
      * Checks whether the table contains the expected statistics for the test
      * archives.
      *
      * @return this test helper
      */
    def verifyTableRows(): StatisticsControllerTestHelper =
      statisticsModel.size() should be(2)
      val row1 = statisticsModel.get(0).asInstanceOf[ArchiveStatisticsData]
      row1.getName should be("archive1")
      row1.getNumberOfFiles should be(Archive1Statistics.numberOfFiles)
      row1.getSize should be("1.50")
      row1.getPlaybackDuration should be("1d 2h 3m 4s")
      val row2 = statisticsModel.get(1).asInstanceOf[ArchiveStatisticsData]
      row2.getName should be("archive2")
      row2.getNumberOfFiles should be(Archive2Statistics.numberOfFiles)
      row2.getSize should be("0.50")
      row2.getPlaybackDuration should be(DurationIncomplete)
      this

    /**
      * Creates a mock for the application context and prepares the resource
      * lookups needed to format durations.
      *
      * @return the mock application context
      */
    private def createApplicationContext(): ApplicationContext =
      val context = mock[ApplicationContext]
      when(context.getResourceText(StatisticsController.ResUnitDays)).thenReturn(UnitDays)
      when(context.getResourceText(StatisticsController.ResUnitHours)).thenReturn(UnitHours)
      when(context.getResourceText(StatisticsController.ResUnitMinutes)).thenReturn(UnitMinutes)
      when(context.getResourceText(StatisticsController.ResUnitSeconds)).thenReturn(UnitSeconds)
      when(context.getResourceText(StatisticsController.ResDurationIncomplete)).thenReturn(DurationIncomplete)
      when(context.getResourceText(StatisticsController.ResLoading)).thenReturn(LoadingStatus)
      when(context.getResourceText(StatisticsController.ResError)).thenReturn(ErrorStatus)
      context

    /**
      * Creates a mock for the handler of the statistics table.
      *
      * @return the table handler
      */
    private def createTableHandler(): TableHandler =
      val handler = mock[TableHandler]
      doReturn(statisticsModel).when(handler).getModel
      handler

    /**
      * Creates a mock event for the dialog window.
      *
      * @return the window event
      */
    private def windowEvent(): WindowEvent =
      val event = mock[WindowEvent]
      doReturn(window).when(event).getSourceWindow
      event

    /**
      * Simulates a click on the given button.
      *
      * @param button the button to be clicked
      * @return this test helper
      */
    private def simulateButtonClick(button: ComponentHandler[Boolean]): StatisticsControllerTestHelper =
      val event = new FormActionEvent(this, button, "testButton", "testCommand")
      controller.actionPerformed(event)
      this

  /**
    * A simple [[GUISynchronizer]] implementation that executes the passed in
    * [[Runnable]] objects directly.
    */
  private class TestGuiSynchronizer extends GUISynchronizer:
    override def asyncInvoke(runnable: Runnable): Unit = runnable.run()

    override def syncInvoke(runnable: Runnable): Unit = runnable.run()

    override def isEventDispatchThread: Boolean = true
