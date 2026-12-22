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

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.core.WireMockConfiguration
import org.scalatestplus.play.guice.GuiceOneAppPerSuite
import play.api.Application
import play.api.http.{HeaderNames, MimeTypes, Status}
import play.api.inject.guice.GuiceApplicationBuilder
import uk.gov.hmrc.http.HeaderCarrier
import uk.gov.hmrc.mtdtransactionrisking.utils.IdGenerator.CorrelationId

import scala.concurrent.ExecutionContext

trait ConnectorSpec extends UnitSpec, GuiceOneAppPerSuite, Status, MimeTypes, HeaderNames:

  implicit val ec: ExecutionContext = scala.concurrent.ExecutionContext.global

  implicit val correlationId: CorrelationId = CorrelationId("test-correlation-id")

  implicit val headerCarrier: HeaderCarrier = HeaderCarrier()

  implicit val wireMockServer: WireMockServer =
    new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort())

  override def fakeApplication(): Application =
    GuiceApplicationBuilder()
      .configure("play.ws.timeout.request" -> "1 second")
      .build()
