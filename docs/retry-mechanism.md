# NRS and RSD retry mechanism

VAT Assist sends two things in the background after a request.

- **RSD** gets an interaction record in the RSD interactions datastore
- **NRS** gets a non-repudiation submission through the NRS orchestrator

Neither affects the response to the vendor. If either call fails the request is saved in Mongo as an encrypted **work item**. It is then retried on a schedule until it is delivered or the retries run out.

## Lifecycle

1. **First call**
    - VAT Assist calls RSD or NRS straight away
    - Success means nothing is stored
    - A retryable failure saves a work item with status `to-do` that is due after the first retry delay
    - A non-retryable failure saves a work item with status `permanently-failed` that is never retried automatically
2. **Retry**
    - About every 30 seconds the retry worker claims up to 100 due items and sends them again
    - Success deletes the work item
    - A retryable failure marks the item `failed` and adds 1 to `failureCount` and schedules the next retry
    - A non-retryable failure or a failed 10th retry marks the item `permanently-failed`
3. **Permanently failed**
    - The item is logged at ERROR level which raises the alert
    - It is kept in Mongo for 28 days in case it needs to be [replayed](replay-failed-work-items.md) and then Mongo deletes it

The original call is not counted as a retry. `failureCount` counts failed retries so `failureCount = 10` means all 10 retries failed.

## Which failures are retried

### NRS (`NrsConnector`)

| Result | What happens |
|---|---|
| 202 | Delivered so nothing is stored or the work item is deleted |
| 429 or 5xx | Retried |
| Timeout or connection failure | Retried |
| Any other 4xx such as 400 or 422 | Permanently failed straight away |

### RSD (`InteractionConnector`)

| Result | What happens |
|---|---|
| 204 | Delivered so nothing is stored or the work item is deleted |
| 404 or 408 or 429 or 5xx | Retried. 404 is retried because it can mean RSD or its HIP route is briefly unavailable |
| Timeout or connection failure | Retried |
| SSL or TLS failure | Permanently failed straight away. Once the certificate problem is fixed [replay](replay-failed-work-items.md) the items |
| Any other 4xx such as 400 or 422 | Permanently failed straight away |

Update these tables if either connector's response handling changes.

## Retry schedule

Each retry waits twice as long as the one before. The wait is measured from when the previous attempt failed. The worker can add up to 30 seconds because it runs about every 30 seconds.

### NRS

The first wait is 10 minutes and each wait doubles. Up to 10% random jitter is added so lots of failed items don't all retry at once.

| Retry | Wait before this retry | Time since the first failure |
|---|---|---|
| 1 | 10 min | 10 min |
| 2 | 20 min | 30 min |
| 3 | 40 min | 1 h 10 min |
| 4 | 1 h 20 min | 2 h 30 min |
| 5 | 2 h 40 min | 5 h 10 min |
| 6 | 5 h 20 min | 10 h 30 min |
| 7 | 10 h 40 min | 21 h 10 min |
| 8 | 21 h 20 min | 1 d 18 h 30 min |
| 9 | 1 d 18 h 40 min | 3 d 13 h 10 min |
| 10 | 3 d 13 h 20 min | **7 d 2 h 30 min** |

### RSD

The first wait is 5 minutes and each wait doubles with no jitter.

| Retry | Wait before this retry | Time since the first failure |
|---|---|---|
| 1 | 5 min | 5 min |
| 2 | 10 min | 15 min |
| 3 | 20 min | 35 min |
| 4 | 40 min | 1 h 15 min |
| 5 | 1 h 20 min | 2 h 35 min |
| 6 | 2 h 40 min | 5 h 15 min |
| 7 | 5 h 20 min | 10 h 35 min |
| 8 | 10 h 40 min | 21 h 15 min |
| 9 | 21 h 20 min | 1 d 18 h 35 min |
| 10 | 1 d 18 h 40 min | **3 d 13 h 15 min** |

## Encryption

Work items hold PII and the NRS ones also hold the user's auth token. So the payload is encrypted in Mongo with the key in `rsd-retry.crypto.key` or `nrs-retry.crypto.key`.

- The service won't start if a retry or NRS switch is on and its key is missing
- `previousKeys` lets old items still be read after a key rotation. Leave it empty unless a key is being rotated
- Each environment has its own key in protected app-config. Never change a key without adding the old one to `previousKeys` or existing items can't be read

## Feature switches

| Switch | Effect |
|---|---|
| `feature-switch.rsd-retry.enabled` | Stores and retries failed RSD calls. When it is off failures are logged but not stored |
| `feature-switch.nrs-submission.enabled` | Sends NRS submissions at all |
| `feature-switch.nrs-retry.enabled` | Stores and retries failed NRS calls. When it is off failures are logged but not stored |

## Configuration

Both blocks are in `conf/application.conf` and each environment can override them in app-config.

| Setting | RSD (`rsd-retry.`) | NRS (`nrs-retry.`) | Meaning |
|---|---|---|---|
| `initial-delay` | 1 minute | 1 minute | Wait after startup before the worker's first run |
| `interval` | 30 seconds | 30 seconds | Wait between the end of one run and the next |
| `batch-size` | 100 | 100 | Most items claimed in one run |
| `in-progress-retry-after` | 5 minutes | 5 minutes | When a stuck in-progress item is picked up again |
| `max-retries` | 10 | 10 | Retries after the first call |
| `initial-backoff` | 5 minutes | 10 minutes | Wait before retry 1 |
| `backoff-multiplier` | 2.0 | 2.0 | Each wait is this many times the last |
| `max-backoff` | 2560 minutes | 5120 minutes | Longest single wait |
| `jitter-factor` | – | 0.10 | Random spread on each wait |
| `retention` | 28 days | 28 days | How long a permanently failed item is kept |
| `requeue-on-startup.ids` | [] | [] | Items to replay on startup as in the [replay runbook](replay-failed-work-items.md) |
| `crypto.key` | from app-config | from app-config | Encryption key for work items |

## Checking the queues

Use the internal query-mongo tool with the **protected** replica set.

This counts NRS work items by status.

```javascript
db.getCollection('nrs-submission-work-items').aggregate([
  { $group: { _id: '$status', count: { $sum: 1 } } }
])
```

Run the same against the RSD work item collection. Its name is in `RsdInteractionWorkItemRepository`.

- **An empty collection** means everything has been delivered
- **`to-do` or `in-progress` or `failed`** means items are still retrying
- **`permanently-failed`** means items need looking at with the [replay runbook](replay-failed-work-items.md)

## Code

| Part | Where |
|---|---|
| Calls and response handling | `InteractionConnector` for RSD and `NrsConnector` for NRS |
| First call and saving failures | `InteractionService` for RSD and `NrsService` for NRS |
| Retry schedule | `ConfiguredRsdRetryPolicy` and `ConfiguredNrsRetryPolicy` |
| Work item storage | `RsdInteractionWorkItemRepository` and `NrsSubmissionWorkItemRepository` |
| Retry workers | `RsdRetryScheduler` with `RsdRetryWorker` and `NrsRetryScheduler` with `NrsRetryWorker` |
| Replay | `ReplayFailedWorkItems` and `PermanentlyFailedRequeue` |