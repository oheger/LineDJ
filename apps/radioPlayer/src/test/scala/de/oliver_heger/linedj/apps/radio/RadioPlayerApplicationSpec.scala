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

package de.oliver_heger.linedj.apps.radio

import de.oliver_heger.linedj.platform.app.{AppWithTestPlatform, ApplicationAsyncStartup, ApplicationSyncStartup, ApplicationTestSupport, ClientApplication, ClientApplicationContext}
import de.oliver_heger.linedj.platform.bus.MessageBusRegistration
import net.sf.jguiraffe.gui.builder.action.ActionStore
import org.apache.commons.configuration.Configuration
import org.scalatest.BeforeAndAfterEach
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

import scala.concurrent.duration.{DurationInt, FiniteDuration}

object RadioPlayerApplicationSpec:
  /** The name of the start playback action. */
  private val ActionStartPlayback = "startPlaybackAction"

  /** The name of the stop playback action. */
  private val ActionStopPlayback = "stopPlaybackAction"
end RadioPlayerApplicationSpec

/**
  * Test class for [[RadioPlayerApplication]].
  */
class RadioPlayerApplicationSpec extends AnyFlatSpec, BeforeAndAfterEach, Matchers, ApplicationTestSupport:

  import RadioPlayerApplicationSpec.*

  override protected def afterEach(): Unit =
    configProperties = Map.empty
    super.afterEach()

  /**
    * A map with properties that are added to the management configuration when
    * the test application is created.
    */
  private var configProperties = Map.empty[String, AnyRef]

  /**
    * @inheritdoc This implementation sets some properties in the management
    *             configuration.
    */
  override def createClientApplicationContext(config: Configuration): ClientApplicationContext =
    val ctx = super.createClientApplicationContext(config)
    configProperties.foreach: (key, value) =>
      ctx.managementConfiguration.addProperty(key, value)
    ctx

  /**
    * Creates a new test application that starts up synchronously.
    *
    * @return the test application instance
    */
  private def createApp(): RadioPlayerApplication =
    new RadioPlayerApplication with ApplicationSyncStartup with AppWithTestPlatform

  /**
    * Obtains the UI controller from the main window bean context.
    *
    * @param application the application
    * @return the UI controller bean
    */
  private def queryController(application: RadioPlayerApplication): RadioController =
    queryBean[RadioController](application.getMainWindowBeanContext, "radioController")

  "A RadioPlayerApplication" should "construct an instance correctly" in :
    val app = new RadioPlayerApplication

    app shouldBe a[ApplicationAsyncStartup]
    app.appName should be(RadioPlayerApplication.ApplicationName)

  it should "define a message bus registration bean" in :
    val application = activateApp(createApp())

    val busReg = queryBean[MessageBusRegistration](
      application.getMainWindowBeanContext,
      ClientApplication.BeanMessageBusRegistration
    )
    busReg.listeners should contain only queryController(application)

  it should "create a bean for the UI controller" in :
    val application = activateApp(createApp())

    queryController(application) shouldBe a[RadioController]

  it should "disable the playback actions on startup" in :
    val application = activateApp(createApp())

    val actionStore = queryBean[ActionStore](application.getMainWindowBeanContext, "ACTION_STORE")
    actionStore.getAction(ActionStartPlayback).isEnabled shouldBe false
    actionStore.getAction(ActionStopPlayback).isEnabled shouldBe false

  it should "add the shutdownServer configuration property as a bean in the context" in :
    configProperties += RadioPlayerApplication.PropShutdownServer -> java.lang.Boolean.TRUE
    val application = activateApp(createApp())

    val shutdownFlag = queryBean[java.lang.Boolean](
      application.getMainWindowBeanContext,
      RadioPlayerApplication.BeanShutdownServer
    )

    shutdownFlag.booleanValue() shouldBe true

  it should "use false as default value for the shutdownServer flag bean" in :
    val application = activateApp(createApp())

    val shutdownFlag = queryBean[java.lang.Boolean](
      application.getMainWindowBeanContext,
      RadioPlayerApplication.BeanShutdownServer
    )

    shutdownFlag.booleanValue() shouldBe false

  it should "add a bean for the maxFieldSize configuration property" in :
    configProperties += RadioPlayerApplication.PropMaxFieldSize -> java.lang.Integer.valueOf(17)
    val application = activateApp(createApp())

    val maxFieldSize = queryBean[Int](application.getMainWindowBeanContext, RadioPlayerApplication.BeanMaxFieldSize)

    maxFieldSize should be(17)

  it should "use a default maximum field size" in :
    val application = activateApp(createApp())

    val maxFieldSize = queryBean[Int](application.getMainWindowBeanContext, RadioPlayerApplication.BeanMaxFieldSize)

    maxFieldSize should be(RadioPlayerApplication.DefaultMaxFieldSize)

  it should "add a bean for the rotationDelay" in :
    configProperties += RadioPlayerApplication.PropRotationSpeed -> java.lang.Integer.valueOf(4)
    val application = activateApp(createApp())

    val rotationDelay = queryBean[FiniteDuration](
      application.getMainWindowBeanContext,
      RadioPlayerApplication.BeanRotationDelay
    )

    rotationDelay should be(250.millis)

  it should "use a default rotation delay" in :
    val application = activateApp(createApp())

    val rotationDelay = queryBean[FiniteDuration](
      application.getMainWindowBeanContext,
      RadioPlayerApplication.BeanRotationDelay
    )

    rotationDelay should be(1.second)
