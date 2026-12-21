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

import com.typesafe.config.ConfigFactory
import org.apache.pekko.actor.ActorSystem
import org.mockito.Mockito
import org.mockito.Mockito.{clearInvocations, verify, when}
import org.scalatest.BeforeAndAfterEach
import org.scalatestplus.mockito.MockitoSugar
import play.api.Configuration
import play.api.inject.DefaultApplicationLifecycle
import uk.gov.hmrc.mtdtransactionrisking.config.AppConfig
import uk.gov.hmrc.mtdtransactionrisking.support.UnitSpec
import uk.gov.hmrc.mtdtransactionrisking.v1.services.InteractionService

import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration.*
import scala.concurrent.{Future, Promise}

class RsdRetrySchedulerSpec extends UnitSpec, MockitoSugar, BeforeAndAfterEach:

  private val initialDelay = 10.millis
  private val interval     = 20.millis

  private val waitFor  = 2000
  private val watchFor = 300

  private val actorSystems = new ConcurrentLinkedQueue[ActorSystem]()

  override def afterEach(): Unit =
    try
      Iterator
        .continually(actorSystems.poll())
        .takeWhile(_ != null)
        .foreach(actorSystem => await(actorSystem.terminate()))
    finally super.afterEach()

  private def featureSwitch(enabled: Boolean): Option[Configuration] =
    Some(Configuration(ConfigFactory.parseString(s"rsd-retry.enabled = $enabled")))

  private class Setup(enabled: Boolean = true):
    val actorSystem: ActorSystem = ActorSystem(s"rsd-retry-scheduler-spec-${UUID.randomUUID()}")
    actorSystems.add(actorSystem)

    val lifecycle: DefaultApplicationLifecycle = new DefaultApplicationLifecycle()
    val appConfig: AppConfig                   = mock[AppConfig]
    val interactionService: InteractionService = mock[InteractionService]

    when(appConfig.featureSwitch).thenReturn(featureSwitch(enabled))
    when(appConfig.rsdRetryInitialDelay).thenReturn(initialDelay)
    when(appConfig.rsdRetryInterval).thenReturn(interval)
    when(interactionService.processDueWorkItems()).thenReturn(Future.unit)

    def startScheduler(): Unit =
      new RsdRetryScheduler(actorSystem, lifecycle, appConfig, interactionService)

  "RsdRetryScheduler" when:

    "retry is enabled" should:

      "run the retry worker repeatedly" in new Setup():
        startScheduler()

        verify(interactionService, Mockito.timeout(waitFor).atLeast(2)).processDueWorkItems()

      "keep running after a run fails" in new Setup():
        when(interactionService.processDueWorkItems()).thenReturn(Future.failed(new RuntimeException("Mongo unavailable")))

        startScheduler()

        verify(interactionService, Mockito.timeout(waitFor).atLeast(2)).processDueWorkItems()

      "keep running when the run throws before returning a Future" in new Setup():
        when(interactionService.processDueWorkItems()).thenThrow(new RuntimeException("bad config"))

        startScheduler()

        verify(interactionService, Mockito.timeout(waitFor).atLeast(2)).processDueWorkItems()

      "not start another run while the previous run is still in progress" in new Setup():
        // A run that never finishes
        when(interactionService.processDueWorkItems()).thenReturn(Promise[Unit]().future)

        startScheduler()

        verify(interactionService, Mockito.timeout(waitFor)).processDueWorkItems()
        verify(interactionService, Mockito.after(watchFor).times(1)).processDueWorkItems()

      "stop running when the application stops" in new Setup():
        startScheduler()
        verify(interactionService, Mockito.timeout(waitFor)).processDueWorkItems()

        await(lifecycle.stop())
        clearInvocations(interactionService)

        verify(interactionService, Mockito.after(watchFor).never()).processDueWorkItems()

    "retry is disabled" should:

      "not run the retry worker" in new Setup(enabled = false):
        startScheduler()

        verify(interactionService, Mockito.after(watchFor).never()).processDueWorkItems()