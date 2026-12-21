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
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import play.api.Logger
import play.api.libs.json.Json
import uk.gov.hmrc.http.client.HttpClientV2
import uk.gov.hmrc.mtdtransactionrisking.support.{ConnectorSpec, MockAppConfig}
import uk.gov.hmrc.mtdtransactionrisking.utils.IdGenerator.CorrelationId
import uk.gov.hmrc.mtdtransactionrisking.v1.models.request.SubmissionResult
import uk.gov.hmrc.mtdtransactionrisking.v1.models.request.nrs.{Metadata, NrsSubmission, SearchKeys}
import uk.gov.hmrc.play.bootstrap.tools.LogCapturing

import java.io.IOException
import java.util.concurrent.TimeoutException

class NrsConnectorSpec extends ConnectorSpec with MockAppConfig with LogCapturing with BeforeAndAfterAll with BeforeAndAfterEach:

  private val path =
    "/nrs-orchestrator/submission"

  private val apiKey =
    "nrs-test-api-key"

  private val correlationId =
    CorrelationId("bd6c0972-34e7-11f1-9715-f35b3eb40b52")

  private val submission =
    NrsSubmission(
      payload = "eyJwZXJpb2RLZXkiOiJBQjEyIn0=",
      metadata = Metadata(
        businessId = "vata",
        notableEvent = "vata-request-feedback",
        payloadContentType = "application/json",
        payloadSha256Checksum = "checksum",
        userSubmissionTimestamp = "2026-09-24T10:15:30Z",
        identityData = Json.obj(
          "internalId" -> "internal-id"
        ),
        userAuthToken = "Bearer vendor-token",
        headerData = Json.obj(
          "Accept" -> "application/vnd.hmrc.1.0+json"
        ),
        searchKeys = SearchKeys(
          vrn = "123456789",
          reportId = "a1e8057e-fbbc-47a8-a8b4-78d9f015c253"
        )
      )
    )

  override protected def beforeAll(): Unit =
    super.beforeAll()
    wireMockServer.start()

  override protected def afterAll(): Unit =
    try wireMockServer.stop()
    finally super.afterAll()

  override protected def beforeEach(): Unit =
    super.beforeEach()
    wireMockServer.resetAll()

  private trait Test:
    val httpClient: HttpClientV2 =
      app.injector.instanceOf[HttpClientV2]

    MockedAppConfig.nrsSubmissionUrl
      .returns(s"http://localhost:${wireMockServer.port()}$path")
      .anyNumberOfTimes()

    MockedAppConfig.nrsApiKey
      .returns(apiKey)
      .anyNumberOfTimes()

    MockedAppConfig.nrsLogPayloads
      .returns(logPayloads)
      .anyNumberOfTimes()
    val connector =
      new NrsConnector(
        httpClient = httpClient,
        appConfig = mockAppConfig
      )

    def logPayloads: Boolean = false

    def stubAccepted(): Unit =
      wireMockServer.stubFor(
        post(urlPathEqualTo(path))
          .willReturn(aResponse().withStatus(202).withBody("""{"nrSubmissionId":"9b13a911-8f41-4626-9182-89ee1de098c8"}"""))
      )

    def logMessages(events: List[ch.qos.logback.classic.spi.ILoggingEvent]): List[String] =
      events.map(_.getFormattedMessage)

  "NrsConnector.submit" should:

    "send the supplied correlation ID unchanged and accept HTTP 202" in new Test:
      val submissionJson: String =
        Json.stringify(
          Json.toJson(submission)
        )

      wireMockServer.stubFor(
        post(urlPathEqualTo(path))
          .withHeader(
            "X-API-Key",
            equalTo(apiKey)
          )
          .withHeader(
            "X-Correlation-Id",
            equalTo(correlationId.value)
          )
          .withHeader(
            "Content-Type",
            containing("application/json")
          )
          .withRequestBody(
            equalToJson(submissionJson)
          )
          .willReturn(
            aResponse()
              .withStatus(202)
          )
      )

      await(
        connector.submit(submission, correlationId)
      ) shouldBe SubmissionResult.Success

      wireMockServer.verify(
        postRequestedFor(urlPathEqualTo(path))
          .withHeader(
            "X-API-Key",
            equalTo(apiKey)
          )
          .withHeader(
            "X-Correlation-Id",
            equalTo(correlationId.value)
          )
          .withHeader(
            "Content-Type",
            containing("application/json")
          )
          .withRequestBody(
            equalToJson(submissionJson)
          )
      )

    "log the submission as evidence with the token masked when logging is on" in new Test:
      override def logPayloads: Boolean = true

      stubAccepted()

      withCaptureOfLoggingFrom(Logger(classOf[NrsConnector])) { events =>
        await(connector.submit(submission, correlationId)) shouldBe SubmissionResult.Success

        val evidence = logMessages(events).filter(_.contains("NRS submission evidence for vata-request-feedback"))

        evidence should have size 1
        evidence.head should include("nrsSubmissionId=9b13a911-8f41-4626-9182-89ee1de098c8")
        evidence.head should include(submission.payload)
        evidence.head should include("<masked>")
      }

    "not log the user bearer token" in new Test:
      override def logPayloads: Boolean = true

      stubAccepted()

      withCaptureOfLoggingFrom(Logger(classOf[NrsConnector])) { events =>
        await(connector.submit(submission, correlationId)) shouldBe SubmissionResult.Success

        logMessages(events).foreach(_ should not include "vendor-token")
      }

    "not log the submission when evidence logging is off" in new Test:
      stubAccepted()

      withCaptureOfLoggingFrom(Logger(classOf[NrsConnector])) { events =>
        await(connector.submit(submission, correlationId)) shouldBe SubmissionResult.Success

        logMessages(events).exists(_.contains("NRS submission evidence")) shouldBe false
      }

    "classify HTTP 429 as retryable" in new Test:
      wireMockServer.stubFor(
        post(urlPathEqualTo(path))
          .willReturn(
            aResponse()
              .withStatus(429)
          )
      )

      await(
        connector.submit(submission, correlationId)
      ) shouldBe SubmissionResult.RetryableFailure

    "return RetryableFailure when the request times out" in new Test:
      wireMockServer.stubFor(
        post(urlPathEqualTo(path))
          .willReturn(aResponse().withStatus(ACCEPTED).withFixedDelay(2000))
      )
      await(
        connector.submit(submission, correlationId)
      ) shouldBe SubmissionResult.RetryableFailure

    Seq(500, 503, 599).foreach { status =>
      s"classify HTTP $status as retryable" in new Test:
        wireMockServer.stubFor(
          post(urlPathEqualTo(path))
            .willReturn(
              aResponse()
                .withStatus(status)
            )
        )

        await(
          connector.submit(submission, correlationId)
        ) shouldBe SubmissionResult.RetryableFailure
    }

    "classify HTTP 422 as permanent" in new Test:
      wireMockServer.stubFor(
        post(urlPathEqualTo(path))
          .willReturn(
            aResponse()
              .withStatus(422)
          )
      )

      await(
        connector.submit(submission, correlationId)
      ) shouldBe SubmissionResult.PermanentFailure

    Seq(400, 401, 403, 404).foreach { status =>
      s"classify HTTP $status as permanent" in new Test:
        wireMockServer.stubFor(
          post(urlPathEqualTo(path))
            .willReturn(
              aResponse()
                .withStatus(status)
            )
        )

        await(
          connector.submit(submission, correlationId)
        ) shouldBe SubmissionResult.PermanentFailure
    }

    "reuse the supplied correlation ID for repeated attempts" in new Test:
      wireMockServer.stubFor(
        post(urlPathEqualTo(path))
          .willReturn(
            aResponse()
              .withStatus(503)
          )
      )

      await(
        connector.submit(submission, correlationId)
      ) shouldBe SubmissionResult.RetryableFailure

      await(
        connector.submit(submission, correlationId)
      ) shouldBe SubmissionResult.RetryableFailure

      wireMockServer.verify(
        2,
        postRequestedFor(urlPathEqualTo(path))
          .withHeader(
            "X-Correlation-Id",
            equalTo(correlationId.value)
          )
          .withRequestBody(
            equalToJson(Json.stringify(Json.toJson(submission)))
          )
      )

    "NrsConnector transport failure classification" should:

      "recognise an IOException" in:
        NrsConnector.isRetryableTransportFailure(
          new IOException("connection failed")
        ) shouldBe true

      "recognise a TimeoutException" in:
        NrsConnector.isRetryableTransportFailure(
          new TimeoutException("request timed out")
        ) shouldBe true

      "recognise retryable transport failures nested as causes" in:
        val error =
          new RuntimeException(
            "HTTP client failure",
            new IOException("connection reset")
          )

        NrsConnector.isRetryableTransportFailure(error) shouldBe true

      "recognise a nested timeout" in:
        val error =
          new RuntimeException(
            "HTTP client failure",
            new RuntimeException(
              "request failure",
              new TimeoutException("request timed out")
            )
          )

        NrsConnector.isRetryableTransportFailure(error) shouldBe true

      "reject an exception without an IOException or TimeoutException cause" in:
        NrsConnector.isRetryableTransportFailure(
          new IllegalStateException("invalid request")
        ) shouldBe false

    "NrsConnector evidence masking" should:

      "keep the whole submission except the bearer token" in:
        val logged = NrsConnector.withMaskedToken(submission)

        (logged \ "payload").as[String] shouldBe submission.payload
        (logged \ "metadata" \ "notableEvent").as[String] shouldBe "vata-request-feedback"
        (logged \ "metadata" \ "searchKeys" \ "vrn").as[String] shouldBe "123456789"
        (logged \ "metadata" \ "identityData" \ "internalId").as[String] shouldBe "internal-id"
        (logged \ "metadata" \ "userAuthToken").as[String] shouldBe "<masked>"
        Json.stringify(logged) should not include "vendor-token"
