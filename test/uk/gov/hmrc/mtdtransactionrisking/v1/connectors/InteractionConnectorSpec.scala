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

package uk.gov.hmrc.mtdtransactionrisking.v1.connectors

import com.github.tomakehurst.wiremock.client.WireMock.*
import com.github.tomakehurst.wiremock.http.Fault
import com.github.tomakehurst.wiremock.stubbing.StubMapping
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import play.api.http.Status.*
import play.api.libs.json.Json
import play.api.test.Injecting
import uk.gov.hmrc.http.client.HttpClientV2
import uk.gov.hmrc.mtdtransactionrisking.support.{ConnectorSpec, MockAppConfig}
import uk.gov.hmrc.mtdtransactionrisking.utils.IdGenerator.CorrelationId
import uk.gov.hmrc.mtdtransactionrisking.v1.models.auth.InteractionCredentials
import uk.gov.hmrc.mtdtransactionrisking.v1.models.request.SubmissionResult.*
import uk.gov.hmrc.mtdtransactionrisking.v1.models.request.{Interaction, InteractionMetadata, InteractionPayload, SubmissionResult}

import java.nio.charset.StandardCharsets.UTF_8
import java.util.Base64
import javax.net.ssl.SSLException
import scala.concurrent.Future

class InteractionConnectorSpec extends ConnectorSpec with BeforeAndAfterAll with BeforeAndAfterEach with Injecting with MockAppConfig:

  private val storePath = "/rsd/receive-and-store"
  private val urlPattern = urlPathMatching(storePath)

  private val clientId = "stub-client-id"
  private val clientSecret = "stub-client-secret"
  private val correlationId = CorrelationId("bd6c0972-34e7-11f1-9715-f35b3eb40b52")

  private val expectedBasicAuth =
    "Basic " + Base64.getEncoder.encodeToString(s"$clientId:$clientSecret".getBytes(UTF_8))

  private val interaction =
    Interaction(
      serviceRegime = "vat-assist",
      eventName = "generate-report",
      feedbackId = "f2fb30e5-4ab6-4a29-b3c1-c00000000001",
      eventTimestamp = "2026-08-13T09:00:00Z",
      metadata = Seq(
        InteractionMetadata(
          vrn = "123456789",
          start = Some("2026-01-01"),
          end = Some("2026-03-31"),
          additionalProperties = Json.obj("periodKey" -> "AB12")
        )
      ),
      payload = InteractionPayload(
        reportId = "f2fb30e5-4ab6-4a29-b3c1-c00000000001",
        messages = Some(Seq.empty)
      )
    )

  private val interactionBody = Json.toJson(interaction)

  override protected def beforeAll(): Unit =
    super.beforeAll()
    wireMockServer.start()

  override protected def beforeEach(): Unit =
    super.beforeEach()
    wireMockServer.resetAll()

  override protected def afterAll(): Unit =
    try wireMockServer.stop()
    finally super.afterAll()

  private trait Test:
    MockedAppConfig.interactionsBaseUrl
      .returns(s"http://localhost:${wireMockServer.port()}$storePath")
      .anyNumberOfTimes()

    MockedAppConfig.interactionCredentials
      .returns(InteractionCredentials(clientId = clientId, clientSecret = clientSecret))
      .anyNumberOfTimes()

    private val httpClient: HttpClientV2 = app.injector.instanceOf[HttpClientV2]

    private val connector = new InteractionConnector(httpClient = httpClient, appConfig = mockAppConfig)

    def store(): Future[SubmissionResult] =
      connector.store(
        body = interactionBody,
        feedbackId = interaction.feedbackId,
        eventName = interaction.eventName,
        correlationId = correlationId
      )

    def stubStore(status: Int): StubMapping =
      wireMockServer.stubFor(post(urlPattern).willReturn(aResponse().withStatus(status)))

    def stubConnectionReset(): StubMapping =
      wireMockServer.stubFor(post(urlPattern).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)))

    def stubSlowResponse(delayMillis: Int): StubMapping =
      wireMockServer.stubFor(post(urlPattern).willReturn(aResponse().withStatus(NO_CONTENT).withFixedDelay(delayMillis)))

  "InteractionConnector.store" should:

    "return Success when RSD returns NO_CONTENT" in new Test:
      stubStore(NO_CONTENT)

      await(store()) shouldBe Success

    Seq(
      NOT_FOUND,
      INTERNAL_SERVER_ERROR,
      TOO_MANY_REQUESTS,
      BAD_GATEWAY,
      REQUEST_TIMEOUT,
      SERVICE_UNAVAILABLE,
      GATEWAY_TIMEOUT,
      NETWORK_AUTHENTICATION_REQUIRED
    ).foreach { status =>
      s"return RetryableFailure when RSD returns $status" in new Test:
        stubStore(status)

        await(store()) shouldBe RetryableFailure
    }

    Seq(
      BAD_REQUEST,
      UNAUTHORIZED,
      FORBIDDEN,
      CONFLICT,
      UNPROCESSABLE_ENTITY,
    ).foreach { status =>
      s"return PermanentFailure when RSD returns $status" in new Test:
        stubStore(status)

        await(store()) shouldBe PermanentFailure
    }

    "return RetryableFailure on a transient connection reset" in new Test:
      stubConnectionReset()

      await(store()) shouldBe RetryableFailure

    "return RetryableFailure when the request times out" in new Test:
      stubSlowResponse(delayMillis = 2000)

      await(store()) shouldBe RetryableFailure

    "send the existing Basic authentication credentials" in new Test:
      stubStore(NO_CONTENT)

      await(store()) shouldBe Success

      wireMockServer.verify(
        postRequestedFor(urlPattern).withHeader("Authorization", equalTo(expectedBasicAuth))
      )

    "send the supplied CorrelationId header unchanged" in new Test:
      stubStore(NO_CONTENT)

      await(store()) shouldBe Success

      wireMockServer.verify(
        postRequestedFor(urlPattern).withHeader("CorrelationId", equalTo(correlationId.value))
      )

    "send JSON content type and accept any response type" in new Test:
      stubStore(NO_CONTENT)

      await(store()) shouldBe Success

      wireMockServer.verify(
        postRequestedFor(urlPattern)
          .withHeader("Content-Type", containing("application/json"))
          .withHeader("Accept", equalTo("*/*"))
      )

    "send the original interaction JSON as the request body" in new Test:
      stubStore(NO_CONTENT)

      await(store()) shouldBe Success

      wireMockServer.verify(
        postRequestedFor(urlPattern).withRequestBody(equalToJson(Json.stringify(interactionBody), true, false))
      )

    "reuse the supplied CorrelationId and body on repeated delivery attempts" in new Test:
      stubStore(SERVICE_UNAVAILABLE)

      await(store()) shouldBe RetryableFailure
      await(store()) shouldBe RetryableFailure

      wireMockServer.verify(
        2,
        postRequestedFor(urlPattern)
          .withHeader("CorrelationId", equalTo(correlationId.value))
          .withRequestBody(equalToJson(Json.stringify(interactionBody)))
      )

  "InteractionConnector.containsSslFailure" should:

    "recognise a nested SSL/TLS failure" in:
      InteractionConnector.containsSslFailure(
        new RuntimeException(new SSLException("certificate validation failed"))
      ) shouldBe true

    "return false for a non-SSL failure" in:
      InteractionConnector.containsSslFailure(
        new IllegalStateException("unexpected connector failure")
      ) shouldBe false
