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
import de.oliver_heger.linedj.shared.archive.metadata.Checksums
import net.sf.jguiraffe.gui.app.ApplicationBuilderData
import net.sf.jguiraffe.locators.FileLocator
import org.mockito.Mockito.*
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatestplus.mockito.MockitoSugar

import java.util.concurrent.atomic.AtomicReference

/**
  * Test class for [[OpenValidationDialogCommand]].
  */
class OpenValidationDialogCommandSpec extends AnyFlatSpec, Matchers, MockitoSugar:
  "An OpenValidationDialogCommand" should "pass the locator to the base class" in :
    val locator = FileLocator.getInstance("test.loc")

    val command = new OpenValidationDialogCommand(
      locator,
      "/some/endpoint",
      new AtomicReference(),
      "someTitle",
      "someEntityType",
      "someContextType"
    )

    command.getLocator should be(locator)

  it should "correctly initialize the builder context" in :
    val Endpoint = "/validation/test/endpoint"
    val DialogTitle = "Test validation dialog"
    val EntityType = "Test validation entities"
    val ContextType = "Test context"

    val MediaData = List(
      ArchiveModel.MediumOverview(Checksums.MediumChecksum("medium1"), "Medium 1"),
      ArchiveModel.MediumOverview(Checksums.MediumChecksum("medium2"), "Medium 2"),
      ArchiveModel.MediumOverview(Checksums.MediumChecksum("medium3"), "Medium 3")
    )
    val refMedia = new AtomicReference(ArchiveModel.MediaOverview(MediaData))
    val expectedMapping = Map(
      Checksums.MediumChecksum("medium1") -> "Medium 1",
      Checksums.MediumChecksum("medium2") -> "Medium 2",
      Checksums.MediumChecksum("medium3") -> "Medium 3"
    )
    val mockBuilderData = mock[ApplicationBuilderData]

    val command = new OpenValidationDialogCommand(
      FileLocator.getInstance("locator.loc"),
      Endpoint,
      refMedia,
      DialogTitle,
      EntityType,
      ContextType
    )
    command.prepareBuilderData(mockBuilderData)

    verify(mockBuilderData).addProperty(OpenValidationDialogCommand.PropValidationEndpoint, Endpoint)
    verify(mockBuilderData).addProperty(OpenValidationDialogCommand.PropDialogTitle, DialogTitle)
    verify(mockBuilderData).addProperty(OpenValidationDialogCommand.PropEntityType, EntityType)
    verify(mockBuilderData).addProperty(OpenValidationDialogCommand.PropContextType, ContextType)
    verify(mockBuilderData).addProperty(OpenValidationDialogCommand.PropMediaNames, expectedMapping)

  it should "propagate an empty media name mapping if no media overview objects are available" in :
    val command = new OpenValidationDialogCommand(
      FileLocator.getInstance("locator.loc"),
      "/some/endpoint",
      new AtomicReference(),
      "someTitle",
      "someEntityType",
      "someContextType"
    )
    val mockBuilderData = mock[ApplicationBuilderData]

    command.prepareBuilderData(mockBuilderData)

    verify(mockBuilderData).addProperty(OpenValidationDialogCommand.PropMediaNames, Map.empty)
