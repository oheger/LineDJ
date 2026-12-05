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

package de.oliver_heger.linedj.apps.archive.login

import com.github.cloudfiles.core.http.Secret
import de.oliver_heger.linedj.archive.server.cloud.model.CloudArchiveModel
import de.oliver_heger.linedj.platform.ActionTestHelper
import de.oliver_heger.linedj.platform.archiveclient.{ArchiveService, ArchiveStateMonitor, LoginService}
import de.oliver_heger.linedj.platform.comm.MessageBus
import net.sf.jguiraffe.gui.builder.components.model.TableHandler
import net.sf.jguiraffe.gui.builder.event.FormChangeEvent
import net.sf.jguiraffe.gui.builder.window.WindowEvent
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.{doReturn, verify, verifyNoInteractions, when}
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatestplus.mockito.MockitoSugar

import java.util
import java.util.concurrent.atomic.AtomicReference
import scala.compiletime.uninitialized

object LoginControllerSpec:
  /** The icon for the waiting state. */
  private val IconWaiting = new Object

  /** The icon for the loaded state. */
  private val IconLoaded = new Object

  /** The icon for the failure state. */
  private val IconError = new Object

  /** The name of a test credential. */
  private val CredentialName = "TestCredential"

  /** The value of the test credential. */
  private val CredentialValue = "secretCredentialValue"

  /** A test object with a login state. */
  private val TestLoginState = LoginService.ArchiveLoginState(
    waitingArchives = Set("country music"),
    loadedArchives = Set("Rock Music", "Classic Music"),
    failedArchives = Map("Pop Music" -> CloudArchiveModel.FailedArchive("Pop Music", "Error", 1)),
    fileCredentials = Set("cloudPasswords"),
    archiveCredentials = Set("TestArchive.username", "TestArchive.password", "archive.crypt")
  )
end LoginControllerSpec

/**
  * Test class for [[LoginController]].
  */
class LoginControllerSpec extends AnyFlatSpec, Matchers, MockitoSugar, ActionTestHelper:

  import LoginControllerSpec.*

  "A LoginController" should "implement window listener methods" in :
    val helper = new ControllerTestHelper

    helper.testWindowEvents()

  it should "register a change listener at the login service" in :
    val helper = new ControllerTestHelper

    helper.openWindow()
      .testArchiveChangeListener(TestLoginState, LoginController.LoginStateChanged(TestLoginState))

  it should "remove the change listener when the window is closed" in :
    val helper = new ControllerTestHelper

    helper.testArchiveChangeListenerUnregistration()

  it should "disable all actions initially" in :
    val helper = new ControllerTestHelper

    helper.openWindow()
      .checkActionEnabled("actionEnterCredential", enabled = false)
      .checkActionEnabled("actionEnterFileCredential", enabled = false)

  it should "populate the table with the archive state" in :
    val expectedTableModel = List(
      LoginController.TableElement("Classic Music", IconLoaded),
      LoginController.TableElement("country music", IconWaiting),
      LoginController.TableElement("Pop Music", IconError),
      LoginController.TableElement("Rock Music", IconLoaded)
    )
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .checkArchivesPopulated(expectedTableModel)

  it should "populate the table with archive credentials" in :
    val expectedTableModel = List(
      LoginController.TableElement("archive.crypt", IconWaiting),
      LoginController.TableElement("TestArchive.password", IconWaiting),
      LoginController.TableElement("TestArchive.username", IconWaiting)
    )
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .checkArchiveCredentialsPopulated(expectedTableModel)

  it should "populate the table with file credentials" in :
    val expectedTableModel = List(
      LoginController.TableElement("cloudPasswords", IconWaiting)
    )
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .checkFileCredentialsPopulated(expectedTableModel)

  it should "update the status line when the selection of the archives table changes" in :
    val expectedState = ArchiveStatusHelper.ArchiveState.Failed("Error", 1)
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .sendArchiveTableSelectionChange(2)
      .expectStatusLineUpdate(expectedState)

  it should "clear the status line if no archive is selected" in :
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .sendArchiveTableSelectionChange(-1)
      .expectStatusLineCleared()

  it should "enable the enter archive credential action if an archive credential is selected" in :
    val helper = new ControllerTestHelper

    helper.openWindow()
      .messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .sendArchiveCredentialsTableSelectionChange(1)
      .checkActionEnabled("actionEnterCredential", enabled = true)
      .checkActionEnabled("actionEnterFileCredential", enabled = false)

  it should "disable the enter archive credential action if no archive credential is selected" in :
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .sendArchiveCredentialsTableSelectionChange(-1)
      .checkActionEnabled("actionEnterCredential", enabled = false)

  it should "enable the enter file credential action if a file credential is selected" in :
    val helper = new ControllerTestHelper

    helper.openWindow()
      .messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .sendFileCredentialsTableSelectionChange(0)
      .checkActionEnabled("actionEnterFileCredential", enabled = true)
      .checkActionEnabled("actionEnterCredential", enabled = false)

  it should "disable the enter file credential action if no file credential is selected" in :
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .sendFileCredentialsTableSelectionChange(-1)
      .checkActionEnabled("actionEnterFileCredential", enabled = false)

  it should "update the current archive credential if an archive credential is selected" in :
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .sendArchiveCredentialsTableSelectionChange(1)
      .expectCurrentArchiveCredential("TestArchive.password")

  it should "reset the current archive credential if no archive credential is selected" in :
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .sendArchiveCredentialsTableSelectionChange(-1)
      .expectCurrentArchiveCredential(null)

  it should "update the current file credential if a file credential is selected" in :
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .sendFileCredentialsTableSelectionChange(0)
      .expectCurrentFileCredential("cloudPasswords")

  it should "reset the current file credential if no file credential is selected" in :
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .sendFileCredentialsTableSelectionChange(-1)
      .expectCurrentFileCredential(null)

  it should "trigger the archive monitor on receiving a login state change notification" in :
    val helper = new ControllerTestHelper

    helper.messageBusReceive(LoginController.LoginStateChanged(TestLoginState))
      .verifyArchiveStateMonitorReset()

  it should "handle a newly entered credential" in :
    val credentialData = LoginController.CredentialEntered(CredentialName, Secret(CredentialValue))
    val helper = new ControllerTestHelper

    helper.messageBusReceive(credentialData)
      .verifyCredentialPassed()

  /**
    * A test helper class managing the controller to be tested and its
    * dependencies.
    */
  private class ControllerTestHelper:
    /** The mock for the message bus. */
    private val messageBus = mock[MessageBus]

    /** The mock for the login service. */
    private val loginService = mock[LoginService]

    /** The mock for the archive service. */
    private val archiveService = mock[ArchiveService]

    /** The model collection for the archives table. */
    private val modelArchives = new util.ArrayList[LoginController.TableElement]

    /** The model collection for the archive credentials table. */
    private val modelArchiveCredentials = new util.ArrayList[LoginController.TableElement]

    /** The model collection for the file credentials table. */
    private val modelFileCredentials = new util.ArrayList[LoginController.TableElement]

    /** The mock for the handler for the archives table. */
    private val handlerArchives = createTableHandler(modelArchives)

    /** The mock for the handler for the archive credentials table. */
    private val handlerArchiveCredentials = createTableHandler(modelArchiveCredentials)

    /** The mock for the handler for the file credentials table. */
    private val handlerFileCredentials = createTableHandler(modelFileCredentials)

    /** The mock for the status helper. */
    private val statusHelper = createStatusHelper()

    /** The reference for the current archive credential. */
    private val refArchiveCredential = new AtomicReference[String]

    /** The reference for the current file credential. */
    private val refFileCredential = new AtomicReference[String]

    /** The controller to be tested. */
    private val controller = createController()

    /** Stores the change listener at the login service. */
    private var loginStateListener: ArchiveStateMonitor.ArchiveChangeListener[LoginService.ArchiveLoginState] =
      uninitialized

    /**
      * Tests the dummy implementations for the window listener interface.
      */
    def testWindowEvents(): Unit =
      val event = mock[WindowEvent]
      controller.windowActivated(event)
      controller.windowClosed(event)
      controller.windowClosing(event)
      controller.windowDeactivated(event)
      controller.windowDeiconified(event)
      controller.windowIconified(event)
      verifyNoInteractions(event)

    /**
      * Send a window opened event to the test controller which should trigger
      * some initialization tasks.
      *
      * @return this test helper
      */
    def openWindow(): ControllerTestHelper =
      val event = mock[WindowEvent]
      controller.windowOpened(event)
      verifyNoInteractions(event)
      this

    /**
      * Tests that an event listener has been registered at the login service.
      * Simulates a state change notification and checks whether an expected
      * message is published on the message bus.
      *
      * @param state           the state passed to the notification
      * @param expectedMessage the message on the message bus
      * @return this test helper
      */
    def testArchiveChangeListener(state: LoginService.ArchiveLoginState, expectedMessage: Any): ControllerTestHelper =
      verify(loginService).addChangeListener(controller)
      controller.archiveStateChanged(state)
      verify(messageBus).publish(expectedMessage)
      this

    /**
      * Tests whether the change listener at the login service is removed again
      * when the window is closed.
      *
      * @return this test helper
      */
    def testArchiveChangeListenerUnregistration(): ControllerTestHelper =
      controller.windowClosed(mock)
      verify(loginService).removeChangeListener(controller)
      this

    /**
      * Tests whether the specified action has the given enabled flag.
      *
      * @param name    the name of the action
      * @param enabled the expected enabled flag
      * @return this test helper
      */
    def checkActionEnabled(name: String, enabled: Boolean): ControllerTestHelper =
      isActionEnabled(name) shouldBe enabled
      this

    /**
      * Simulates an incoming message on the message bus.
      *
      * @param message the message on the bus
      * @return this test helper
      */
    def messageBusReceive(message: Any): ControllerTestHelper =
      controller.receive(message)
      this

    /**
      * Checks that the table with cloud archives has been populated correctly.
      *
      * @param expArchives the expected archives
      * @return this test helper
      */
    def checkArchivesPopulated(expArchives: Iterable[LoginController.TableElement]): ControllerTestHelper =
      checkHandlerPopulated(handlerArchives, expArchives)

    /**
      * Checks that the table with archive credentials has been populated
      * correctly.
      *
      * @param expCredentials the expected credentials
      * @return this test helper
      */
    def checkArchiveCredentialsPopulated(expCredentials: Iterable[LoginController.TableElement]): ControllerTestHelper =
      checkHandlerPopulated(handlerArchiveCredentials, expCredentials)

    /**
      * Checks that the table with file credentials has been populated
      * correctly.
      *
      * @param expCredentials the expected credentials
      * @return this test helper
      */
    def checkFileCredentialsPopulated(expCredentials: Iterable[LoginController.TableElement]): ControllerTestHelper =
      checkHandlerPopulated(handlerFileCredentials, expCredentials)

    /**
      * Expects an update of the status line for the given archive state.
      *
      * @param state the archive state
      * @return this test helper
      */
    def expectStatusLineUpdate(state: ArchiveStatusHelper.ArchiveState): ControllerTestHelper =
      verify(statusHelper).updateStatusLine(state)
      this

    /**
      * Expects that the status line was cleared.
      *
      * @return this test helper
      */
    def expectStatusLineCleared(): ControllerTestHelper =
      verify(statusHelper).clearStatusLine()
      this

    /**
      * Tests whether the given archive credential has been set as the current
      * one.
      *
      * @param credential the expected credential
      * @return this test helper
      */
    def expectCurrentArchiveCredential(credential: String): ControllerTestHelper =
      refArchiveCredential.get() should be(credential)
      this

    /**
      * Tests whether the given file credential has been set as the current
      * one.
      *
      * @param credential the expected credential
      * @return this test helper
      */
    def expectCurrentFileCredential(credential: String): ControllerTestHelper =
      refFileCredential.get() should be(credential)
      this

    /**
      * Notifies the controller about a change in the selection of the archives
      * table.
      *
      * @param idx the new selected index
      * @return this test helper
      */
    def sendArchiveTableSelectionChange(idx: Int): ControllerTestHelper =
      when(handlerArchives.getSelectedIndex).thenReturn(idx)
      controller.elementChanged(new FormChangeEvent(this, handlerArchives, "foo"))
      this

    /**
      * Notifies the controller about a change in the selection of the archive
      * credentials table.
      *
      * @param idx the new selected index
      * @return this test helper
      */
    def sendArchiveCredentialsTableSelectionChange(idx: Int): ControllerTestHelper =
      when(handlerArchiveCredentials.getSelectedIndex).thenReturn(idx)
      controller.elementChanged(new FormChangeEvent(this, handlerArchiveCredentials, "bar"))
      this

    /**
      * Notifies the controller about a change in the selection of the file
      * credentials table.
      *
      * @param idx the new selected index
      * @return this test helper
      */
    def sendFileCredentialsTableSelectionChange(idx: Int): ControllerTestHelper =
      when(handlerFileCredentials.getSelectedIndex).thenReturn(idx)
      controller.elementChanged(new FormChangeEvent(this, handlerFileCredentials, "baz"))
      this

    /**
      * Verifies that the archive state monitor is reset on receiving an update
      * of the login state.
      *
      * @return this test helper
      */
    def verifyArchiveStateMonitorReset(): ControllerTestHelper =
      verify(archiveService).expectChanges()
      this

    /**
      * Verifies that a newly entered credential is passed to the login
      * service.
      *
      * @return this test helper
      */
    def verifyCredentialPassed(): ControllerTestHelper =
      verify(loginService).setCredentials(Map(CredentialName -> CredentialValue))
      verify(loginService).expectChanges()
      this

    /**
      * Checks whether the model of a table handler has been initialized
      * correctly.
      *
      * @param handler  the handler in question
      * @param expModel the expected model collection
      * @return this test helper
      */
    private def checkHandlerPopulated(handler: TableHandler,
                                      expModel: Iterable[LoginController.TableElement]): ControllerTestHelper =
      verify(handler).tableDataChanged()
      verify(handler).setSelectedIndex(-1)
      checkTableModel(handler.getModel, expModel)

    /**
      * Checks that a table model has been populated correctly.
      *
      * @param model    the actual model
      * @param expModel the expected model
      * @return this test helper
      */
    private def checkTableModel(model: util.List[_],
                                expModel: Iterable[LoginController.TableElement]): ControllerTestHelper =
      import scala.jdk.CollectionConverters.*
      model.asScala should contain theSameElementsInOrderAs expModel
      this

    /**
      * Creates a mock table handler that returns the specified model.
      *
      * @param model the table model
      * @return the handler
      */
    private def createTableHandler(model: util.ArrayList[LoginController.TableElement]): TableHandler =
      val handler = mock[TableHandler]
      doReturn(model).when(handler).getModel
      handler

    /**
      * Creates a mock for the status helper.
      *
      * @return the mock status helper
      */
    private def createStatusHelper(): ArchiveStatusHelper =
      val helper = mock[ArchiveStatusHelper]
      when(helper.iconForState(any())).thenAnswer(
        (invocation: InvocationOnMock) => invocation.getArgument[ArchiveStatusHelper.ArchiveState](0) match
          case ArchiveStatusHelper.ArchiveState.Waiting => IconWaiting
          case ArchiveStatusHelper.ArchiveState.Loaded => IconLoaded
          case ArchiveStatusHelper.ArchiveState.Failed(_, _) => IconError
      )
      doReturn(IconWaiting).when(helper).iconWaiting
      helper

    /**
      * Creates the controller to be tested.
      *
      * @return the test controller
      */
    private def createController(): LoginController =
      createAction("actionEnterCredential")
      createAction("actionEnterFileCredential")
      new LoginController(
        messageBus,
        createActionStore(),
        loginService,
        archiveService,
        handlerArchives,
        handlerArchiveCredentials,
        handlerFileCredentials,
        statusHelper,
        refArchiveCredential,
        refFileCredential
      )
