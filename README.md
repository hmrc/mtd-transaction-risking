# mtd-transaction-risking

MTD Transaction Risking (TxR) is an HMRC microservice publicly known as **VAT Assist**. It analyses VAT return data and returns feedback messages that highlight possible mistakes or discrepancies before a VAT return is formally submitted.

The service is a pre-submission check in the MTD VAT submission journey. Users submit VAT returns through third-party accounting software such as Sage or QuickBooks or Xero. So software vendors need to build VAT Assist into their products to show users the feedback before they submit.

## How it works

### Feedback (`POST /feedback/:vrn`)

1. Authorise the caller with an MTD VAT enrolment or as an agent with an ARN
2. Validate the VAT return with **vat-api** and find the obligation for the `periodKey`
3. Fetch fraud risk insights from **insights-proxy**
4. Get an RDS bearer token from SAS and call **RDS generate**. The token is cached until shortly before it expires
5. Return the feedback to the vendor
6. In the background without affecting the response
    - store the interaction in **RSD**
    - submit two NRS events if NRS is enabled and the report has actual feedback (any item other than `0`). These are `vata-request-feedback` with the vendor's original request body and `vata-generate-report` with the feedback as returned to the vendor

### Acknowledge (`POST /acknowledge/:vrn/:reportId/:correlationId`)

1. Authorise the caller and validate the path and query parameters
2. Call **RDS acknowledge**
3. Return `204` when RDS accepts it and then in the background store the interaction in **RSD** and submit the `vata-acknowledge-report` NRS event if NRS is enabled

### RSD and NRS retries

When an RSD or NRS call fails with a retryable error it is stored as an encrypted work item in MongoDB and retried.

- **NRS** retries 429 and 5xx and timeouts and connection failures
- **RSD** retries the same plus 404 and 408

| | Retries | Time until the last retry |
|---|---|---|
| RSD | 10 starting at 5 minutes and doubling | about 3 days 13 hours |
| NRS | 10 starting at 10 minutes and doubling with jitter | about 7 days 2 hours |

Items that fail every retry or get a non-retryable response are marked permanently failed and kept for 28 days. Once the cause is fixed they can be replayed by listing their IDs in config. Retries are controlled by the `rsd-retry` and `nrs-retry` feature switches and configuration blocks.

See [NRS and RSD retry mechanism](docs/retry-mechanism.md) and [Replaying permanently failed work items](docs/replay-failed-work-items.md).

### External Test

External Test runs the same flow as every other environment the downstream services all point at [mtd-transaction-risking-stub](https://github.com/hmrc/mtd-transaction-risking-stub).

Vendors choose a stubbed response with the `Gov-Test-Scenario` header. The header is only on `bootstrap.http.headersAllowlist` in External Test's app-config so every other environment drops it as soon as a request arrives. In External Test the platform passes it on to the internal stub which returns the response for that scenario.

## Technical documentation

This is a Scala 3 Play Framework microservice that follows standard HMRC microservice conventions. It runs on port **9858** by default.

### Running the app

MongoDB must be running locally for the RSD and NRS retry work items.

```bash
sbt run
```

The service starts on `http://localhost:9858`.

Check it is running

```bash
curl http://localhost:9858/ping/ping
```

Downstream services default to `localhost:9859` which is where [mtd-transaction-risking-stub](https://github.com/hmrc/mtd-transaction-risking-stub) runs.

To call the service locally get a bearer token from auth-login-stub for a user with the `HMRC-MTD-VAT` enrolment and send it in the `Authorization` header.

To try External Test scenarios locally add `Gov-Test-Scenario` to the allowlist when you start the service and send the header with your request.

```bash
sbt run -Dbootstrap.http.headersAllowlist.0=Accept -Dbootstrap.http.headersAllowlist.1=Gov-Test-Scenario
```

### Feature switches

Feature switches are in the `feature-switch` block of `application.conf`.

| Switch | Default | Description |
|---|---|---|
| `version-1.enabled` | `true` | Turns on v1 routing through the `Accept` header |
| `rsd-retry.enabled` | `false` | Stores failed RSD calls and runs the worker that retries them |
| `nrs-submission.enabled` | `false` | Submits NRS notable events for feedback and acknowledgements |
| `nrs-retry.enabled` | `false` | Runs the worker that retries failed NRS submissions |

Stored work items are encrypted so the service fails at startup if a key is missing.

- when `rsd-retry` is enabled `rsd-retry.crypto.key` must be set
- when either NRS switch is enabled `nrs-retry.crypto.key` must be set
- when `nrs-submission` is enabled `microservice.services.nrs-orchestrator.api-key` must be set too

Each environment should set these switches explicitly in its app-config.

### Endpoints

#### Common headers

| Header | Value |
|---|---|
| `Accept` | `application/vnd.hmrc.1.0+json` |
| `Content-Type` | `application/json` |
| `Authorization` | `Bearer <token>` |
| `Gov-Test-Scenario` | External Test only to choose the stubbed response |

Every response includes `X-CorrelationId` which is a UUID for tracing the request through the logs.

#### `POST /feedback/:vrn`

Requests VAT Assist feedback for a VRN. The request body must contain the nine VAT return fields that match boxes 1 to 9 on a paper VAT return.

**Path parameter**

| Parameter | Format | Description |
|---|---|---|
| `vrn` | `^\d{9}$` | VAT Registration Number |

**Request body**

```json
{
  "periodKey": "18AD",
  "vatDueSales": 100.00,
  "vatDueAcquisitions": 100.00,
  "totalVatDue": 200.00,
  "vatReclaimedCurrPeriod": 100.00,
  "netVatDue": 100.00,
  "totalValueSalesExVAT": 1000,
  "totalValuePurchasesExVAT": 1000,
  "totalValueGoodsSuppliedExVAT": 1000,
  "totalAcquisitionsExVAT": 1000
}
```

**Response with feedback (200)**

```json
{
  "reportId": "f2fb30e5-4ab6-4a29-b3c1-c7264259ff1c",
  "correlationId": "E9F65715BBC9222477B27074804BBDD5C73CDE62F84D8B00CFD05B883534AF3D",
  "englishFeedback": [
    {
      "itemNumber": "1",
      "title": "VAT Return Query",
      "body": "Please review your VAT return figures.",
      "action": "Check your sales records.",
      "links": [
        { "title": "VAT guidance", "url": "https://www.gov.uk/vat-returns" }
      ],
      "path": "vatDueSales"
    }
  ],
  "welshFeedback": [
    {
      "itemNumber": "1",
      "title": "Ymholiad Ffurflen TAW",
      "body": "Adolygwch eich ffigurau.",
      "action": "Gwiriwch eich cofnodion.",
      "links": [
        { "title": "Canllawiau TAW", "url": "https://www.gov.uk/ffurflenni-taw" }
      ],
      "path": "vatDueSales"
    }
  ]
}
```

**Response with no feedback (200)**

RDS returns a single item `0` message in each language. `path` is left out for item `0` and no NRS events are submitted.

```json
{
  "reportId": "f2fb30e5-4ab6-4a29-b3c1-c7264259ff1c",
  "correlationId": "E9F65715BBC9222477B27074804BBDD5C73CDE62F84D8B00CFD05B883534AF3D",
  "englishFeedback": [
    {
      "itemNumber": "0",
      "title": "HMRC feedback: HMRC Assist has not returned any messages.",
      "body": "This is not a complete check of your return or confirmation that your return is accurate. Your return has not been submitted at this stage.",
      "action": "Consider any further checks before finalising your return.",
      "links": [
        { "title": "VAT guidance", "url": "https://www.gov.uk/vat-returns" }
      ]
    }
  ],
  "welshFeedback": [ "..." ]
}
```

**Notes**

| Field | Notes |
|---|---|
| `reportId` | The RDS `feedbackId` to pass to the acknowledge endpoint |
| `correlationId` | The RDS correlation ID of 64 hex characters to pass to the acknowledge endpoint. Left out if RDS doesn't return one |

#### `POST /acknowledge/:vrn/:reportId/:correlationId?presentedDateTime=...`

Records that the feedback for a report was shown to the user. There is no request body.

| Parameter | In | Format |
|---|---|---|
| `vrn` | path | `^\d{9}$` |
| `reportId` | path | UUID from the feedback response |
| `correlationId` | path | 64 hex characters from the feedback response |
| `presentedDateTime` | query | ISO-8601 instant such as `2026-10-12T14:30:00Z` |

**Responses**

| Status | Code | When |
|---|---|---|
| `204` | | RDS accepted the acknowledgement |
| `400` | `REPORT_ID_INVALID` | `reportId` is not a UUID |
| `400` | `CORRELATION_ID_INVALID` | `correlationId` is not 64 hex characters |
| `400` | `PRESENTED_DATE_TIME_INVALID` | `presentedDateTime` is missing or not ISO-8601 |
| `500` | `ACKNOWLEDGEMENT_VALIDATION_FAILED` | RDS rejected the acknowledgement because no report matched |
| `500` | `INTERNAL_SERVER_ERROR` | RDS returned an unexpected or malformed response |
| `503` | | RDS is unavailable |

Validation errors are returned before any downstream call is made.

### Running the test suite

```bash
# Unit tests
sbt test

# Integration tests which need MongoDB running locally
sbt it/test

# All tests with a coverage report
sbt clean compile coverage test it/test coverageReport
```

The coverage report is written to `target/scala-3.3.6/scoverage-report/index.html`.

## Runbooks

- [NRS and RSD retry mechanism](docs/retry-mechanism.md) covers which failures are retried and the retry schedules and how the retry workers run and the config and how to check the queues
- [Replaying permanently failed work items](docs/replay-failed-work-items.md) covers how to send permanently failed RSD or NRS work items again once the cause is fixed

## Related services

- [vat-api](https://github.com/hmrc/vat-api) for VAT return submission and validation
- [mtd-transaction-risking-stub](https://github.com/hmrc/mtd-transaction-risking-stub) which stands in for vat-api and insights and SAS and RDS and RSD and NRS locally and in staging and External Test

## Licence

This code is open source software licensed under the [Apache 2.0 License](http://www.apache.org/licenses/LICENSE-2.0.html).