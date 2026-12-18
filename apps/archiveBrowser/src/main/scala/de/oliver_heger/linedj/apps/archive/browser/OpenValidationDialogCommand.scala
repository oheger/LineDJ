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
import net.sf.jguiraffe.gui.app.{ApplicationBuilderData, OpenWindowCommand}
import net.sf.jguiraffe.locators.Locator

import java.util.concurrent.atomic.AtomicReference

object OpenValidationDialogCommand:
  /**
    * The name under which the validation endpoint is stored in the builder
    * context.
    */
  final val PropValidationEndpoint = "validation.endpoint"

  /**
    * The name under which the mapping of media IDs to media names is stored in
    * the builder context.
    */
  final val PropMediaNames = "validation.mediaNames"

  /**
    * The name under which the title of the dialog is stored in the builder
    * context.
    */
  final val PropDialogTitle = "validation.dialogTitle"

  /**
    * The name under which the entity type name is stored in the builder 
    * context. This is used for the column header for the entity name.
    */
  final val PropEntityType = "validation.entityType"

  /**
    * The name under which the context type name is stored in the builder
    * context. This is used as header for the context column.
    */
  final val PropContextType = "validation.contextType"
end OpenValidationDialogCommand

/**
  * A specialized command to open the dialog with metadata validation errors.
  *
  * This class prepares the Jelly context with some data which is required by
  * the controller of the validation dialog. Since the dialog is used to show
  * validation failures for media files and albums, a few parts of the UI need
  * to be customized. In addition, a mapping of media IDs to media names has to
  * be passed.
  *
  * @param scriptLocator the locator pointing to the Jelly script
  * @param endpoint      the URL of the endpoint to be called
  * @param refMedia      a reference with the known media
  * @param dialogTitle   the title of the dialog
  * @param entityType    the type of the entities that are validated
  * @param contextType   the type of the context for validated entities
  */
class OpenValidationDialogCommand(scriptLocator: Locator,
                                  val endpoint: String,
                                  refMedia: AtomicReference[ArchiveModel.MediaOverview],
                                  dialogTitle: String,
                                  entityType: String,
                                  contextType: String) extends OpenWindowCommand(scriptLocator):

  import OpenValidationDialogCommand.*

  override def prepareBuilderData(builderData: ApplicationBuilderData): Unit =
    super.prepareBuilderData(builderData)

    builderData.addProperty(PropValidationEndpoint, endpoint)
    builderData.addProperty(PropDialogTitle, dialogTitle)
    builderData.addProperty(PropEntityType, entityType)
    builderData.addProperty(PropContextType, contextType)

    val mediaNameMapping = Option(refMedia.get()).map: overviews =>
      overviews.media.map: medium =>
        medium.id -> medium.title
      .toMap
    builderData.addProperty(PropMediaNames, mediaNameMapping.getOrElse(Map.empty))
