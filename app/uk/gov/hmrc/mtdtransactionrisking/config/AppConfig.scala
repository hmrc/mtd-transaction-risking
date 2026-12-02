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

package uk.gov.hmrc.mtdtransactionrisking.config

import play.api.{Configuration, Logging}
import uk.gov.hmrc.mtdtransactionrisking.v1.models.auth.{InteractionCredentials, RdsCredentials}
import uk.gov.hmrc.play.bootstrap.config.ServicesConfig

import javax.inject.{Inject, Singleton}
import scala.concurrent.duration.FiniteDuration

trait AppConfig:

  def appName: String

  // API config
  def featureSwitch: Option[Configuration]
  def apiGatewayContext: String
  def apiStatus(version: String): String
  def endpointsEnabled(version: String): Boolean
  def externalTestStubsEnabled: Boolean

  // feedback stub
  def feedbackStubBaseUrl: String
  def feedbackEnvironmentHeaders: Option[Seq[String]]

  // vat-api validation
  def vatApiBaseUrl: String

  // insights-proxy
  def insightsProxyServiceBaseUrl: String

  // acknowledge stub, used in external test
  def acknowledgeStubBaseUrl: String
  def acknowledgeEnvironmentHeaders: Option[Seq[String]]

  // RDS report generation
  def rdsSubmitUrl: String
  def rdsAcknowledgeUrl: String
  def rdsAuthRequired: Boolean
  def rdsAuthUrl: String
  def rdsCredentials: RdsCredentials
  def rdsLogPayloads: Boolean
  def nrsLogPayloads: Boolean


  // RSD interaction datastore
  def interactionsBaseUrl: String
  def interactionCredentials: InteractionCredentials
  def rsdRetryInitialDelay: FiniteDuration
  def rsdRetryInterval: FiniteDuration
  def rsdRetryBatchSize: Int
  def rsdRetryInProgressRetryAfter: FiniteDuration
  def rsdRetryMaxRetries: Int
  def rsdRetryInitialBackoff: FiniteDuration
  def rsdRetryBackoffMultiplier: Double
  def rsdRetryMaxBackoff: FiniteDuration
  def rsdRetryRetention: FiniteDuration

  // NRS
  def nrsSubmissionUrl: String
  def nrsApiKey: String
  def nrsRetryInitialDelay: FiniteDuration
  def nrsRetryInterval: FiniteDuration
  def nrsRetryBatchSize: Int
  def nrsRetryInProgressRetryAfter: FiniteDuration
  def nrsRetryMaxRetries: Int
  def nrsRetryInitialBackoff: FiniteDuration
  def nrsRetryBackoffMultiplier: Double
  def nrsRetryMaxBackoff: FiniteDuration
  def nrsRetryJitterFactor: Double
  def nrsRetryRetention: FiniteDuration

@Singleton
class AppConfigImpl @Inject() (config: ServicesConfig, configuration: Configuration) extends AppConfig, Logging:

  val appName: String = config.getString("appName")

  def featureSwitch: Option[Configuration] = configuration.getOptional[Configuration]("feature-switch")
  val apiGatewayContext: String = config.getString("api.gateway.context")
  def apiStatus(version: String): String = configuration.getOptional[String](s"api.$version.status").getOrElse("ALPHA")
  def endpointsEnabled(version: String): Boolean = configuration.getOptional[Boolean](s"api.$version.endpointsEnabled").getOrElse(false)
  
  private val vatApiConfig = configuration.get[Configuration]("microservice.services.vat-api")
  val vatApiBaseUrl: String = config.baseUrl("vat-api") + vatApiConfig.get[String]("submit-url")

  private val insightsProxyConfig = configuration.get[Configuration]("microservice.services.insights-proxy")
  val insightsProxyServiceBaseUrl: String = config.baseUrl("insights-proxy") + insightsProxyConfig.get[String]("submit-url")

  // External Test stubs
  val externalTestStubsEnabled: Boolean = FeatureSwitch(featureSwitch).isEnabled(ExternalTestStubsFeature)

  lazy val feedbackStubBaseUrl: String =
    config.baseUrl("feedback-stub") + configuration.get[String]("microservice.services.feedback-stub.submit-url")

  val feedbackEnvironmentHeaders: Option[Seq[String]] =
    configuration.getOptional[Seq[String]]("microservice.services.feedback-stub.environmentHeaders")

  lazy val acknowledgeStubBaseUrl: String =
    config.baseUrl("acknowledge-stub") + configuration.get[String]("microservice.services.acknowledge-stub.submit-url")

  val acknowledgeEnvironmentHeaders: Option[Seq[String]] =
    configuration.getOptional[Seq[String]]("microservice.services.acknowledge-stub.environmentHeaders")

  if externalTestStubsEnabled then
    logger.warn("External Test stubs are ENABLED: feedback and acknowledge return stubbed responses")
    feedbackStubBaseUrl
    acknowledgeStubBaseUrl

  private val rdsConfig = configuration.get[Configuration]("microservice.services.rds")

  val rdsSubmitUrl: String = config.baseUrl("rds") + rdsConfig.get[String]("submit-url")
  val rdsAcknowledgeUrl: String = config.baseUrl("rds") + rdsConfig.get[String]("acknowledge-url")
  val rdsAuthRequired: Boolean = rdsConfig.get[Boolean]("RdsAuthRequired")

  val rdsAuthUrl: String = config.baseUrl("rds.sas") + rdsConfig.get[String]("sas.auth-url")

  val rdsCredentials: RdsCredentials = RdsCredentials(
    clientId = rdsConfig.get[String]("sas.clientId"),
    clientSecret = rdsConfig.get[String]("sas.clientSecret")
  )
  val rdsLogPayloads: Boolean =
    configuration.getOptional[Boolean]("microservice.services.rds.logPayloads").getOrElse(false)

  def nrsLogPayloads: Boolean =
    configuration.getOptional[Boolean]("microservice.services.nrs-orchestrator.logPayloads").getOrElse(false)

  private val interactionsConfig = configuration.get[Configuration]("microservice.services.interactions-datastore")
  val interactionsBaseUrl: String = config.baseUrl("interactions-datastore") + interactionsConfig.get[String]("submit-url")
  val interactionCredentials: InteractionCredentials = InteractionCredentials(
    clientId = interactionsConfig.get[String]("clientId"),
    clientSecret = interactionsConfig.get[String]("clientSecret")
  )

  private val rsdRetryEnabled = FeatureSwitch(featureSwitch).isEnabled(RsdRetryFeature)

  if rsdRetryEnabled &&
    configuration
      .getOptional[String]("rsd-retry.crypto.key")
      .forall(_.trim.isEmpty)
  then throw new IllegalStateException("RSD retry encryption key rsd-retry.crypto.key is not configured")

  def rsdRetryInitialDelay: FiniteDuration =
    configuration.get[FiniteDuration]("rsd-retry.initial-delay")

  def rsdRetryInterval: FiniteDuration =
    configuration.get[FiniteDuration]("rsd-retry.interval")

  def rsdRetryBatchSize: Int =
    configuration.get[Int]("rsd-retry.batch-size")

  def rsdRetryInProgressRetryAfter: FiniteDuration =
    configuration.get[FiniteDuration]("rsd-retry.in-progress-retry-after")

  def rsdRetryMaxRetries: Int =
    configuration.get[Int]("rsd-retry.max-retries")

  def rsdRetryInitialBackoff: FiniteDuration =
    configuration.get[FiniteDuration]("rsd-retry.initial-backoff")

  def rsdRetryBackoffMultiplier: Double =
    configuration.get[Double]("rsd-retry.backoff-multiplier")

  def rsdRetryMaxBackoff: FiniteDuration =
    configuration.get[FiniteDuration]("rsd-retry.max-backoff")

  def rsdRetryRetention: FiniteDuration =
    configuration.get[FiniteDuration]("rsd-retry.retention")

  private val nrsConfig = configuration.get[Configuration]("microservice.services.nrs-orchestrator")
  private val nrsSubmissionEnabled = FeatureSwitch(featureSwitch).isEnabled(NrsSubmissionFeature)
  private val nrsRetryEnabled = FeatureSwitch(featureSwitch).isEnabled(NrsRetryFeature)

  if (nrsSubmissionEnabled || nrsRetryEnabled) &&
    configuration.getOptional[String]("nrs-retry.crypto.key").forall(_.trim.isEmpty)
  then throw new IllegalStateException("NRS is enabled but nrs-retry.crypto.key is not configured")

  val nrsSubmissionUrl: String = config.baseUrl("nrs-orchestrator") + nrsConfig.get[String]("submission-url")
  val nrsApiKey: String =
    if nrsSubmissionEnabled then
      nrsConfig
        .getOptional[String]("api-key")
        .filter(_.trim.nonEmpty)
        .getOrElse(
          throw new IllegalStateException(
            "NRS is enabled but microservice.services.nrs-orchestrator.api-key is not configured"
          )
        )
    else ""

  def nrsRetryInitialDelay: FiniteDuration =
    configuration.get[FiniteDuration]("nrs-retry.initial-delay")

  def nrsRetryInterval: FiniteDuration =
    configuration.get[FiniteDuration]("nrs-retry.interval")

  def nrsRetryBatchSize: Int =
    configuration.get[Int]("nrs-retry.batch-size")

  def nrsRetryInProgressRetryAfter: FiniteDuration =
    configuration.get[FiniteDuration]("nrs-retry.in-progress-retry-after")

  def nrsRetryMaxRetries: Int =
    configuration.get[Int]("nrs-retry.max-retries")

  def nrsRetryInitialBackoff: FiniteDuration =
    configuration.get[FiniteDuration]("nrs-retry.initial-backoff")

  def nrsRetryBackoffMultiplier: Double =
    configuration.get[Double]("nrs-retry.backoff-multiplier")

  def nrsRetryMaxBackoff: FiniteDuration =
    configuration.get[FiniteDuration]("nrs-retry.max-backoff")

  def nrsRetryJitterFactor: Double =
    configuration.get[Double]("nrs-retry.jitter-factor")

  def nrsRetryRetention: FiniteDuration =
    configuration.get[FiniteDuration]("nrs-retry.retention")
