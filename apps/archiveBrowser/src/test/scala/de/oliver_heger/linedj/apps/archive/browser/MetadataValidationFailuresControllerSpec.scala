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
import de.oliver_heger.linedj.platform.app.{ClientApplication, ClientApplicationContext}
import de.oliver_heger.linedj.platform.archiveclient.ArchiveService
import de.oliver_heger.linedj.shared.archive.metadata.Checksums
import net.sf.jguiraffe.gui.app.ApplicationContext
import net.sf.jguiraffe.gui.builder.components.model.{StaticTextHandler, TableHandler}
import net.sf.jguiraffe.gui.builder.event.FormActionEvent
import net.sf.jguiraffe.gui.builder.utils.GUISynchronizer
import net.sf.jguiraffe.gui.builder.window.{Window, WindowEvent}
import net.sf.jguiraffe.gui.forms.ComponentHandler
import net.sf.jguiraffe.resources.Message
import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.http.scaladsl.model.*
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.testkit.TestKit
import org.apache.pekko.util.ByteString
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.*
import org.scalatest.BeforeAndAfterAll
import org.scalatest.flatspec.AnyFlatSpecLike
import org.scalatest.matchers.should.Matchers
import org.scalatestplus.mockito.MockitoSugar
import spray.json.*

import java.util
import java.util.concurrent.{CountDownLatch, TimeUnit}
import scala.concurrent.{Future, Promise}

object MetadataValidationFailuresControllerSpec:
  /** The status text displayed while failures are loaded. */
  private val LoadingStatus = "Loading validation failures..."

  /** The status text displayed if loading failures failed. */
  private val ErrorStatus = "Failed to load validation failures."

  /** The status text pattern for the number of failures. */
  private val StatusCountPattern = "Number of validation failures: %d"

  /** The endpoint URL passed to the test controller. */
  private val EndpointURL = "/api/archive/test-validation-endpoint"

  /** The title to be used for the dialog. */
  private val DialogTitle = "Validation test dialog"

  /** The number of synthetic failures used in tests. */
  private val FailureCount = 130

  /**
    * Generates the ID of a test medium based on an index.
    *
    * @param idx the index
    * @return the ID of this test medium
    */
  private def testMediumID(idx: Int): Checksums.MediumChecksum = Checksums.MediumChecksum(s"medium-$idx")

  /**
    * Generates the title of a test medium based on the given index.
    *
    * @param idx the index
    * @return the title of the test medium with this index
    */
  private def testMediumTitle(idx: Int): String = s"Test medium $idx"

  /**
    * Generates a synthetic validation failure whose properties are derived
    * from the given index.
    *
    * @param idx the index of the failure
    * @return the synthetic failure
    */
  private def failure(idx: Int): ArchiveModel.MetadataValidationFailure =
    ArchiveModel.MetadataValidationFailure(
      itemID = s"item-$idx",
      mediumID = testMediumID(idx),
      name = s"Song $idx",
      context = s"Album $idx",
      error = ArchiveModel.MetadataError.values(idx % ArchiveModel.MetadataError.values.length)
    )

  /** The list of test failures returned by the archive server. */
  private val TestFailures: List[ArchiveModel.MetadataValidationFailure] =
    (1 to FailureCount).map(failure).toList

  /**
    * A mapping from medium IDs to medium titles which is only defined for half
    * of the test media.
    */
  private val TestMediaMapping = (1 to FailureCount).filter(_ % 2 == 0)
    .map(idx => testMediumID(idx) -> testMediumTitle(idx)).toMap
end MetadataValidationFailuresControllerSpec

/**
  * Test class for [[MetadataValidationFailuresController]].
  */
class MetadataValidationFailuresControllerSpec(testSystem: ActorSystem) extends TestKit(testSystem), AnyFlatSpecLike,
  Matchers, MockitoSugar, BeforeAndAfterAll:

  def this() = this(ActorSystem("MetadataValidationFailuresControllerSpec"))

  override protected def afterAll(): Unit =
    TestKit.shutdownActorSystem(system)
    super.afterAll()

  import MetadataValidationFailuresControllerSpec.*

  "A MetadataValidationFailuresController" should "query failures and show a loading status when opened" in :
    val helper = new MetadataValidationFailuresControllerTestHelper

    helper.expectFailures(Promise[HttpResponse]().future)
      .openWindow()
      .verifyRequest()
      .verifyStatus(LoadingStatus)

    helper.failuresModel.isEmpty shouldBe true

  it should "display validation failures and the failure count" in :
    val helper = new MetadataValidationFailuresControllerTestHelper

    helper.expectFailures(Future.successful(helper.createResponse(TestFailures)))
      .openWindow()
      .awaitLoadingComplete()
      .verifyTableRows()
      .verifyStatus("Number of validation failures: 64")
      .verifyStatus("Number of validation failures: 128")
      .verifyStatus(s"Number of validation failures: $FailureCount")

  it should "show an error status if the request fails" in :
    val helper = new MetadataValidationFailuresControllerTestHelper

    helper.expectFailures(Future.failed(new RuntimeException("test exception")))
      .openWindow()
      .awaitLoadingComplete()
      .verifyStatus(ErrorStatus)

    helper.failuresModel.isEmpty shouldBe true

  it should "set the title of the dialog window" in :
    val helper = new MetadataValidationFailuresControllerTestHelper

    helper.expectFailures(Promise[HttpResponse]().future)
      .openWindow()

    verify(helper.window).setTitle(DialogTitle)

  it should "close the dialog when the close button is clicked" in :
    val helper = new MetadataValidationFailuresControllerTestHelper

    helper.expectFailures(Future.successful(helper.createResponse(TestFailures)))
      .openWindow()
      .clickClose()

    verify(helper.window).close(false)

  it should "ignore a response that arrives after the dialog was closed" in :
    val responsePromise = Promise[HttpResponse]()
    val helper = new MetadataValidationFailuresControllerTestHelper
    helper.expectFailures(responsePromise.future)

    helper.openWindow()
      .notifyWindowClosed()
    responsePromise.success(helper.createResponse(TestFailures))

    helper.verifyLoadingNotCompleted()
    helper.failuresModel.isEmpty shouldBe true

  /**
    * A test helper class managing a controller to be tested and its
    * dependencies.
    */
  private class MetadataValidationFailuresControllerTestHelper extends ArchiveModel.ArchiveJsonSupport:
    /** A latch to be triggered when the data has been loaded. */
    private val latchLoadingComplete = new CountDownLatch(1)

    /** The application context. */
    private val applicationContext = createApplicationContext()

    /** A mock for the archive service. */
    private val archiveService: ArchiveService = mock[ArchiveService]

    /** The model of the failures table. */
    val failuresModel: util.ArrayList[AnyRef] = new util.ArrayList[AnyRef]

    /** The handler of the failures table. */
    private val tableFailures = createTableHandler()

    /** The text field for status messages. */
    private val txtStatus: StaticTextHandler = mock[StaticTextHandler]

    /** The close button. */
    private val btnClose: ComponentHandler[Boolean] = mock[ComponentHandler[Boolean]]

    /** The dialog window. */
    val window: Window = mock[Window]

    /** The controller to be tested. */
    private lazy val controller = new MetadataValidationFailuresController(
      applicationContext,
      archiveService,
      createApplication(),
      new TestGuiSynchronizer,
      TestMediaMapping,
      EndpointURL,
      DialogTitle,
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
    def expectFailures(result: Future[HttpResponse]): MetadataValidationFailuresControllerTestHelper =
      when(archiveService.sendRequest(any[HttpRequest]())).thenReturn(result)
      this

    /**
      * Creates an HTTP response with a JSON entity containing the given
      * failures.
      *
      * @param failures the failures to include in the response
      * @return the HTTP response
      */
    def createResponse(failures: List[ArchiveModel.MetadataValidationFailure]): HttpResponse =
      val json = failures.map(_.toJson.compactPrint).mkString("[", ",", "]")
      HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, Source.single(ByteString(json))))

    /**
      * Simulates opening the dialog.
      *
      * @return this test helper
      */
    def openWindow(): MetadataValidationFailuresControllerTestHelper =
      controller.windowOpened(windowEvent())
      this

    /**
      * Waits until all data has been loaded from the server.
      *
      * @return this test helper
      */
    def awaitLoadingComplete(): MetadataValidationFailuresControllerTestHelper =
      latchLoadingComplete.await(3, TimeUnit.SECONDS) shouldBe true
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
      * Verifies that the expected request was sent to the archive service.
      */
    def verifyRequest(): MetadataValidationFailuresControllerTestHelper =
      val captor = ArgumentCaptor.forClass(classOf[HttpRequest])
      verify(archiveService).sendRequest(captor.capture())
      captor.getValue.uri should be(Uri(EndpointURL))
      this

    /**
      * Checks whether the status field displays the given text.
      *
      * @param text the expected status text
      * @return this test helper
      */
    def verifyStatus(text: String): MetadataValidationFailuresControllerTestHelper =
      verify(txtStatus, atLeastOnce()).setText(text)
      this

    /**
      * Checks whether the table contains the expected validation failures in
      * sorted order (by medium title, then context, then name).
      *
      * @return this test helper
      */
    def verifyTableRows(): MetadataValidationFailuresControllerTestHelper =
      val expected = TestFailures.map: failure =>
        MetadataValidationFailureData(
          name = failure.name,
          mediumID = TestMediaMapping.getOrElse(failure.mediumID, failure.mediumID.checksum),
          context = failure.context,
          error = failure.error.toString
        )
      .sortBy(row => (row.getMediumID, row.getContext, row.getName))

      failuresModel.size() should be(expected.size)
      expected.zipWithIndex.foreach: (exp, idx) =>
        val row = failuresModel.get(idx).asInstanceOf[MetadataValidationFailureData]
        row should be(exp)
      this

    /**
      * Verifies that no loading completed status is displayed.
      *
      * @return this test helper
      */
    def verifyLoadingNotCompleted(): MetadataValidationFailuresControllerTestHelper =
      latchLoadingComplete.await(200, TimeUnit.MILLISECONDS) shouldBe false
      this

    /**
      * Creates a mock application providing access to the actor system.
      *
      * @return the mock application
      */
    private def createApplication(): ClientApplication =
      val app = mock[ClientApplication]
      val context = mock[ClientApplicationContext]
      when(app.clientApplicationContext).thenReturn(context)
      when(context.actorSystem).thenReturn(system)
      app

    /**
      * Creates a mock for the application context and prepares the resource
      * lookups needed by the controller.
      *
      * @return the mock application context
      */
    private def createApplicationContext(): ApplicationContext =
      val context = mock[ApplicationContext]
      when(context.getResourceText(MetadataValidationFailuresController.ResLoading)).thenReturn(LoadingStatus)
      when(context.getResourceText(MetadataValidationFailuresController.ResError)).thenAnswer: _ =>
        latchLoadingComplete.countDown()
        ErrorStatus
      when(context.getResourceText(any[Message]())).thenAnswer: invocation =>
        val message = invocation.getArgument[Message](0)
        message.getResourceGroup should be(null)
        message.getResourceKey should be(MetadataValidationFailuresController.ResStatusCount)
        val count = message.getParameters.head.asInstanceOf[java.lang.Integer]
        if count.intValue() == FailureCount && isSortedByMediumContextName then
          latchLoadingComplete.countDown()
        StatusCountPattern.format(count)
      context

    /**
      * Checks whether the current table model is sorted by medium, context,
      * and name.
      *
      * @return **true** if the model is sorted; **false** otherwise
      */
    private def isSortedByMediumContextName: Boolean =
      val rows = (0 until failuresModel.size()).map: idx =>
        val row = failuresModel.get(idx).asInstanceOf[MetadataValidationFailureData]
        (row.getMediumID, row.getContext, row.getName)
      rows == rows.sorted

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
