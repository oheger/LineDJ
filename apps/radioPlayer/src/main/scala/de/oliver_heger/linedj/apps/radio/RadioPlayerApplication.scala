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

import de.oliver_heger.linedj.platform.app.{ApplicationAsyncStartup, ClientApplication}
import net.sf.jguiraffe.gui.app.ApplicationContext

import scala.concurrent.duration.*

object RadioPlayerApplication:
  /** The name of this application. */
  final val ApplicationName = "radioPlayer"

  /** Constant for the prefix for all configuration properties. */
  final val ConfigPrefix = "radio.player"

  /**
    * Name of a configuration property that controls whether the player server
    * should be shut down on application exit. The default is **false**.
    */
  final val PropShutdownServer = ConfigPrefix + ".shutdownServer"

  /**
    * Name of a configuration property that defines the maximum text length for
    * the field displaying title information. If the text to be displayed
    * exceeds this length, it is rotated.
    */
  final val PropMaxFieldSize = ConfigPrefix + ".maxFieldSize"

  /**
    * Name of a configuration property that defines the rotation speed in
    * characters per second. If the title information is too long for the
    * text field, the text is rotated with this speed.
    */
  final val PropRotationSpeed = ConfigPrefix + ".rotationSpeed"

  /** Default value for the maxFieldSize property. */
  final val DefaultMaxFieldSize = 25

  /** Default value for the rotationSpeed property. */
  final val DefaultRotationSpeed = 1

  /**
    * The name of a bean of type Boolean that holds the flag whether the
    * player server should be shut down on application exit.
    */
  final val BeanShutdownServer = ApplicationName + ".shutdownServer"

  /**
    * The name of the bean defining the maximum length of the text field for
    * title information. This controls when rotation should be used.
    */
  final val BeanMaxFieldSize = ApplicationName + ".maxFieldSize"

  /**
    * The name of the bean defining the delay for the rotation animation.
    */
  final val BeanRotationDelay = ApplicationName + ".rotationDelay"
end RadioPlayerApplication

/**
  * The main application class of the radio player application.
  *
  * This application is a pure UI client of the radio platform. The platform
  * establishes the connection to the player server, processes commands from
  * the message bus, and publishes the resulting radio player states consumed
  * by the UI.
  */
class RadioPlayerApplication
  extends ClientApplication(RadioPlayerApplication.ApplicationName), ApplicationAsyncStartup:

  import RadioPlayerApplication.*

  /**
    * @inheritdoc This implementation reads some properties from the management
    *             configuration and adds them as beans to the main bean
    *             context, so that they can be injected into other beans.
    */
  override def createApplicationContext(): ApplicationContext =
    val appCtx = super.createApplicationContext()

    addBeanDuringApplicationStartup(
      BeanShutdownServer,
      clientApplicationContext.managementConfiguration.getBoolean(PropShutdownServer, false)
    )
    addBeanDuringApplicationStartup(
      BeanMaxFieldSize,
      clientApplicationContext.managementConfiguration.getInt(PropMaxFieldSize, DefaultMaxFieldSize)
    )
    val rotationSpeed = clientApplicationContext.managementConfiguration.getInt(
      PropRotationSpeed,
      DefaultRotationSpeed
    )
    val rotationDelay = 1.second / rotationSpeed
    addBeanDuringApplicationStartup(BeanRotationDelay, rotationDelay)
    appCtx
