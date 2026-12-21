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

import org.bson.types.ObjectId
import org.mongodb.scala.model.{Filters, Updates}
import uk.gov.hmrc.mongo.workitem.{ProcessingStatus, WorkItemRepository}
import uk.gov.hmrc.mtdtransactionrisking.config.AppConfig
import uk.gov.hmrc.mtdtransactionrisking.utils.Logging
import uk.gov.hmrc.mtdtransactionrisking.v1.repositories.{NrsSubmissionWorkItemStore, RsdInteractionWorkItemStore}

import javax.inject.{Inject, Provider, Singleton}
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

// Puts a permanently failed item back in the queue with its failure count reset
trait PermanentlyFailedRequeue[T]:
  self: WorkItemRepository[T] =>

  def requeuePermanentlyFailed(id: ObjectId): Future[Boolean] =
    val permanentlyFailedItem = Filters.and(
      Filters.equal(workItemFields.id, id),
      Filters.equal(workItemFields.status, ProcessingStatus.PermanentlyFailed.name)
    )

    val requeuedAt = now()

    val backToQueue = Updates.combine(
      Updates.set(workItemFields.status, ProcessingStatus.ToDo.name),
      Updates.set(workItemFields.availableAt, requeuedAt),
      Updates.set(workItemFields.updatedAt, requeuedAt),
      Updates.set(workItemFields.failureCount, 0)
    )

    collection
      .updateOne(permanentlyFailedItem, backToQueue)
      .toFuture()
      .map(_.getModifiedCount == 1)

  private given ExecutionContext = ExecutionContext.parasitic

object ReplayFailedWorkItems:
  private val prefix = "[ReplayFailedWorkItems]"

@Singleton
class ReplayFailedWorkItems @Inject() (
    appConfig: AppConfig,
    nrsStore: Provider[NrsSubmissionWorkItemStore],
    rsdStore: Provider[RsdInteractionWorkItemStore]
)(using ec: ExecutionContext)
    extends Logging:

  import ReplayFailedWorkItems.prefix

  val completed: Future[Unit] =
    Future.sequence(Seq(safely("NRS")(requeueNrs()), safely("RSD")(requeueRsd()))).map(_ => ())

  def requeueNrs(): Future[Unit] =
    requeueAll("NRS", appConfig.nrsRequeueIds, id => nrsStore.get().requeuePermanentlyFailed(id))

  def requeueRsd(): Future[Unit] =
    requeueAll("RSD", appConfig.rsdRequeueIds, id => rsdStore.get().requeuePermanentlyFailed(id))

  private def requeueAll(name: String, rawIds: Seq[String], requeue: ObjectId => Future[Boolean]): Future[Unit] =
    if rawIds.isEmpty then Future.unit
    else
      logger.warn(s"$prefix requeueing ${rawIds.size} $name work item(s)")
      Future.traverse(rawIds)(rawId => requeueOne(name, rawId.trim, requeue)).map(_ => ())

  private def requeueOne(name: String, rawId: String, requeue: ObjectId => Future[Boolean]): Future[Unit] =
    if !ObjectId.isValid(rawId) then
      logger.error(s"$prefix '$rawId' is not a valid $name work item id - skipped")
      Future.unit
    else
      val id = new ObjectId(rawId)
      Future
        .delegate(requeue(id))
        .map {
          case true  => logger.warn(s"$prefix requeued $name work item $id")
          case false => logger.warn(s"$prefix $name work item $id not requeued: not found, or not permanently failed")
        }
        .recover { case NonFatal(error) =>
          logger.error(s"$prefix failed to requeue $name work item $id", error)
        }

  private def safely(name: String)(replay: => Future[Unit]): Future[Unit] =
    Future
      .delegate(replay)
      .recover { case NonFatal(error) =>
        logger.error(s"$prefix $name replay failed check the $name requeue-on-startup.ids config", error)
      }
