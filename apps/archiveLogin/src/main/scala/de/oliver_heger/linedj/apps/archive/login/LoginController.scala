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
import de.oliver_heger.linedj.platform.archiveclient.{ArchiveService, ArchiveStateMonitor, LoginService}
import de.oliver_heger.linedj.platform.comm.{MessageBus, MessageBusListener}
import net.sf.jguiraffe.gui.builder.action.ActionStore
import net.sf.jguiraffe.gui.builder.components.model.TableHandler
import net.sf.jguiraffe.gui.builder.event.{FormChangeEvent, FormChangeListener}
import net.sf.jguiraffe.gui.builder.window.{WindowEvent, WindowListener}
import org.apache.pekko.actor.Actor.Receive

import java.util.concurrent.atomic.AtomicReference
import scala.beans.BeanProperty
import scala.compiletime.uninitialized

object LoginController:
  /** The name of the action that allows entering an archive credential. */
  private val ActionEnterArchiveCredential = "actionEnterCredential"

  /** The name of the action that allows entering a file credential. */
  private val ActionEnterFileCredential = "actionEnterFileCredential"

  /**
    * Data class that represents an element in a table model.
    *
    * @param name      the name to be displayed
    * @param iconState the state icon for this element
    */
  private[login] case class TableElement(@BeanProperty name: String,
                                         @BeanProperty iconState: AnyRef)

  /**
    * An internally used message class that wraps a changed archive login
    * state. On receiving a change notification from the login service, the
    * controller publishes a message of this class on the message bus that it
    * can then process in the event dispatch thread.
    *
    * @param state the new archive login state
    */
  private[login] case class LoginStateChanged(state: LoginService.ArchiveLoginState)

  /**
    * An internally used message class that is sent by the credentials 
    * controller when the user has entered the value of a credential.
    *
    * @param name  the name of the credential
    * @param value the secret value
    */
  private[login] case class CredentialEntered(name: String,
                                              value: Secret)

  /**
    * Retrieves the [[TableElement]] from the model of a table handler at a
    * specific index.
    *
    * @param tableHandler the table handler
    * @param index        the index
    * @return the element at this index
    */
  private def elementAt(tableHandler: TableHandler, index: Int): TableElement =
    tableHandler.getModel.get(index).asInstanceOf[TableElement]
end LoginController

/**
  * The controller class for the main window of the Archive Login application.
  *
  * The window displays a table with the current cloud archive state as well as
  * two tables with the pending credentials: one for credentials directly
  * related to archives and one for credentials that unlock credential files.
  * This controller manages the table models. It is registered as a change
  * listener at the [[LoginService]] and thus receives notifications with the
  * recent archive login state. This state is then fed into the table models.
  * The class also tracks the current table selections, so that actions can be
  * enabled or disabled accordingly.
  *
  * @param messageBus                  the message bus
  * @param actionStore                 the action manager
  * @param loginService                the login service
  * @param archiveService              the archive service
  * @param tabArchives                 the handler for the table of archives
  * @param tabArchiveCredentials       the handler for the table of archive credentials
  * @param tabFileCredentials          the handler for the table of file credentials
  * @param statusHelper                the helper object for archive states
  * @param refCurrentArchiveCredential holds the selected archive credential
  * @param refCurrentFileCredential    holds the selected file credential
  */
class LoginController(messageBus: MessageBus,
                      actionStore: ActionStore,
                      loginService: LoginService,
                      archiveService: ArchiveService,
                      tabArchives: TableHandler,
                      tabArchiveCredentials: TableHandler,
                      tabFileCredentials: TableHandler,
                      statusHelper: ArchiveStatusHelper,
                      refCurrentArchiveCredential: AtomicReference[String],
                      refCurrentFileCredential: AtomicReference[String])
  extends WindowListener, FormChangeListener, MessageBusListener,
    ArchiveStateMonitor.ArchiveChangeListener[LoginService.ArchiveLoginState]:

  import LoginController.*

  /** Stores the latest login state received via the message bus. */
  private var currentLoginState: LoginService.ArchiveLoginState = uninitialized

  override def windowActivated(event: WindowEvent): Unit = {}

  override def windowClosing(event: WindowEvent): Unit = {}

  override def windowClosed(event: WindowEvent): Unit =
    loginService.removeChangeListener(this)

  override def windowDeactivated(event: WindowEvent): Unit = {}

  override def windowDeiconified(event: WindowEvent): Unit = {}

  override def windowIconified(event: WindowEvent): Unit = {}

  override def windowOpened(event: WindowEvent): Unit =
    loginService.addChangeListener(this)
    enableAction(ActionEnterArchiveCredential, enabled = false)
    enableAction(ActionEnterFileCredential, enabled = false)

  /**
    * @inheritdoc This implementation handles changes in the selected index of
    *             the table handlers.
    */
  override def elementChanged(e: FormChangeEvent): Unit =
    e.getHandler match
      case `tabArchives` =>
        val index = tabArchives.getSelectedIndex
        if index >= 0 then
          val data = elementAt(tabArchives, index)
          statusHelper.updateStatusLine(ArchiveStatusHelper.stateFor(data.name, currentLoginState))
        else
          statusHelper.clearStatusLine()

      case `tabArchiveCredentials` =>
        handleCredentialSelection(tabArchiveCredentials, refCurrentArchiveCredential, ActionEnterArchiveCredential)

      case `tabFileCredentials` =>
        handleCredentialSelection(tabFileCredentials, refCurrentFileCredential, ActionEnterFileCredential)

  override def receive: Receive =
    case LoginStateChanged(loginState) =>
      val allArchives = loginState.loadedArchives ++ loginState.waitingArchives ++ loginState.failedArchives.keySet
      val archiveData = allArchives.map: name =>
        val state = ArchiveStatusHelper.stateFor(name, loginState)
        TableElement(name, statusHelper.iconForState(state))
      populateTable(tabArchives, archiveData)

      val archiveCredentialsData = loginState.archiveCredentials.map: cred =>
        TableElement(cred, statusHelper.iconWaiting)
      populateTable(tabArchiveCredentials, archiveCredentialsData)

      val fileCredentialsData = loginState.fileCredentials.map: cred =>
        TableElement(cred, statusHelper.iconWaiting)
      populateTable(tabFileCredentials, fileCredentialsData)

      currentLoginState = loginState
      archiveService.expectChanges()

    case CredentialEntered(name, value) =>
      loginService.setCredentials(Map(name -> value.secret))
      loginService.expectChanges()

  /**
    * @inheritdoc This implementation publishes a message with the updated
    *             state on the message bus, so that it can process this message
    *             in the event dispatch thread.
    */
  override def archiveStateChanged(state: LoginService.ArchiveLoginState): Unit =
    messageBus.publish(LoginStateChanged(state))

  /**
    * Writes the specified data into the table model of the given handler. This
    * function is called when a change notification about the login state is
    * received. It also sorts the data correctly.
    *
    * @param handler the table handler
    * @param data    the data for this table
    */
  private def populateTable(handler: TableHandler, data: Iterable[TableElement]): Unit =
    val sortedData = data.toList.sortWith((d1, d2) => d1.name.compareToIgnoreCase(d2.name) < 0)
    handler.getModel.clear()
    sortedData.foreach(handler.getModel.add)
    handler.setSelectedIndex(-1)
    handler.tableDataChanged()

  /**
    * Handles a selection change in one of the credential tables. If a
    * credential is selected, it becomes the current credential of the
    * corresponding type, and the associated action is enabled. Otherwise, the
    * current credential is reset, and the action is disabled.
    *
    * @param handler              the affected credential table
    * @param refCurrentCredential the reference to the current credential
    * @param actionName           the name of the action to enable or disable
    */
  private def handleCredentialSelection(handler: TableHandler,
                                        refCurrentCredential: AtomicReference[String],
                                        actionName: String): Unit =
    val index = handler.getSelectedIndex
    if index >= 0 then
      refCurrentCredential.set(elementAt(handler, index).name)
      enableAction(actionName, enabled = true)
    else
      refCurrentCredential.set(null)
      enableAction(actionName, enabled = false)

  /**
    * Sets the enabled state of an action.
    *
    * @param actionName the name of the action
    * @param enabled    the enabled state of the action
    */
  private def enableAction(actionName: String, enabled: Boolean): Unit =
    actionStore.getAction(actionName).setEnabled(enabled)
