## Context

Artemis has dead letters (ADR-0239: destinations come from the system's extension, never from names), node-centric transfers (`TransferService`, relay through staging) and run-level safety (plan hash, gate, audit). Kafka has none: its topics are partitioned logs, append-only. OpenBroker 0.16.0 gives Rahdar (a) exact records (`OutboundMessage.copyOf` written back as read through a Kafka sender), (b) `COPY_MESSAGES` on topic and partition kinds, (c) `StandardAttributes.DEAD_LETTER` on share groups (`errors.deadletterqueue.topic.name`, recent brokers only).

## Goals / Non-Goals

Goals: dead letters, re-drive, same- and cross-cluster copy, honest capabilities, Follow on RabbitMQ streams, MCP parity.

Non-goals: move or delete on a log, copy between different systems, routing on Kafka, changes to Kafka group purge, request-reply tracing.

## Decisions

### D1. Dead-letter topic: broker-declared or operator-mapped (ADR-0242)

`system/kafka/KafkaDeadLetterDestinations` fills `DeadLetterCache` on the discovery tick from the `DEAD_LETTER` attribute, so opening the view reads no broker. Operator mappings (`dead_letter_mapping`) are a second, labelled source; `DlqService` unions both. Names are never guessed: topics matching `*.dlt`, `*.DLT`, `*-dlq`, `dlq.*` are offered only as suggestions.

Origin of a record, in order: header `openbroker.origin.topic`; `kafka_dlt-original-topic`; `__connect.errors.topic`; the mapping's origin when it has exactly one; otherwise unresolved (counted, not sent). Re-driven records keep their dead-letter headers (the copy is exact).

Records are never removed. `redriven_through` (per partition) is advanced only by a run over a whole range; a preview overlapping it carries WARN `redrive-overlap`, which must be acknowledged, not a refusal.

### D2. The log engine is a cursor over pinned offsets (ADR-0243)

`TransferController` dispatches on whether the source kind is partitioned to `LogTransferService` and `LogCopyRunner`; `TransferService` is untouched. The runner always relays (even same-cluster): a browse receiver on the source connection, an idempotent at-least-once sender on the target, sending `copyOf(message)`. Batches close at 500 records or 8 MiB. Each batch takes `NodeCallLimiter` permits on both clusters. `BrokerRelay` gains a log link positioned by partition and offset, with no staging.

Cursor `transfer_log_cursor` (run, partition, from, until, next, in-doubt-until, copied, missing, target end before and after) advances only after the target acknowledges. End offsets are pinned at preview, so the selection is frozen. A crash can leave at most one batch in doubt; resume re-sends it and reports "up to N possibly duplicated". Never hidden.

Failures: records gone since preview (retention, compaction) are `missing`, run ends `PARTIAL`; target topic missing is REFUSE at preview and never auto-created; broker down mid-run is `INTERRUPTED`, resumable; an authorization error stops the run at that batch and names the principal. A log run cannot be returned (409 `action-unavailable`).

### D3. Permissions, gate, audit

Source: visibility and `message:read`. Target: visibility and `message:produce`. Both checked at preview, at execute and before every batch. A target cluster the caller cannot see is 404 and never named. `masked-source`: a copy whose target is not the record's origin needs unmasked read, which includes every cross-cluster copy. Gate operation `transfer.execute` (version bumped) with an `OperationScope` naming both clusters (ADR-0237); summary "Copy | Re-drive N records from topic X on A to topic Y on B". Audit: begin carries spans and target end offsets before; finish carries copied, missing, in-doubt and end offsets after; a cross-cluster run writes one event per cluster, each naming the other. No key, value or header values are recorded (as ADR-0240).

### D4. A view may be listed by what the system declares (ADR-0244)

A nav item may name `view` instead of `system`. The cluster payload gains `views: string[]`, derived server-side from what the system declares (the dead-letter extension gives `dead-letters`; the copy verb gives `transfers`). Routes keep their addresses. Amends ADR-0222.

### D5. Capabilities: unavailable is not not-applicable

`applicable: boolean` on each capability row. `system/kafka` contributes one not-applicable row, "Routing (diverts and bridges)", with a reason. Move and Delete keep `applicable=true` with status UNAVAILABLE and the append-only reason.

### D6. Follow on streams

`rabbitmq.stream` through `LogTailController`, `LogTails`, `useLogTail` is proved with its own test and fixed where it breaks. On RabbitMQ 4.x with no committed offset the end is an estimate and the status says so.

## Contract (backend and web build against this in parallel)

All paths are under `/api/v1`. Problems are RFC 9457 with a stable `code`. Types are generated into `kernel/api/schema.d.ts`; the names below are the schema names.

### Log transfer: `POST /clusters/{clusterId}/transfers/preview` (the path cluster is the source)

```jsonc
// LogTransferPreviewRequest. Dispatch: the source cluster's system is partitioned (Kafka).
{
  "purpose": "COPY" | "REDRIVE",
  "mode": "COPY",                       // MOVE is refused: problem "append-only"
  "source": "<topic canonical id>",
  "selection": {                        // exactly one of ids | range
    "ids":   [ { "partition": 0, "offset": 1234 } ],        // 1..1000
    "range": { "partition": null,       // null = all partitions
               "fromOffset": null, "untilOffset": null,     // inclusive, exclusive
               "fromTime": null, "untilTime": null },       // ISO-8601, alternative to offsets
    "filter": null                      // WHERE dialect of ADR-0241, range only
  },
  "targetClusterId": "<uuid>",          // same as clusterId for a same-cluster copy
  "targetTopic": "<topic canonical id>",  // null for REDRIVE: resolved per record
  "keepPartitions": true                // honoured only when partition counts match
}
```

Response `201` `LogTransferRunView`:

```jsonc
{
  "id": "<uuid>", "engine": "LOG", "purpose": "COPY",
  "state": "PREVIEWED|QUEUED|RUNNING|PARTIAL|INTERRUPTED|STOPPED|DONE|FAILED",
  "source": { "clusterId", "clusterName", "topic" },
  "target": { "clusterId", "clusterName", "topic": null },   // null for REDRIVE; see targets
  "targets": [ { "topic": "orders", "count": 120, "resolution": "HEADER|MAPPING" } ],
  "unresolved": 3,                      // REDRIVE only, never sent
  "estimate": 123 | null,               // exact or null: "not known"
  "estimateBytes": 456 | null,
  "partitionRule": "KEEP" | "BY_KEY",
  "partitionRuleWords": "Keeps partitions: both topics have 6.",
  "spans": [ { "partition": 0, "from": 0, "until": 500 } ],  // pinned ends
  "planHash": "…", "createdAt", "expiresAt",
  "findings": [ { "kind": "REFUSE|WARN|UNKNOWN", "code", "words", "snippet": null } ],
  "progress": [ { "partition": 0, "next": 120, "until": 500, "copied": 120, "missing": 0,
                  "inDoubtUntil": null, "targetEndBefore": 10, "targetEndAfter": null } ],
  "copied": 0, "missing": 0, "inDoubt": 0,        // inDoubt = "up to N possibly duplicated"
  "resumable": true, "returnable": false,
  "returnableReason": "A copy on a log cannot be returned: the target keeps its records.",
  "auditEventId": null, "targetAuditEventId": null, "lastError": null, "stale": false,
  "startedAt": null, "finishedAt": null, "username": "alice"   // when the run began and ended, and who ran it
}
```

Finding codes: REFUSE `target-missing`, `different-system`, `masked-source`, `no-origin` (nothing resolvable), `same-topic`, `partition-count-differs` (keeping partitions needs the same count; a write to a partition the target lacks would fail mid-run); WARN `redrive-overlap`, `unresolved-records`; UNKNOWN `count-unknown`. Problem codes: `append-only` (409, move or delete), `different-system`, `masked-source`, `stale-preview` (409), `action-unavailable` (409, return on a log run), 404 for a target cluster the caller cannot see. Permission refusals are 403 `permission-denied` naming `message:read` or `message:produce` and the cluster the caller can see.

`POST …/runs/{runId}/execute` body unchanged (`planHash`, `override`, `acknowledged`: codes of every WARN); answers 202 `LogTransferRunView`, or the held response when the gate holds it. `stop` and `resume` unchanged; `return` answers 409 `action-unavailable`. `GET …/runs[/{runId}]` return `LogTransferRunView` for log runs and the existing view for relay runs, discriminated by `engine` (`RELAY`|`LOG`). The `transfer` stream topic payload for a log run: `{runId, state, copied, missing, inDoubt, estimate}`.

### Dead-letter mappings

- `GET /clusters/{clusterId}/dead-letters` → `DeadLetterView`; each `DeadLetterDestination` gains `source: "broker" | "operator"`, `origins: string[]` (topic canonical ids), `depth: number | null`, `redrivenThrough: [ { partition, offset } ]`, `mappingId: uuid | null`. For Kafka `subscriptions` is empty.
- `GET …/dead-letters/mappings` → `DeadLetterMapping[]`: `{ id, deadLetter, origins, redrivenThrough, createdBy, createdAt }`.
- `GET …/dead-letters/mappings/suggestions` → `[ { deadLetter, origins: string[], pattern } ]`; never listed in the view until confirmed.
- `PUT …/dead-letters/mappings` body `{ deadLetter, origins: string[] (≥1) }` → `DeadLetterMapping` (upsert on `(clusterId, deadLetter)`); needs `dead-letter:manage`; audited `DEAD_LETTER_MAP`. Problems `unknown-topic` (400, field `deadLetter` or `origins[i]`), `not-a-log`.
- `DELETE …/dead-letters/mappings/{mappingId}` → 204; audited `DEAD_LETTER_UNMAP`. Removing a mapping never touches the topic.
- Re-drive is `transfers/preview` with `purpose=REDRIVE`, `source` = the dead-letter topic, `targetTopic=null`, `selection.range` (default: from `redrivenThrough` to the pinned end).

### Views on the cluster payload

`ClusterView.views: string[]` (required): ids from `dead-letters`, `transfers` (more may follow). Artemis: both. Kafka: both. RabbitMQ: neither. Web nav items use `view: 'dead-letters'` instead of `system: 'artemis'`; the route address is unchanged.

### Capability `applicable`

`CapabilityView` is unchanged for the five fixed rows. The per-driver findings (`AccessFinding`) gain `applicable: boolean` (required, default true) and the ledger shows "Not applicable" with the reason, never as unavailable. MCP `CapabilityEntry` gains `applicable`.

### MCP `copy_records`

Input `{ cluster, topic, selection, targetCluster?, targetTopic?, purpose?, dryRun?=true, planHash? }`. `dryRun` returns the preview (same findings, `planHash`); with `dryRun=false` and `planHash` it executes, under the same permissions, gate and audit.

## Risks / Trade-offs

- Cross-connection exactness on Artemis is not promised; only Kafka asserts raw headers.
- Share-group dead-letter config exists only on recent Kafka; the mapping covers older clusters.
- Baseline edits require recreating the database (ADR-0192).
- At-least-once with one in-doubt batch is a stated limit, not an exactly-once promise.

## Deviations made while building the backend

- **Lists are paged.** `GET …/dead-letters/mappings` and `…/mappings/suggestions` answer the paged envelope (`items`), because no GET returns a bare array (ADR-0149).
- **Problem code is the problem `type`** (`…/problems/<code>`), as every other problem of the API; there is no separate `code` member. Mapping problems also carry `field`.
- **State.** A log run ends `DONE` (a relay run still ends `SUCCEEDED`). `QUEUED` is not emitted: a run goes from `PREVIEWED` to `RUNNING`.
- **`LogTransferRunView`** also carries `username`, `startedAt` and `finishedAt`. Both run views carry `engine` (`RELAY` or `LOG`); previews, executes, stops, resumes, reads and the history answer `TransferRun`, the union of the two, and the preview body is the union of the two requests, told apart by their fields.
- **`masked-source` is a REFUSE finding** of the preview (so the run is not created executable), not a problem. `append-only`, `different-system` and `not-a-log` are 409 problems at preview.
- **Time ranges** resolve to offsets per partition at preview (a browse at that time). **A WHERE filter is not offered with a copy yet** (400).
- **Gate scope** is the source cluster; the summary and the display rows name both. `OperationScope` holds one cluster and widening it is a kernel change outside this change.
- **`copy_records`** runs by `planHash` alone (the dry run's hash finds its preview) and acknowledges the preview's warnings: the hash is the confirmation of what that preview said.
- **Follow.** `LogTailTicketView` gains `endEstimated`, true when the stream's end is not a committed offset (RabbitMQ 4.x).
- **Capabilities.** The not-applicable row is `routing`; `views` is on both `ClusterSummary` and `ClusterDetail`.
