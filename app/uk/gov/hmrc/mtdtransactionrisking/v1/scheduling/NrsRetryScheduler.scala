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

import org.apache.pekko.actor.{Actor, ActorRef, ActorSystem, Props, Status}
import org.apache.pekko.pattern.pipe
import play.api.inject.ApplicationLifecycle
import uk.gov.hmrc.mtdtransactionrisking.config.{AppConfig, FeatureSwitch, NrsRetryFeature}
import uk.gov.hmrc.mtdtransactionrisking.utils.Logging
import uk.gov.hmrc.mtdtransactionrisking.v1.services.NrsService

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

@Singleton
class NrsRetryScheduler @Inject() (
    actorSystem: ActorSystem,
    lifecycle: ApplicationLifecycle,
    appConfig: AppConfig,
    nrsService: NrsService
) extends Logging:

  private val enabled = FeatureSwitch(appConfig.featureSwitch).isEnabled(NrsRetryFeature)

  private given ExecutionContext = actorSystem.dispatcher

  if !enabled then logger.info("[NrsRetryScheduler] disabled")
  else
    val initialDelay = appConfig.nrsRetryInitialDelay
    val interval = appConfig.nrsRetryInterval

    val worker: ActorRef = actorSystem.actorOf(Props(new NrsRetryWorker(nrsService)), "nrs-retry-worker")

    val schedule = actorSystem.scheduler.scheduleWithFixedDelay(initialDelay, interval, worker, NrsRetryWorker.RunRetries)

    logger.info(s"[NrsRetryScheduler] enabled with initial delay=$initialDelay and interval=$interval")

    lifecycle.addStopHook { () =>
      schedule.cancel()
      actorSystem.stop(worker)
      Future.unit
    }

object NrsRetryWorker:
  case object RunRetries
  private case object RunFinished

class NrsRetryWorker(nrsService: NrsService) extends Actor with Logging:
  import NrsRetryWorker.*

  def receive: Receive = idle

  private given ExecutionContext = context.dispatcher

  private def idle: Receive =
    case RunRetries => context.become(running)

      // Future.delegate turns an exception thrown before the Future exists into a failed Future
      Future
        .delegate(nrsService.processDueWorkItems())
        .recover { case NonFatal(error) =>
          logger.error("[NrsRetryWorker] NRS retry run failed", error)
        }
        .map(_ => RunFinished)
        .pipeTo(self)

  // A run is in progress
  private def running: Receive =
    case RunRetries =>
      logger.info("[NrsRetryWorker] previous run still in progress therefore skipping this tick")

    case RunFinished =>
      context.become(idle)

    // A fatal error from the run 
    case Status.Failure(error) =>
      logger.error("[NrsRetryWorker] NRS retry run ended unexpectedly", error)
      context.become(idle)
