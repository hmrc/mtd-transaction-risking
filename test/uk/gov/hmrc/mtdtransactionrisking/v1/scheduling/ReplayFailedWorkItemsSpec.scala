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

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

class ReplayFailedWorkItemsSpec extends AnyWordSpec with Matchers with MockitoSugar with ScalaFutures with LogCapturing:

  private val nrsId = new ObjectId()
  private val anotherNrsId = new ObjectId()
  private val rsdId = new ObjectId()

  private def logged(logs: List[ILoggingEvent], level: Level, text: String): Boolean =
    logs.exists(event => event.getLevel == level && event.getFormattedMessage.contains(text))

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

    // The replay starts when the class is created, so create it only after the stubs above
    def runReplay(): Unit =
      new ReplayFailedWorkItems(appConfig, () => nrsStore, () => rsdStore).completed.futureValue

  "ReplayFailedWorkItems" when {

    "no ids are configured" should {
      "not touch either store or log anything" in new Setup():
        runReplayAndCheckLogs { logs =>
          logs shouldBe empty
        }

        verifyNoInteractions(nrsStore, rsdStore)
    }

    "NRS ids are configured" should {
      "requeue each NRS item and leave RSD alone" in new Setup(nrsIds = Seq(nrsId.toHexString, anotherNrsId.toHexString)):
        runReplayAndCheckLogs { logs =>
          logged(logs, Level.WARN, "requeueing 2 NRS work item(s)") shouldBe true
          logged(logs, Level.WARN, s"requeued NRS work item $nrsId") shouldBe true
          logged(logs, Level.WARN, s"requeued NRS work item $anotherNrsId") shouldBe true
        }

        verify(nrsStore).requeuePermanentlyFailed(nrsId)
        verify(nrsStore).requeuePermanentlyFailed(anotherNrsId)
        verifyNoInteractions(rsdStore)
    }

    "RSD ids are configured" should {
      "requeue each RSD item and leave NRS alone" in new Setup(rsdIds = Seq(rsdId.toHexString)):
        runReplayAndCheckLogs { logs =>
          logged(logs, Level.WARN, s"requeued RSD work item $rsdId") shouldBe true
        }

        verify(rsdStore).requeuePermanentlyFailed(rsdId)
        verifyNoInteractions(nrsStore)
    }

    "it logs anything" should {
      "start every line with the class prefix" in new Setup(nrsIds = Seq("not-an-id", nrsId.toHexString)):
        runReplayAndCheckLogs { logs =>
          logs should not be empty
          all(logs.map(_.getFormattedMessage)) should startWith("[ReplayFailedWorkItems]")
        }
    }

    "both NRS and RSD ids are configured" should {
      "requeue both" in new Setup(nrsIds = Seq(nrsId.toHexString), rsdIds = Seq(rsdId.toHexString)):
        runReplay()

        verify(nrsStore).requeuePermanentlyFailed(nrsId)
        verify(rsdStore).requeuePermanentlyFailed(rsdId)
    }

    "an id has spaces around it" should {
      "trim it and requeue the item" in new Setup(nrsIds = Seq(s"  ${nrsId.toHexString} ")):
        runReplay()

        verify(nrsStore).requeuePermanentlyFailed(nrsId)
    }

    "an id is not valid" should {
      "log an error, skip it and still requeue the valid ids" in new Setup(nrsIds = Seq("not-an-id", nrsId.toHexString)):
        runReplayAndCheckLogs { logs =>
          logged(logs, Level.ERROR, "'not-an-id' is not a valid NRS work item id") shouldBe true
          logged(logs, Level.WARN, s"requeued NRS work item $nrsId") shouldBe true
        }

        verify(nrsStore, times(1)).requeuePermanentlyFailed(any[ObjectId]())
        verify(nrsStore).requeuePermanentlyFailed(nrsId)
    }

    "the item is not found or not permanently failed" should {
      "log a warning and finish normally" in new Setup(nrsIds = Seq(nrsId.toHexString)):
        when(nrsStore.requeuePermanentlyFailed(any[ObjectId]())).thenReturn(Future.successful(false))

        runReplayAndCheckLogs { logs =>
          logged(logs, Level.WARN, s"NRS work item $nrsId not requeued") shouldBe true
        }
    }

    "the store fails" should {
      "log an error and still requeue the other items" in new Setup(nrsIds = Seq(nrsId.toHexString), rsdIds = Seq(rsdId.toHexString)):
        when(nrsStore.requeuePermanentlyFailed(any[ObjectId]())).thenReturn(Future.failed(new RuntimeException("mongo unavailable")))

        runReplayAndCheckLogs { logs =>
          logged(logs, Level.ERROR, s"failed to requeue NRS work item $nrsId") shouldBe true
          logged(logs, Level.WARN, s"requeued RSD work item $rsdId") shouldBe true
        }

        verify(rsdStore).requeuePermanentlyFailed(rsdId)
    }
  }
