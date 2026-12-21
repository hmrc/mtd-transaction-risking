/*
 * Copyright 2026 HM Revenue & Customs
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

package uk.gov.hmrc.mtdtransactionrisking.v1.scheduling

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import org.bson.types.ObjectId
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.{times, verify, verifyNoInteractions, when}
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatestplus.mockito.MockitoSugar
import play.api.Logger
import uk.gov.hmrc.mtdtransactionrisking.config.AppConfig
import uk.gov.hmrc.mtdtransactionrisking.v1.repositories.{NrsSubmissionWorkItemStore, RsdInteractionWorkItemStore}
import uk.gov.hmrc.play.bootstrap.tools.LogCapturing

import scala.concurrent.{ExecutionContext, Future}

class ReplayFailedWorkItemsSpec extends AnyWordSpec with Matchers with MockitoSugar with ScalaFutures with LogCapturing:

  private val nrsId = new ObjectId()
  private val anotherNrsId = new ObjectId()
  private val rsdId = new ObjectId()

  private given ExecutionContext = ExecutionContext.parasitic

  private def shouldHaveLogged(logs: List[ILoggingEvent], level: Level, text: String): Unit =
    val captured = logs.map(event => s"${event.getLevel} ${event.getFormattedMessage}").mkString("\n  ", "\n  ", "\n")
    withClue(s"Expected a $level line containing \"$text\". Captured:$captured") {
      logs.exists(event => event.getLevel == level && event.getFormattedMessage.contains(text)) shouldBe true
    }

  private class Setup(nrsIds: Seq[String] = Nil, rsdIds: Seq[String] = Nil):
    val appConfig: AppConfig = mock[AppConfig]
    val nrsStore: NrsSubmissionWorkItemStore = mock[NrsSubmissionWorkItemStore]
    val rsdStore: RsdInteractionWorkItemStore = mock[RsdInteractionWorkItemStore]

    when(appConfig.nrsRequeueIds).thenReturn(nrsIds)
    when(appConfig.rsdRequeueIds).thenReturn(rsdIds)
    when(nrsStore.requeuePermanentlyFailed(any[ObjectId]())).thenReturn(Future.successful(true))
    when(rsdStore.requeuePermanentlyFailed(any[ObjectId]())).thenReturn(Future.successful(true))

    def runReplayAndCheckLogs(check: List[ILoggingEvent] => Unit): Unit =
      withCaptureOfLoggingFrom(Logger(classOf[ReplayFailedWorkItems])) { logs =>
        runReplay()
        check(logs)
      }

    def runReplay(): Unit =
      new ReplayFailedWorkItems(appConfig, () => nrsStore, () => rsdStore).completed.futureValue

  "ReplayFailedWorkItems" when:

    "no ids are configured" should:

      "not touch either store or log anything" in new Setup():
        runReplayAndCheckLogs { logs =>
          logs shouldBe empty
        }

        verifyNoInteractions(nrsStore, rsdStore)

    "NRS ids are configured" should:

      "requeue each NRS item and leave RSD alone" in new Setup(nrsIds = Seq(nrsId.toHexString, anotherNrsId.toHexString)):
        runReplayAndCheckLogs { logs =>
          shouldHaveLogged(logs, Level.WARN, "requeueing 2 NRS work item(s)")
          shouldHaveLogged(logs, Level.WARN, s"requeued NRS work item $nrsId")
          shouldHaveLogged(logs, Level.WARN, s"requeued NRS work item $anotherNrsId")
        }

        verify(nrsStore).requeuePermanentlyFailed(nrsId)
        verify(nrsStore).requeuePermanentlyFailed(anotherNrsId)
        verifyNoInteractions(rsdStore)

    "RSD ids are configured" should:

      "requeue each RSD item and leave NRS alone" in new Setup(rsdIds = Seq(rsdId.toHexString)):
        runReplayAndCheckLogs { logs =>
          shouldHaveLogged(logs, Level.WARN, s"requeued RSD work item $rsdId")
        }

        verify(rsdStore).requeuePermanentlyFailed(rsdId)
        verifyNoInteractions(nrsStore)

    "both NRS and RSD ids are configured" should:

      "requeue both" in new Setup(nrsIds = Seq(nrsId.toHexString), rsdIds = Seq(rsdId.toHexString)):
        runReplay()

        verify(nrsStore).requeuePermanentlyFailed(nrsId)
        verify(rsdStore).requeuePermanentlyFailed(rsdId)

    "an id has spaces around it" should:

      "trim it and requeue the item" in new Setup(nrsIds = Seq(s"  ${nrsId.toHexString} ")):
        runReplay()

        verify(nrsStore).requeuePermanentlyFailed(nrsId)

    "an id is not valid" should:

      "log an error, skip it and still requeue the valid ids" in new Setup(nrsIds = Seq("not-an-id", nrsId.toHexString)):
        runReplayAndCheckLogs { logs =>
          shouldHaveLogged(logs, Level.ERROR, "'not-an-id' is not a valid NRS work item id")
          shouldHaveLogged(logs, Level.WARN, s"requeued NRS work item $nrsId")
        }

        verify(nrsStore, times(1)).requeuePermanentlyFailed(any[ObjectId]())
        verify(nrsStore).requeuePermanentlyFailed(nrsId)

    "the item is not found or not permanently failed" should:

      "log a warning and finish normally" in new Setup(nrsIds = Seq(nrsId.toHexString)):
        when(nrsStore.requeuePermanentlyFailed(any[ObjectId]())).thenReturn(Future.successful(false))

        runReplayAndCheckLogs { logs =>
          shouldHaveLogged(logs, Level.WARN, s"NRS work item $nrsId not requeued")
        }

    "the store returns a failed Future" should:

      "log an error and still requeue the other items" in new Setup(nrsIds = Seq(nrsId.toHexString), rsdIds = Seq(rsdId.toHexString)):
        when(nrsStore.requeuePermanentlyFailed(any[ObjectId]()))
          .thenReturn(Future.failed(new RuntimeException("mongo unavailable")))

        runReplayAndCheckLogs { logs =>
          shouldHaveLogged(logs, Level.ERROR, s"failed to requeue NRS work item $nrsId")
          shouldHaveLogged(logs, Level.WARN, s"requeued RSD work item $rsdId")
        }

        verify(rsdStore).requeuePermanentlyFailed(rsdId)

    "the store throws before returning a Future" should:

      "log an error and still requeue the other items" in new Setup(nrsIds = Seq(nrsId.toHexString), rsdIds = Seq(rsdId.toHexString)):
        when(nrsStore.requeuePermanentlyFailed(any[ObjectId]())).thenThrow(new RuntimeException("store unavailable"))

        runReplayAndCheckLogs { logs =>
          shouldHaveLogged(logs, Level.ERROR, s"failed to requeue NRS work item $nrsId")
          shouldHaveLogged(logs, Level.WARN, s"requeued RSD work item $rsdId")
        }

        verify(rsdStore).requeuePermanentlyFailed(rsdId)

    "the ids config cannot be read" should:

      "log an error, finish normally and still requeue the other store" in new Setup(rsdIds = Seq(rsdId.toHexString)):
        // For example nrs-retry.requeue-on-startup.ids set to a single string instead of a list
        when(appConfig.nrsRequeueIds).thenThrow(new RuntimeException("WrongType: expected a list"))

        runReplayAndCheckLogs { logs =>
          shouldHaveLogged(logs, Level.ERROR, "NRS replay failed")
          shouldHaveLogged(logs, Level.WARN, s"requeued RSD work item $rsdId")
        }

        verifyNoInteractions(nrsStore)
        verify(rsdStore).requeuePermanentlyFailed(rsdId)

    "any line is logged" should:

      "start with the class prefix" in new Setup(nrsIds = Seq("not-an-id", nrsId.toHexString)):
        runReplayAndCheckLogs { logs =>
          logs should not be empty
          all(logs.map(_.getFormattedMessage)) should startWith("[ReplayFailedWorkItems]")
        }
