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
import de.oliver_heger.linedj.shared.archive.metadata.Checksums
import net.sf.jguiraffe.gui.app.ApplicationContext
import net.sf.jguiraffe.gui.builder.components.model.{StaticTextHandler, TableHandler}
import net.sf.jguiraffe.gui.builder.event.FormActionEvent
import net.sf.jguiraffe.gui.builder.utils.GUISynchronizer
import net.sf.jguiraffe.gui.builder.window.{Window, WindowEvent}
import net.sf.jguiraffe.gui.forms.ComponentHandler
import net.sf.jguiraffe.resources.Message
import org.mockito.ArgumentMatchers.{any, eq as argEq}
import org.mockito.Mockito.*
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatestplus.mockito.MockitoSugar

import java.util
import scala.concurrent.{ExecutionContext, Future, Promise}

object MetadataValidationFailuresControllerSpec:
  /** The status text displayed while failures are loaded. */
  private val LoadingStatus = "Loading validation failures..."

  /** The status text displayed if loading failures failed. */
  private val ErrorStatus = "Failed to load validation failures."

  /** The status text pattern for the number of failures. */
  private val StatusCountPattern = "Number of validation failures: %d"

  /** A test validation failure. */
  private val Failure1 = ArchiveModel.MetadataValidationFailure(
    itemID = "item-1",
    mediumID = Checksums.MediumChecksum("medium-1"),
    name = "Song 1",
    context = "Album 1",
    error = ArchiveModel.MetadataError.NoDuration
  )

  /** Another test validation failure. */
  private val Failure2 = ArchiveModel.MetadataValidationFailure(
    itemID = "item-2",
    mediumID = Checksums.MediumChecksum("medium-2"),
    name = "Song 2",
    context = "Album 2",
    error = ArchiveModel.MetadataError.NoArtist
  )

  /** The list of test failures returned by the archive server. */
  private val TestFailures = List(Failure1, Failure2)
end MetadataValidationFailuresControllerSpec

/**
  * Test class for [[MetadataValidationFailuresController]].
  */
class MetadataValidationFailuresControllerSpec extends AnyFlatSpec, Matchers, MockitoSugar:

  import MetadataValidationFailuresControllerSpec.*

  "A MetadataValidationFailuresController" should "query failures and show a loading status when opened" in :
    val helper = new MetadataValidationFailuresControllerTestHelper
    helper.expectFailures(Promise[List[ArchiveModel.MetadataValidationFailure]]().future)

    helper.openWindow()

    verify(helper.archiveService)
      .queryData(argEq(MetadataValidationFailuresController.ValidationFailuresUrl))(using any())
    helper.verifyStatus(LoadingStatus)
    helper.failuresModel.isEmpty shouldBe true

  it should "display validation failures and the failure count" in :
    val helper = new MetadataValidationFailuresControllerTestHelper
    helper.expectFailures(Future.successful(TestFailures))

    helper.openWindow()

    helper.verifyTableRows()
      .verifyStatus("Number of validation failures: 2")

  it should "show an error status if failures cannot be loaded" in :
    val helper = new MetadataValidationFailuresControllerTestHelper
    helper.expectFailures(Future.failed(new RuntimeException("test exception")))

    helper.openWindow()

    helper.verifyStatus(ErrorStatus)
    helper.failuresModel.isEmpty shouldBe true

  it should "close the dialog when the close button is clicked" in :
    val helper = new MetadataValidationFailuresControllerTestHelper
    helper.expectFailures(Future.successful(TestFailures))

    helper.openWindow()
      .clickClose()

    verify(helper.window).close(false)

  it should "ignore a response that arrives after the dialog was closed" in :
    val failuresPromise = Promise[List[ArchiveModel.MetadataValidationFailure]]()
    val helper = new MetadataValidationFailuresControllerTestHelper
    helper.expectFailures(failuresPromise.future)

    helper.openWindow()
      .notifyWindowClosed()
    failuresPromise.success(TestFailures)

    helper.failuresModel.isEmpty shouldBe true
    verify(helper.txtStatus, never()).setText("Number of validation failures: 2")

  /**
    * A test helper class managing a controller to be tested and its
    * dependencies.
    */
  private class MetadataValidationFailuresControllerTestHelper:
    /** The application context. */
    private val applicationContext = createApplicationContext()

    /** A mock for the archive service. */
    val archiveService: ArchiveService = mock[ArchiveService]

    /** The model of the failures table. */
    val failuresModel: util.ArrayList[AnyRef] = new util.ArrayList[AnyRef]

    /** The handler of the failures table. */
    private val tableFailures = createTableHandler()

    /** The text field for status messages. */
    val txtStatus: StaticTextHandler = mock[StaticTextHandler]

    /** The close button. */
    private val btnClose: ComponentHandler[Boolean] = mock[ComponentHandler[Boolean]]

    /** The dialog window. */
    val window: Window = mock[Window]

    /** The controller to be tested. */
    private lazy val controller = new MetadataValidationFailuresController(
      applicationContext,
      archiveService,
      ExecutionContext.parasitic,
      new TestGuiSynchronizer,
      tableFailures,
      txtStatus,
      btnClose
    )

    /**
      * Prepares the mock archive service to answer the request with the given
      * result.
      *
      * @param result the result of the request
      * @return this test helper
      */
    def expectFailures(result: Future[List[ArchiveModel.MetadataValidationFailure]]):
    MetadataValidationFailuresControllerTestHelper =
      doReturn(result)
        .when(archiveService).queryData(argEq(MetadataValidationFailuresController.ValidationFailuresUrl))(using any())
      this

    /**
      * Simulates opening the dialog.
      *
      * @return this test helper
      */
    def openWindow(): MetadataValidationFailuresControllerTestHelper =
      controller.windowOpened(windowEvent())
      this

    /**
      * Simulates closing the dialog window.
      *
      * @return this test helper
      */
    def notifyWindowClosed(): MetadataValidationFailuresControllerTestHelper =
      controller.windowClosed(windowEvent())
      this

    /**
      * Simulates a click on the close button.
      *
      * @return this test helper
      */
    def clickClose(): MetadataValidationFailuresControllerTestHelper =
      simulateButtonClick(btnClose)

    /**
      * Checks whether the status field displays the given text.
      *
      * @param text the expected status text
      * @return this test helper
      */
    def verifyStatus(text: String): MetadataValidationFailuresControllerTestHelper =
      verify(txtStatus).setText(text)
      this

    /**
      * Checks whether the table contains the expected validation failures.
      *
      * @return this test helper
      */
    def verifyTableRows(): MetadataValidationFailuresControllerTestHelper =
      failuresModel.size() should be(2)
      val row1 = failuresModel.get(0).asInstanceOf[MetadataValidationFailureData]
      row1.getItemID should be("item-1")
      row1.getMediumID should be("medium-1")
      row1.getName should be("Song 1")
      row1.getContext should be("Album 1")
      row1.getError should be("NoDuration")
      val row2 = failuresModel.get(1).asInstanceOf[MetadataValidationFailureData]
      row2.getItemID should be("item-2")
      row2.getMediumID should be("medium-2")
      row2.getName should be("Song 2")
      row2.getContext should be("Album 2")
      row2.getError should be("NoArtist")
      this

    /**
      * Creates a mock for the application context and prepares the resource
      * lookups needed by the controller.
      *
      * @return the mock application context
      */
    private def createApplicationContext(): ApplicationContext =
      val context = mock[ApplicationContext]
      when(context.getResourceText(MetadataValidationFailuresController.ResLoading)).thenReturn(LoadingStatus)
      when(context.getResourceText(MetadataValidationFailuresController.ResError)).thenReturn(ErrorStatus)
      when(context.getResourceText(any(classOf[Message])))
        .thenAnswer: invocation =>
          val message = invocation.getArgument[Message](0)
          message.getResourceKey should be(MetadataValidationFailuresController.ResStatusCount)
          message.getResourceGroup should be(null)
          StatusCountPattern.format(message.getParameters.head)
      context

    /**
      * Creates a mock for the handler of the failures table.
      *
      * @return the table handler
      */
    private def createTableHandler(): TableHandler =
      val handler = mock[TableHandler]
      doReturn(failuresModel).when(handler).getModel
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
    private def simulateButtonClick(button: ComponentHandler[Boolean]): MetadataValidationFailuresControllerTestHelper =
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
