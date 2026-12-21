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
import uk.gov.hmrc.mtdtransactionrisking.config.{AppConfig, FeatureSwitch, RsdRetryFeature}
import uk.gov.hmrc.mtdtransactionrisking.utils.Logging
import uk.gov.hmrc.mtdtransactionrisking.v1.services.InteractionService

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

@Singleton
class RsdRetryScheduler @Inject() (
    actorSystem: ActorSystem,
    lifecycle: ApplicationLifecycle,
    appConfig: AppConfig,
    interactionService: InteractionService
) extends Logging:

  private val enabled = FeatureSwitch(appConfig.featureSwitch).isEnabled(RsdRetryFeature)

  private given ExecutionContext = actorSystem.dispatcher

  if !enabled then logger.info("[RsdRetryScheduler] disabled")
  else
    val initialDelay = appConfig.rsdRetryInitialDelay
    val interval = appConfig.rsdRetryInterval

    val worker: ActorRef = actorSystem.actorOf(Props(new RsdRetryWorker(interactionService)), "rsd-retry-worker")

    val schedule = actorSystem.scheduler.scheduleWithFixedDelay(initialDelay, interval, worker, RsdRetryWorker.RunRetries)

    logger.info(s"[RsdRetryScheduler] enabled with initial delay=$initialDelay and interval=$interval")

    lifecycle.addStopHook { () =>
      schedule.cancel()
      actorSystem.stop(worker)
      Future.unit
    }

object RsdRetryWorker:
  case object RunRetries
  private case object RunFinished

class RsdRetryWorker(interactionService: InteractionService) extends Actor with Logging:
  import RsdRetryWorker.*

  def receive: Receive = idle

  private given ExecutionContext = context.dispatcher

  private def idle: Receive =
    case RunRetries =>
      context.become(running)

      // Future.delegate turns an exception thrown before the Future exists into a failed Future
      Future
        .delegate(interactionService.processDueWorkItems())
        .recover { case NonFatal(error) =>
          logger.error("[RsdRetryWorker] RSD retry run failed", error)
        }
        .map(_ => RunFinished)
        .pipeTo(self)

  // A run is in progress
  private def running: Receive =
    case RunRetries =>
      logger.info("[RsdRetryWorker] previous run still in progress - skipping this tick")

    case RunFinished =>
      context.become(idle)

    // A fatal error from the run
    case Status.Failure(error) =>
      logger.error("[RsdRetryWorker] RSD retry run ended unexpectedly", error)
      context.become(idle)
