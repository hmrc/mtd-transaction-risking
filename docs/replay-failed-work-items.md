# Replaying permanently failed NRS and RSD work items

When an NRS submission or RSD interaction can't be delivered it is saved as a work item in Mongo and retried on a schedule. If every retry fails or the downstream service rejects it with a non-retryable response such as a 422 the work item is marked permanently failed. It then stays in Mongo for 28 days and is never retried automatically.

This runbook explains how to send permanently failed work items again once the cause has been fixed.

## How it works

- The work item IDs to replay are listed in config with one list for NRS and one for RSD
- When the service starts `ReplayFailedWorkItems` reads both lists and puts each listed item back in the queue
- A replayed item is due straight away and its failure count goes back to 0 so it gets the [full retry schedule](retry-mechanism.md#retry-schedule) again
- Only permanently failed items are changed. Items that are queued or being retried or already delivered are left alone. So listing the same ID twice or running on several instances is safe
- The payload stays encrypted throughout and nothing is decrypted or logged
- Replay never stops the service from starting. A bad ID or a badly formed setting or a Mongo error is logged and the rest of the replay carries on

## When to use it

- A downstream outage or bug made items fail permanently and it is now fixed
- RSD rejected items with an SSL or TLS failure such as an expired certificate and the certificate is now fixed. These fail permanently straight away so replay is the only way to send them again
- NRS or RSD asks for particular submissions to be sent again


## Steps

### 1. Find the work item IDs

Use the internal query-mongo tool against the environment with the protected replica set.

For NRS

```javascript
db.getCollection('nrs-submission-work-items')
  .find({ status: 'permanently-failed' }, { _id: 1, failureCount: 1, updatedAt: 1, receivedAt: 1 })
```

For RSD run the same query against the RSD work item collection. Its name is in `RsdInteractionWorkItemRepository`.

- `failureCount: 10` means all 10 retries failed
- `failureCount: 0` means it failed permanently on the first call such as with a 422

The work item ID is the `_id` value such as `665f1c2e9b1e8a3d4c5b6a7f`.

### 2. Fix the cause

Confirm the downstream service is healthy or that the fix for the rejected request is deployed.

### 3. Add the IDs to app-config

Add each ID as a numbered key in the environment's app-config file such as `app-config-qa/mtd-transaction-risking.yaml`.

```yaml
nrs-retry.requeue-on-startup.ids.0: '665f1c2e9b1e8a3d4c5b6a7f'
nrs-retry.requeue-on-startup.ids.1: '665f1c2e9b1e8a3d4c5b6a80'

rsd-retry.requeue-on-startup.ids.0: '665f1c2e9b1e8a3d4c5b6a81'
```

- Use numbered keys even for a single ID. A plain `ids: '<id>'` is a string rather than a list and that list's replay fails with "replay failed"
- Put NRS IDs only in the NRS list and RSD IDs only in the RSD list. An ID in the wrong list is logged as "not requeued"

### 4. Deploy

Deploy the service in that environment as normal. The replay runs once on each instance as it starts.

### 5. Check the logs

Search Kibana for `[ReplayFailedWorkItems]`.

| Level | Message | Meaning |
|---|---|---|
| WARN | `requeueing 2 NRS work item(s)` | The replay started with this many IDs |
| WARN | `requeued NRS work item <id>` | The item is back in the queue |
| WARN | `NRS work item <id> not requeued: not found, or not permanently failed` | See [Troubleshooting](#troubleshooting) |
| ERROR | `'<value>' is not a valid NRS work item id - skipped` | The ID isn't a valid Mongo ObjectId so fix the typo |
| ERROR | `failed to requeue NRS work item <id>` | Mongo or the store returned an error. Check Mongo and then restart the service to try again |
| ERROR | `NRS replay failed; check the NRS requeue-on-startup.ids config` | The ID list couldn't be read so none of it was replayed. Check the keys are numbered |

RSD lines are the same with `RSD` in place of `NRS`.

With several instances one logs "requeued" and the others log "not requeued" for the same ID. That is expected.

### 6. Check the items are delivered

Watch the retry worker logs for the same work item IDs or run the Mongo query from step 1 again.

- **Delivered** items are deleted from the collection
- **Still retrying** items have status `to-do` or `failed` with `failureCount` going up
- **Failed again** items have status `permanently-failed` again. Find out why before replaying them again

### 7. Remove the IDs and redeploy

Delete the `requeue-on-startup.ids` lines from app-config and redeploy.

Do this as soon as the replay has run. If the IDs stay in config and an item fails permanently again it is replayed again every time the service restarts.

## Troubleshooting

**"not requeued: not found, or not permanently failed"**

- Another instance already replayed it so look for a "requeued" line for the same ID
- It was already delivered and deleted
- It is more than 28 days old and Mongo has deleted it
- It is still in its retry schedule and hasn't failed permanently yet
- It is in the wrong list or the config is for a different environment

**"is not a valid ... work item id"**

The value isn't a 24 character hex ObjectId. Look for spaces or quotes or a cut-off copy and paste.

**"replay failed; check the ... requeue-on-startup.ids config"**

The list couldn't be read. This is usually because it was set as a single value instead of numbered keys. Fix the keys as in step 3 and redeploy.

**Nothing logged**

- Check the IDs are in the right environment's app-config and the deploy picked them up
- Check the keys are spelt exactly `nrs-retry.requeue-on-startup.ids.<n>` or `rsd-retry.requeue-on-startup.ids.<n>`

## Code

| Part | Where |
|---|---|
| Mongo update (`requeuePermanentlyFailed`) | The `PermanentlyFailedRequeue` trait mixed into both work item repositories |
| Startup replay | `ReplayFailedWorkItems` bound eagerly in `Module` |
| Config | `nrs-retry.requeue-on-startup.ids` and `rsd-retry.requeue-on-startup.ids` in `application.conf` read by `AppConfig.nrsRequeueIds` and `AppConfig.rsdRequeueIds` |
| Both live in | `app/uk/gov/hmrc/mtdtransactionrisking/v1/scheduling/WorkItemRequeue.scala` |