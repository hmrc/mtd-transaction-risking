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

package uk.gov.hmrc.mtdtransactionrisking.support

import org.scalamock.handlers.CallHandler
import org.scalamock.scalatest.MockFactory
import org.scalatest.TestSuite
import play.api.Configuration
import uk.gov.hmrc.mtdtransactionrisking.config.AppConfig
import uk.gov.hmrc.mtdtransactionrisking.v1.models.auth.{InteractionCredentials, RdsCredentials}

import scala.concurrent.duration.FiniteDuration

trait MockAppConfig extends MockFactory:
  this: TestSuite =>

  val mockAppConfig: AppConfig = mock[AppConfig]

  object MockedAppConfig:

    def appName: CallHandler[String] =
      (() => mockAppConfig.appName).expects()

    def featureSwitch: CallHandler[Option[Configuration]] =
      (() => mockAppConfig.featureSwitch).expects()

    def apiGatewayContext: CallHandler[String] =
      (() => mockAppConfig.apiGatewayContext).expects()

    def apiStatus(version: String): CallHandler[String] =
      (mockAppConfig.apiStatus(_: String)).expects(version)

    def endpointsEnabled(version: String): CallHandler[Boolean] =
      (mockAppConfig.endpointsEnabled(_: String)).expects(version)

    def externalTestStubsEnabled: CallHandler[Boolean] =
      (() => mockAppConfig.externalTestStubsEnabled).expects()

    def feedbackStubBaseUrl: CallHandler[String] =
      (() => mockAppConfig.feedbackStubBaseUrl).expects()

    def feedbackEnvironmentHeaders: CallHandler[Option[Seq[String]]] =
      (() => mockAppConfig.feedbackEnvironmentHeaders).expects()

    def vatApiBaseUrl: CallHandler[String] =
      (() => mockAppConfig.vatApiBaseUrl).expects()

    def insightsProxyServiceBaseUrl: CallHandler[String] =
      (() => mockAppConfig.insightsProxyServiceBaseUrl).expects()

    def acknowledgeStubBaseUrl: CallHandler[String] =
      (() => mockAppConfig.acknowledgeStubBaseUrl).expects()

    def acknowledgeEnvironmentHeaders: CallHandler[Option[Seq[String]]] =
      (() => mockAppConfig.acknowledgeEnvironmentHeaders).expects()

    def rdsSubmitUrl: CallHandler[String] =
      (() => mockAppConfig.rdsSubmitUrl).expects()

    def rdsAcknowledgeUrl: CallHandler[String] =
      (() => mockAppConfig.rdsAcknowledgeUrl).expects()

    def rdsAuthRequired: CallHandler[Boolean] =
      (() => mockAppConfig.rdsAuthRequired).expects()

    def rdsAuthUrl: CallHandler[String] =
      (() => mockAppConfig.rdsAuthUrl).expects()

    def rdsCredentials: CallHandler[RdsCredentials] =
      (() => mockAppConfig.rdsCredentials).expects()

    def rdsLogPayloads: CallHandler[Boolean] =
      (() => mockAppConfig.rdsLogPayloads).expects()

    def nrsLogPayloads: CallHandler[Boolean] =
      (() => mockAppConfig.nrsLogPayloads).expects()

    def interactionsBaseUrl: CallHandler[String] =
      (() => mockAppConfig.interactionsBaseUrl).expects()

    def interactionCredentials: CallHandler[InteractionCredentials] =
      (() => mockAppConfig.interactionCredentials).expects()

    def rsdRetryInitialDelay: CallHandler[FiniteDuration] =
      (() => mockAppConfig.rsdRetryInitialDelay).expects()

    def rsdRetryInterval: CallHandler[FiniteDuration] =
      (() => mockAppConfig.rsdRetryInterval).expects()

    def rsdRetryBatchSize: CallHandler[Int] =
      (() => mockAppConfig.rsdRetryBatchSize).expects()

    def rsdRetryInProgressRetryAfter: CallHandler[FiniteDuration] =
      (() => mockAppConfig.rsdRetryInProgressRetryAfter).expects()

    def rsdRetryMaxRetries: CallHandler[Int] =
      (() => mockAppConfig.rsdRetryMaxRetries).expects()

    def rsdRetryInitialBackoff: CallHandler[FiniteDuration] =
      (() => mockAppConfig.rsdRetryInitialBackoff).expects()

    def rsdRetryBackoffMultiplier: CallHandler[Double] =
      (() => mockAppConfig.rsdRetryBackoffMultiplier).expects()

    def rsdRetryMaxBackoff: CallHandler[FiniteDuration] =
      (() => mockAppConfig.rsdRetryMaxBackoff).expects()

    def rsdRetryRetention: CallHandler[FiniteDuration] =
      (() => mockAppConfig.rsdRetryRetention).expects()

    def nrsSubmissionUrl: CallHandler[String] =
      (() => mockAppConfig.nrsSubmissionUrl).expects()

    def nrsApiKey: CallHandler[String] =
      (() => mockAppConfig.nrsApiKey).expects()

    def nrsRetryInitialDelay: CallHandler[FiniteDuration] =
      (() => mockAppConfig.nrsRetryInitialDelay).expects()

    def nrsRetryInterval: CallHandler[FiniteDuration] =
      (() => mockAppConfig.nrsRetryInterval).expects()

    def nrsRetryBatchSize: CallHandler[Int] =
      (() => mockAppConfig.nrsRetryBatchSize).expects()

    def nrsRetryInProgressRetryAfter: CallHandler[FiniteDuration] =
      (() => mockAppConfig.nrsRetryInProgressRetryAfter).expects()

    def nrsRetryMaxRetries: CallHandler[Int] =
      (() => mockAppConfig.nrsRetryMaxRetries).expects()

    def nrsRetryInitialBackoff: CallHandler[FiniteDuration] =
      (() => mockAppConfig.nrsRetryInitialBackoff).expects()

    def nrsRetryBackoffMultiplier: CallHandler[Double] =
      (() => mockAppConfig.nrsRetryBackoffMultiplier).expects()

    def nrsRetryMaxBackoff: CallHandler[FiniteDuration] =
      (() => mockAppConfig.nrsRetryMaxBackoff).expects()

    def nrsRetryJitterFactor: CallHandler[Double] =
      (() => mockAppConfig.nrsRetryJitterFactor).expects()

    def nrsRetryRetention: CallHandler[FiniteDuration] =
      (() => mockAppConfig.nrsRetryRetention).expects()
