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
    * The name of a bean of type Boolean that holds the flag whether the
    * player server should be shut down on application exit.
    */
  final val BeanShutdownServer = ApplicationName + ".shutdownServer"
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
    appCtx
