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

package de.oliver_heger.linedj.archive.server.content

import de.oliver_heger.linedj.archive.server.model.ArchiveModel
import de.oliver_heger.linedj.shared.archive.metadata.{Checksums, MediaMetadata}
import org.apache.pekko.actor.testkit.typed.scaladsl.ScalaTestWithActorTestKit
import org.apache.pekko.actor.typed.ActorRef
import org.scalatest.flatspec.AnyFlatSpecLike
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.SpanSugar.convertIntToGrainOfTime

import scala.concurrent.duration.FiniteDuration

object ArchiveStatisticsActorSpec:
  /**
    * Creates a [[MediaMetadata]] object with the relevant properties based on
    * the given parameters.
    *
    * @param size     the size of the media file
    * @param duration the optional playback duration
    * @return the [[MediaMetadata]] for this file
    */
  private def createMetadata(size: Long, duration: Option[FiniteDuration] = None): MediaMetadata =
    MediaMetadata(
      size = size,
      duration = duration.map(_.toMillis.toInt),
      checksum = "some-irrelevant-checksum"
    )

  /**
    * Generates a medium ID for a test medium based on the given index.
    *
    * @param index the index
    * @return the ID of this test medium
    */
  private def testMediumID(index: Int): Checksums.MediumChecksum =
    Checksums.MediumChecksum("test-medium-" + index)

  /**
    * Generates the name of a test archive based on the given index.
    *
    * @param index the index
    * @return the name of this test archive
    */
  private def testArchive(index: Int): String = "test-archive-" + index
end ArchiveStatisticsActorSpec

/**
  * Test class for [[ArchiveStatisticsActor]].
  */
class ArchiveStatisticsActorSpec extends ScalaTestWithActorTestKit, AnyFlatSpecLike, Matchers:

  import ArchiveStatisticsActorSpec.*

  /**
    * Queries the specified statistics actor for the current server statistics
    * and returns the result.
    *
    * @param statisticsActor the statistics actor
    * @return the statistics returned by the actor
    */
  private def queryStatistics(statisticsActor: ActorRef[ArchiveStatisticsActor.StatisticsCommand]):
  ArchiveModel.ServerStatistics =
    val probe = testKit.createTestProbe[ArchiveModel.ServerStatistics]()
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.GetStatistics(probe.ref)
    probe.expectMessageType[ArchiveModel.ServerStatistics]

  "An ArchiveStatisticsActor" should "report correct initial statistics" in :
    val statisticsActor = testKit.spawn(ArchiveStatisticsActor.behavior())

    val stats = queryStatistics(statisticsActor)

    val expectedStatistics = ArchiveModel.ArchiveStatistics(
      numberOfFiles = 0,
      size = 0,
      playbackDuration = 0.millis,
      unknownDuration = false
    )
    val expectedServerStatistics = ArchiveModel.ServerStatistics(expectedStatistics, Map.empty)
    stats should be(expectedServerStatistics)

  it should "return aggregated statistics for several media files" in :
    val statisticsActor = testKit.spawn(ArchiveStatisticsActor.behavior())

    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(
      testMediumID(1),
      createMetadata(1000, Some(2.minutes))
    )
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(
      testMediumID(1),
      createMetadata(2000, Some(90.seconds))
    )
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(
      testMediumID(2),
      createMetadata(5000, Some(4.minutes))
    )

    val stats = queryStatistics(statisticsActor)
    val expectedStatistics = ArchiveModel.ArchiveStatistics(
      numberOfFiles = 3,
      size = 8000,
      playbackDuration = 450.seconds,
      unknownDuration = false
    )
    val expectedServerStatistics = ArchiveModel.ServerStatistics(expectedStatistics, Map.empty)
    stats should be(expectedServerStatistics)

  it should "correctly set the unknown Duration flag" in :
    val statisticsActor = testKit.spawn(ArchiveStatisticsActor.behavior())

    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(
      testMediumID(1),
      createMetadata(1000, Some(2.minutes))
    )
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(testMediumID(1), createMetadata(2000))
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(
      testMediumID(2),
      createMetadata(5000, Some(4.minutes))
    )

    val stats = queryStatistics(statisticsActor)
    val expectedStatistics = ArchiveModel.ArchiveStatistics(
      numberOfFiles = 3,
      size = 8000,
      playbackDuration = 360.seconds,
      unknownDuration = true
    )
    val expectedServerStatistics = ArchiveModel.ServerStatistics(expectedStatistics, Map.empty)
    stats should be(expectedServerStatistics)

  it should "calculate statistics for archives" in :
    val statisticsActor = testKit.spawn(ArchiveStatisticsActor.behavior())

    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMedium(testMediumID(1), testArchive(1))
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(
      testMediumID(1),
      createMetadata(1000, Some(2.minutes))
    )
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(
      testMediumID(1),
      createMetadata(2000, Some(90.seconds))
    )
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(
      testMediumID(2),
      createMetadata(5000, Some(4.minutes))
    )
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(
      testMediumID(2),
      createMetadata(2500, Some(100.seconds))
    )
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMedium(testMediumID(2), testArchive(2))
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMedium(testMediumID(3), testArchive(2))
    statisticsActor ! ArchiveStatisticsActor.StatisticsCommand.AddMediaFile(
      testMediumID(3),
      createMetadata(1000, Some(40.seconds))
    )

    val stats = queryStatistics(statisticsActor)
    val expectedAggregatedStatistics = ArchiveModel.ArchiveStatistics(
      numberOfFiles = 5,
      size = 11500,
      playbackDuration = 590.seconds,
      unknownDuration = false
    )
    val expectedArchive1Statistics = ArchiveModel.ArchiveStatistics(
      numberOfFiles = 2,
      size = 3000,
      playbackDuration = 210.seconds,
      unknownDuration = false
    )
    val expectedArchive2Statistics = ArchiveModel.ArchiveStatistics(
      numberOfFiles = 3,
      size = 8500,
      playbackDuration = 380.seconds,
      unknownDuration = false
    )
    val expectedServerStatistics = ArchiveModel.ServerStatistics(
      aggregatedStatistics = expectedAggregatedStatistics,
      archiveStatistics = Map(
        testArchive(1) -> expectedArchive1Statistics,
        testArchive(2) -> expectedArchive2Statistics
      )
    )
    stats should be(expectedServerStatistics)
