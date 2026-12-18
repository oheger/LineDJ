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
import de.oliver_heger.linedj.io.parser.JsonStreamParser
import de.oliver_heger.linedj.platform.app.ClientApplication
import de.oliver_heger.linedj.platform.archiveclient.ArchiveService
import de.oliver_heger.linedj.shared.archive.metadata.Checksums
import net.sf.jguiraffe.gui.app.ApplicationContext
import net.sf.jguiraffe.gui.builder.components.model.{StaticTextHandler, TableHandler}
import net.sf.jguiraffe.gui.builder.event.{FormActionEvent, FormActionListener}
import net.sf.jguiraffe.gui.builder.utils.GUISynchronizer
import net.sf.jguiraffe.gui.builder.window.{Window, WindowEvent, WindowListener, WindowUtils}
import net.sf.jguiraffe.gui.forms.ComponentHandler
import net.sf.jguiraffe.resources.Message
import org.apache.logging.log4j.LogManager
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.model.HttpRequest

import scala.compiletime.uninitialized
import scala.concurrent.ExecutionContext
import scala.util.{Failure, Success}

/**
  * A data class to be used in the table model to display a single metadata
  * validation failure.
  *
  * @param name     the name of the affected item
  * @param mediumID the ID of the medium containing the item
  * @param context  additional context information about the item
  * @param error    the validation error
  */
private[browser] case class MetadataValidationFailureData(name: String,
                                                          mediumID: String,
                                                          context: String,
                                                          error: String):
  /**
    * Returns the name of the affected item.
    *
    * @return the item name
    */
  def getName: String = name

  /**
    * Returns the ID of the medium containing the item.
    *
    * @return the medium ID
    */
  def getMediumID: String = mediumID

  /**
    * Returns context information about the item.
    *
    * @return the context
    */
  def getContext: String = context

  /**
    * Returns the validation error.
    *
    * @return the error
    */
  def getError: String = error
end MetadataValidationFailureData

object MetadataValidationFailuresController:
  /** Resource ID for the message displayed while validation failures are loaded. */
  private[browser] val ResLoading = "valfail_loading"

  /** Resource ID for the message displayed if loading validation failures failed. */
  private[browser] val ResError = "valfail_error"

  /** Resource ID for the status message showing the number of failures. */
  private[browser] val ResStatusCount = "valfail_status_count"

  /**
    * The chunk size for updating the UI when new validation failures are
    * received from the server.
    */
  private val UIUpdateChunkSize = 64

  /** The logger. */
  private val log = LogManager.getLogger(classOf[MetadataValidationFailuresController])
end MetadataValidationFailuresController


/**
  * A controller class for the dialog that displays metadata validation failures
  * reported by the connected archive server.
  *
  * The controller queries the validation failures when the dialog is opened and
  * populates the table with the result. The response is processed as a stream
  * so that large result sets do not have to be deserialized in a single shot.
  * Incoming failures are appended to the table in chunks in the UI thread.
  *
  * @param applicationContext the application context
  * @param archiveService     the service to query the archive server
  * @param app                the associated client application
  * @param synchronizer       the object for synchronizing with the UI thread
  * @param mediaNameMapping   a mapping from media IDs to their names
  * @param validationEndpoint the URL to the endpoint for loading data
  * @param dialogTitle        the title of the dialog
  * @param tableFailures      the table with the validation failures
  * @param txtStatus          the text field for status messages
  * @param btnClose           the close button
  */
class MetadataValidationFailuresController(applicationContext: ApplicationContext,
                                           archiveService: ArchiveService,
                                           app: ClientApplication,
                                           synchronizer: GUISynchronizer,
                                           mediaNameMapping: Map[Checksums.MediumChecksum, String],
                                           validationEndpoint: String,
                                           dialogTitle: String,
                                           tableFailures: TableHandler,
                                           txtStatus: StaticTextHandler,
                                           btnClose: ComponentHandler[?])
  extends WindowListener, FormActionListener, ArchiveModel.ArchiveJsonSupport:

  import MetadataValidationFailuresController.*

  /** Provides an execution context in implicit scope. */
  private given ExecutionContext = app.clientApplicationContext.actorSystem.dispatcher

  /** Provides the actor system in implicit scope. */
  private given ActorSystem = app.clientApplicationContext.actorSystem

  /** The window managed by this controller. */
  private var window: Window = uninitialized

  /**
    * A counter for requests. It is used to ignore responses of requests that
    * have been superseded by a newer request or that arrive after the dialog
    * has been closed.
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
    * @inheritdoc This implementation loads the validation failures from the
    *             archive server when the dialog is opened.
    */
  override def windowOpened(event: WindowEvent): Unit =
    window = WindowUtils.windowFromEventEx(event)
    window.setTitle(dialogTitle)
    loadFailures()

  /**
    * @inheritdoc This implementation handles the buttons of the dialog.
    */
  override def actionPerformed(event: FormActionEvent): Unit =
    event.getHandler match
      case `btnClose` =>
        window.close(false)

      case _ =>

  /**
    * Loads the validation failures from the archive server and updates the UI
    * when results become available. The response entity is parsed as a JSON
    * stream to avoid loading the full list into memory at once.
    */
  private def loadFailures(): Unit =
    requestCounter += 1
    val currentRequest = requestCounter
    showLoading()
    tableFailures.getModel.clear()
    tableFailures.tableDataChanged()

    val future = archiveService.sendRequest(HttpRequest(uri = validationEndpoint))
    future.onComplete:
      case Success(response) =>
        val done = JsonStreamParser.parseStream[ArchiveModel.MetadataValidationFailure, Any](response.entity.dataBytes)
          .grouped(UIUpdateChunkSize)
          .runForeach: chunk =>
            synchronizer.asyncInvoke: () =>
              if currentRequest == requestCounter then
                appendFailures(chunk)
        done.onComplete:
          case Success(_) =>
            synchronizer.asyncInvoke: () =>
              if currentRequest == requestCounter then
                sortFailures()
                updateStatusCount()

          case Failure(exception) =>
            log.error("Failed to process metadata validation failures from the archive server.", exception)
            synchronizer.asyncInvoke: () =>
              if currentRequest == requestCounter then
                txtStatus.setText(applicationContext.getResourceText(ResError))

      case Failure(exception) =>
        log.error("Failed to load metadata validation failures from the archive server.", exception)
        synchronizer.asyncInvoke: () =>
          if currentRequest == requestCounter then
            txtStatus.setText(applicationContext.getResourceText(ResError))

  /**
    * Appends a chunk of validation failures to the table and updates the
    * status line.
    *
    * @param failures the chunk of failures to append
    */
  private def appendFailures(failures: scala.collection.immutable.Seq[ArchiveModel.MetadataValidationFailure]): Unit =
    failures.foreach: failure =>
      val data = MetadataValidationFailureData(
        name = failure.name,
        mediumID = mediaNameMapping.getOrElse(failure.mediumID, failure.mediumID.checksum),
        context = failure.context,
        error = failure.error.toString
      )
      tableFailures.getModel.add(data)
    tableFailures.tableDataChanged()
    updateStatusCount()

  /**
    * Updates the status line to show the current number of failures.
    */
  private def updateStatusCount(): Unit =
    val message = Message(null, ResStatusCount, tableFailures.getModel.size())
    txtStatus.setText(applicationContext.getResourceText(message))

  /**
    * Sorts the table rows by medium title, then context, then name.
    * This is invoked after all failures have been loaded so that the
    * final order is deterministic.
    */
  private def sortFailures(): Unit =
    val model = tableFailures.getModel
    val rows = (0 until model.size()).map(model.get(_).asInstanceOf[MetadataValidationFailureData]).toList
    val sorted = rows.sortBy: row =>
      (row.getMediumID, row.getContext, row.getName)
    model.clear()
    sorted.foreach(model.add)
    tableFailures.tableDataChanged()

  /**
    * Prepares the dialog for a request that is in progress.
    */
  private def showLoading(): Unit =
    txtStatus.setText(applicationContext.getResourceText(ResLoading))
