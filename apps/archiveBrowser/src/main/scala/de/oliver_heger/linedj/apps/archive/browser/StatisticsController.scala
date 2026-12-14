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
import de.oliver_heger.linedj.platform.ui.DurationTransformer
import net.sf.jguiraffe.gui.app.ApplicationContext
import net.sf.jguiraffe.gui.builder.components.model.{StaticTextHandler, TableHandler}
import net.sf.jguiraffe.gui.builder.event.{FormActionEvent, FormActionListener}
import net.sf.jguiraffe.gui.builder.utils.GUISynchronizer
import net.sf.jguiraffe.gui.builder.window.{Window, WindowEvent, WindowListener, WindowUtils}
import net.sf.jguiraffe.gui.forms.ComponentHandler
import org.apache.logging.log4j.LogManager

import java.util.Locale
import scala.compiletime.uninitialized
import scala.concurrent.ExecutionContext
import scala.util.{Failure, Success}

/**
  * A data class to be used in the table model to display statistics about a
  * single archive.
  *
  * @param archiveName      the name of the archive
  * @param numberOfFiles    the number of files in the archive
  * @param size             the formatted size of the archive
  * @param playbackDuration the formatted playback duration
  */
private[browser] case class ArchiveStatisticsData(archiveName: String,
                                                  numberOfFiles: Int,
                                                  size: String,
                                                  playbackDuration: String):
  /**
    * Returns the name of the archive.
    *
    * @return the archive name
    */
  def getName: String = archiveName

  /**
    * Returns the number of files in the archive.
    *
    * @return the number of files
    */
  def getNumberOfFiles: Int = numberOfFiles

  /**
    * Returns the formatted size of the archive.
    *
    * @return the formatted size
    */
  def getSize: String = size

  /**
    * Returns the formatted playback duration of the archive.
    *
    * @return the formatted playback duration
    */
  def getPlaybackDuration: String = playbackDuration
end ArchiveStatisticsData

object StatisticsController:
  /** The URL to query the statistics of the archive server. */
  private[browser] val StatisticsUrl = "/api/archive/statistics"

  /** Resource ID for the name of the ''days'' unit. */
  private[browser] val ResUnitDays = "unit_days"

  /** Resource ID for the name of the ''hours'' unit. */
  private[browser] val ResUnitHours = "unit_hours"

  /** Resource ID for the name of the ''minutes'' unit. */
  private[browser] val ResUnitMinutes = "unit_minutes"

  /** Resource ID for the name of the ''seconds'' unit. */
  private[browser] val ResUnitSeconds = "unit_seconds"

  /** Resource ID for the marker indicating an incomplete duration. */
  private[browser] val ResDurationIncomplete = "stats_duration_incomplete"

  /** Resource ID for the message displayed while statistics are loaded. */
  private[browser] val ResLoading = "stats_loading"

  /** Resource ID for the message displayed if loading statistics failed. */
  private[browser] val ResError = "stats_error"

  /** Factor for converting bytes to megabytes. */
  private val MegaBytes = 1024.0 * 1024

  /** The logger. */
  private val log = LogManager.getLogger(classOf[StatisticsController])

  /**
    * Formats the given file size in megabytes.
    *
    * @param size the size in bytes
    * @return the formatted size
    */
  private[browser] def formatSize(size: Long): String =
    String.format(Locale.ROOT, "%,.2f", size / MegaBytes)

  /**
    * Formats the playback duration of the given statistics object using the
    * [[DurationTransformer]] utility class. If the duration is incomplete, a
    * corresponding marker is appended.
    *
    * @param statistics         the statistics to be formatted
    * @param applicationContext the application context
    * @return the formatted playback duration
    */
  private def formatPlaybackDuration(statistics: ArchiveModel.ArchiveStatistics,
                                     applicationContext: ApplicationContext): String =
    val duration = DurationTransformer.formatLongDuration(
      statistics.playbackDuration.toMillis,
      applicationContext.getResourceText(ResUnitDays),
      applicationContext.getResourceText(ResUnitHours),
      applicationContext.getResourceText(ResUnitMinutes),
      applicationContext.getResourceText(ResUnitSeconds)
    )
    if statistics.unknownDuration then
      val incomplete = applicationContext.getResourceText(ResDurationIncomplete)
      if duration.isEmpty then incomplete else s"$duration $incomplete"
    else duration
end StatisticsController


/**
  * A controller class for the dialog that displays statistics about the
  * connected archive server.
  *
  * The controller queries the statistics when the dialog is opened and
  * populates the controls with the result. The statistics consist of an
  * aggregated part for the whole server and a table with the figures for the
  * single archives. The query is performed asynchronously; the UI is updated in
  * the UI thread.
  *
  * @param applicationContext  the application context
  * @param archiveService      the service to query the archive server
  * @param executionContext    the execution context for asynchronous requests
  * @param synchronizer        the object for synchronizing with the UI thread
  * @param txtNumberOfFiles    the text field for the aggregated number of files
  * @param txtFileSize         the text field for the aggregated file size
  * @param txtPlaybackDuration the text field for the aggregated duration
  * @param tableStatistics     the table with the statistics per archive
  * @param txtStatus           the text field for status messages
  * @param btnClose            the close button
  */
class StatisticsController(applicationContext: ApplicationContext,
                           archiveService: ArchiveService,
                           executionContext: ExecutionContext,
                           synchronizer: GUISynchronizer,
                           txtNumberOfFiles: StaticTextHandler,
                           txtFileSize: StaticTextHandler,
                           txtPlaybackDuration: StaticTextHandler,
                           tableStatistics: TableHandler,
                           txtStatus: StaticTextHandler,
                           btnClose: ComponentHandler[?])
  extends WindowListener, FormActionListener, ArchiveModel.ArchiveJsonSupport:

  import StatisticsController.*

  /** Provides an execution context in implicit scope. */
  private given ExecutionContext = executionContext

  /** The window managed by this controller. */
  private var window: Window = uninitialized

  /**
    * A counter for statistics requests. It is used to ignore responses of
    * requests that have been superseded by a newer request or that arrive
    * after the dialog has been closed.
    */
  private var requestCounter = 0

  override def windowDeactivated(event: WindowEvent): Unit = ()

  override def windowIconified(event: WindowEvent): Unit = ()

  override def windowActivated(event: WindowEvent): Unit = ()

  override def windowClosing(event: WindowEvent): Unit = ()

  override def windowDeiconified(event: WindowEvent): Unit = ()

  /**
    * @inheritdoc This implementation invalidates pending requests, so that
    *             their results are not applied to an already closed dialog.
    */
  override def windowClosed(event: WindowEvent): Unit =
    requestCounter += 1

  /**
    * @inheritdoc This implementation loads the statistics from the archive
    *             server when the dialog is opened.
    */
  override def windowOpened(event: WindowEvent): Unit =
    window = WindowUtils.windowFromEventEx(event)
    loadStatistics()

  /**
    * @inheritdoc This implementation handles the buttons of the dialog.
    */
  override def actionPerformed(event: FormActionEvent): Unit =
    event.getHandler match
      case `btnClose` =>
        window.close(false)

      case _ =>

  /**
    * Loads the statistics from the archive server and updates the UI when the
    * result is available.
    */
  private def loadStatistics(): Unit =
    requestCounter += 1
    val currentRequest = requestCounter
    showLoading()

    val future = archiveService.queryData[ArchiveModel.ServerStatistics](StatisticsUrl)
    future.onComplete:
      case Success(statistics) =>
        synchronizer.asyncInvoke: () =>
          if currentRequest == requestCounter then
            updateStatistics(statistics)

      case Failure(exception) =>
        log.error("Failed to load statistics from the archive server.", exception)
        synchronizer.asyncInvoke: () =>
          if currentRequest == requestCounter then
            txtStatus.setText(applicationContext.getResourceText(ResError))

  /**
    * Populates the UI with the given statistics.
    *
    * @param statistics the statistics to display
    */
  private def updateStatistics(statistics: ArchiveModel.ServerStatistics): Unit =
    updateSummary(statistics.aggregatedStatistics)
    tableStatistics.getModel.clear()
    statistics.archiveStatistics.toList.sortBy(_._1).foreach: (archiveName, archiveStats) =>
      val data = ArchiveStatisticsData(
        archiveName = archiveName,
        numberOfFiles = archiveStats.numberOfFiles,
        size = formatSize(archiveStats.size),
        playbackDuration = formatPlaybackDuration(archiveStats, applicationContext)
      )
      tableStatistics.getModel.add(data)
    tableStatistics.tableDataChanged()
    txtStatus.setText("")

  /**
    * Updates the text fields with the aggregated statistics.
    *
    * @param statistics the aggregated statistics
    */
  private def updateSummary(statistics: ArchiveModel.ArchiveStatistics): Unit =
    txtNumberOfFiles.setText(statistics.numberOfFiles.toString)
    txtFileSize.setText(formatSize(statistics.size))
    txtPlaybackDuration.setText(formatPlaybackDuration(statistics, applicationContext))

  /**
    * Prepares the dialog for a statistics request that is in progress.
    */
  private def showLoading(): Unit =
    txtStatus.setText(applicationContext.getResourceText(ResLoading))
