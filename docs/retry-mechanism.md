# NRS and RSD retry mechanism

VAT Assist sends two things in the background after a request:

- **RSD:** an interaction record to the RSD interactions datastore
- **NRS:** a non-repudiation submission to the NRS orchestrator

Neither affects the response to the vendor. If either call fails, the request is saved in Mongo as an encrypted **work item** and retried on a schedule until it is delivered or the retries run out.

## Lifecycle

1. **First call**
   - VAT Assist calls RSD or NRS straight away.
   - Success: nothing is stored.
   - Retryable failure: a work item is saved with status `to-do` which is due after the first retry delay.
   - Non-retryable failure: a work item is saved with status `permanently-failed`. It is never retried automatically.
2. **Retry** 
   - Every 30 seconds the worker claims due items and sends them again.
   - Success: the work item is deleted.
   - Retryable failure: the item is marked `failed`, `failureCount` goes up by 1, and the next retry is scheduled.
   - Non-retryable failure or the 10th retry fails: the item is marked `permanently-failed`.
3. **Permanently failed**
   - The item is logged at ERROR level which raises the alert and kept in Mongo for 28 days in case it needs to be [replayed](replay-failed-work-items.md). Mongo then deletes it.

The original call is not counted as a retry. `failureCount` counts failed retries, so `failureCount = 10` means all 10 retries failed.

## Which failures are retried

### NRS (`NrsConnector`)

| Result | What happens                                            |
|---|---------------------------------------------------------|
| 202 | Delivered so nothing stored or the work item is deleted |
| 429, 5xx | Retryable so it is scheduled again                      |
| Timeout or connection failure | Retryable so it is scheduled again                      |
| Any other 4xx, for example 400 or 422 | Not retryable so permanently failed straight away [replay](replay-failed-work-items.md) the items      |

### RSD (`InteractionConnector`)

| Result | What happens                                                                                                           |
|---|------------------------------------------------------------------------------------------------------------------------|
| 204 | Delivered so nothing stored or the work item is deleted                                                                |
| 404, 408, 429, 5xx | Retryable so it is scheduled again. 404 is retried because it can mean RSD or its HIP route is temporarily unavailable |
| Timeout or connection failure | Retryable so it is scheduled again                                                                                     |
| SSL/TLS failure | Not retryable so permanently failed straight away. [replay](replay-failed-work-items.md) the items                     |
| Any other 4xx, for example 400 or 422 | Not retryable so permanently failed straight away  [replay](replay-failed-work-items.md) the items                                                                    |


## Retry schedule

Each retry waits twice as long as the one before. The wait is measured from when the previous attempt failed, and the worker can add up to 30 seconds because it runs every 30 seconds.

### NRS

First wait 10 minutes, doubling each time, with up to 10% random jitter so many failed items don't all retry at once.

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

First wait 5 minutes, doubling each time, no jitter.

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

Work items hold PII and for NRS, the user's auth token so the payload is encrypted in Mongo with the key in `rsd-retry.crypto.key` or `nrs-retry.crypto.key`.

- The service won't start if a retry or NRS switch is on and its key is missing.
- `previousKeys` lets old items still be read after a key rotation. Leave it empty unless a key is being rotated.
- Each environment has its own key. Never change a key without adding the old one to `previousKeys` otherwise existing items can't be read.

## Feature switches

| Switch | Effect |
|---|---|
| `feature-switch.rsd-retry.enabled` | Store and retry failed RSD calls. When off failures are logged but not stored |
| `feature-switch.nrs-submission.enabled` | Send NRS submissions at all |
| `feature-switch.nrs-retry.enabled` | Store and retry failed NRS calls. When off, failures are logged but not stored |

## Configuration

Both blocks are in `conf/application.conf` and can be overridden per environment in app-config.

| Setting | RSD (`rsd-retry.`) | NRS (`nrs-retry.`) | Meaning |
|---|---|---|---|
| `initial-delay` | 1 minute | 1 minute | Wait after startup before the worker's first run |
| `interval` | 30 seconds | 30 seconds | Wait between the end of one run and the next |
| `batch-size` | 100 | 100 | Most items claimed per run |
| `in-progress-retry-after` | 5 minutes | 5 minutes | When a stuck in-progress item is picked up again |
| `max-retries` | 10 | 10 | Retries after the first call |
| `initial-backoff` | 5 minutes | 10 minutes | Wait before retry 1 |
| `backoff-multiplier` | 2.0 | 2.0 | Each wait is this many times the last |
| `max-backoff` | 2560 minutes | 5120 minutes | Longest single wait |
| `jitter-factor` | – | 0.10 | Random spread on each wait |
| `retention` | 28 days | 28 days | How long a permanently failed item is kept |
| `requeue-on-startup.ids` | [] | [] | Items to replay on startup. See [replay runbook](replay-failed-work-items.md) |
| `crypto.key` | from app-config | from app-config | Encryption key for work items |

## Checking the queues

Use the internal query-mongo tool with the **protected** replica set.

Count NRS work items by status:

```javascript
db.getCollection('nrs-submission-work-items').aggregate([
  { $group: { _id: '$status', count: { $sum: 1 } } }
])
```

Run the same against the RSD work item collection (see `RsdInteractionWorkItemRepository` for its name).

- **Empty collection:** everything has been delivered.
- **`to-do`, `in-progress` or `failed`:** items are still retrying.
- **`permanently-failed`:** items need looking at. See the [replay runbook](replay-failed-work-items.md).

## Code

| Part | Where |
|---|---|
| Calls and response handling | `InteractionConnector` (RSD), `NrsConnector` (NRS) |
| First call and saving failures | `InteractionService` (RSD), `NrsService` (NRS) |
| Retry schedule | `ConfiguredRsdRetryPolicy`, `ConfiguredNrsRetryPolicy` |
| Work item storage | `RsdInteractionWorkItemRepository`, `NrsSubmissionWorkItemRepository` |
| Retry workers | `RsdRetryScheduler` and `RsdRetryWorker`, `NrsRetryScheduler` and `NrsRetryWorker` |
| Replay | `ReplayFailedWorkItems`, `PermanentlyFailedRequeue` |