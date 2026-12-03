## Context

A Kafka topic is browsed by partition and offset (`MessageService.browseLog`, `BrokerMessages.browseLog`), decoded through the schema bindings of 19e8 (`SchemaDecoder`, `KafkaRecordDecoder`). The driver refuses a browse filter, so the API refuses one and the UI disables it. Kafka record headers reach the views only as typed properties. The SQL console already reads Kafka topics, evaluates its WHERE clause in Rahdar (`MessagePredicate`), guards masked fields (`SqlGovernance`), and streams tails over SSE with a database-backed, single-use ticket (`SqlStreamController`, `SqlQueryTicketStore`). Sending (`MessageService.send`) has a dry run and an audit, no preview and no gate, and on Kafka sends neither a key nor a partition.

OpenBroker 0.15.0 replaces `SchemaCatalog.encode` with one that writes against a registered schema and never registers (`encode(serde, subject, EncodeOptions, record)` → `Encoded(bytes, schemaId, subject, version, type, messageName, validated)`).

## Goals / Non-Goals

Goals: produce safely; headers on browse; filter a log browse and a tail with the SQL WHERE dialect; tail without a group; export the page; MCP parity.

Non-goals: the SQL console as a product, joining a group or moving offsets to tail, registering schemas, search or erasure, a preview or gate for queue send, an MCP tail tool.

## Decisions

### D1. The filter core moves into `feature/messages`

`feature.sql` depends on `feature.messages`; the reverse edge would be a cycle. The WHERE-only parts move to `feature/messages` (base package, already visible to sql): `FilterAst` (Predicate, Term, Literal), `MessageFilterParser` (WHERE only, on jsqlparser's condition parser; SQL's parser calls its `predicate(Expression)`), `MessagePredicate`, `PredicateText` and `FilterGovernance` (the masked-field guard from `SqlGovernance`). SQL keeps SELECT, FROM, ORDER BY, the index columns, pushdown and its tail.

Columns shared by browse, tail and SQL: `body`, `timestamp`, `size`, `messageId`, `props.<name>` (on Kafka, a header's decoded value), and, on a log only, `key`, `partition`, `offset`. `key` is guarded like a property: a caller without clear access whose content policy classifies the key gets the refusal naming `key`. Body and key predicates are evaluated over the governed record.

Rejected: a new `platform/filter` module (an extra module for one pair of consumers); a new expression language (the user chose the SQL dialect; a second dialect needs its own masking guard).

### D2. A filtered log page is bounded by a scan cap

`GET …/messages?filter=…` on a log reads from the start position in pages until it has `size` matches or has read `rahdar.messages.log-filter-scan-cap` records (default 5,000). Across all partitions the cap is shared and partitions are read round-robin; the resume (`at`) carries each partition's next offset. The page view gains:

```json
"filterDialect": "selector" | "rahdar",
"scan": { "scanned": 5000, "matched": 3, "exhausted": false,
          "partitions": [ { "partition": 0, "from": 1200, "to": 6199 } ] }
```

`exhausted: true` means the scan reached the end of the log; otherwise "more may match" and Next resumes after `to`. A queue keeps the broker's selector (`filterDialect: "selector"`). `BrokerMessages` no longer passes a filter to a log browse. `from=latest` with a filter reads forward from the log's end minus the scan cap, so it covers the newest cap's worth of records. An unparsable filter is 400 `invalid-filter` naming the offending keyword, operator or column with its 1-based position, and only the position at a literal, never a literal's text; a masked field is 403 `filter-masked-field` naming the field.

### D3. Headers are their own list

`MessageDetailView.headers: [{ name, value, encoding: "TEXT"|"BASE64", masked }]` and `MessageSummaryView.headerCount`, built in `BrowsedMessages` from a log record's properties except the `openbroker.*` fixed fields. A value is text when it is valid UTF-8, base64 otherwise. Governance applies to header values as to properties. On a log, the typed property maps no longer carry the headers.

### D4. The tail is a server stream from the log end

- `POST /clusters/{id}/resources/{kind}/{path}/messages/tail` `{ partition?: int, filter?: string }` → `{ ticket }`. It checks `message:read`, parses and guards the filter, and resolves the start: each partition's end offset.
- `GET /clusters/{id}/resources/{kind}/{path}/messages/tail/stream?ticket=…` → `text/event-stream`.
- The ticket store generalises `SqlQueryTicketStore` to `kernel/stream` `StreamTickets` over a `stream_ticket` table (`kind`, owner, payload, expiry; single use, managed store, ADR-0134). Tickets are in the database, so the POST and the GET may land on different replicas; the stream runs where the GET lands. SQL uses the same store.
- `LogTail` polls every second (`rahdar.messages.tail-interval`) from per-partition `next` offsets, at most 200 records per partition per poll, for at most 64 partitions (beyond that the tail is refused with the reason, and one partition can be followed). It decodes, governs and filters each record.
- Frames:
  - `record`: the browse row plus `headers`, `decoded`, `decodedKey`, `key`, `partition`, `position`;
  - `gap`: `{ partition, from, to, lost }` when the log's first offset passed `next` (retention or compaction);
  - `behind`: `{ partition, lag }` while a partition has more new records than one poll reads, and `caughtUp` when it no longer has;
  - `error`: a ProblemDetail; the stream then ends.
- The tail counts toward the per-user stream cap: a user follows at most 5 topics at once on a replica (`UserStreamHub.MAX_STREAMS_PER_USER`), the sixth is a 429 `too-many-streams` frame, and a stopped or disconnected tail gives its slot back. A refusal while opening the stream is the same problem the REST path answers (invalid-filter, filter-masked-field, access-denied, not-found), as an `error` frame. A disconnect stops it with no further broker read. It never joins a group or commits an offset.
- A log tail is complete, not a sample: every record from the start is delivered unless a `gap` says otherwise.

Rejected: the browser polling the browse endpoint (no cap, the filter in the URL, a request per second per tab); reusing `SqlTailPoller` (module cycle, query plans, sampling semantics).

### D5. Produce is previewed, pinned, gated and audited

API:

```
POST /clusters/{id}/resources/{kind}/{path}/messages/produce/preview
POST /clusters/{id}/resources/{kind}/{path}/messages/produce        (202 when held)
```

Request (both; `etag` only on produce):

```json
{ "partition": 3,
  "key":   { "encoding": "NONE|TEXT|JSON|BASE64|REGISTRY", "content": "…", "version": 4, "messageName": "acme.Order" },
  "value": { "encoding": "…", "content": "…", "version": null, "messageName": null },
  "headers": [ { "name": "tenant", "value": "eu", "encoding": "TEXT|BASE64" } ],
  "etag": "…" }
```

`REGISTRY` uses the side's binding (`KafkaSchemaBindings`), and `content` is a JSON object. A side with no binding refuses `REGISTRY`.

Preview response:

```json
{ "topic": "orders", "partitions": 12,
  "partition": { "rule": "EXPLICIT|KEY_HASH|PRODUCER_CHOOSES", "partition": 3 },
  "key":   { "bytes": 12, "encoding": "TEXT", "subject": null, "version": null, "schemaId": null, "messageName": null, "validated": true },
  "value": { "bytes": 340, "encoding": "REGISTRY", "subject": "orders-value", "version": 4, "schemaId": 17, "messageName": null, "validated": true },
  "headers": 2, "etag": "…", "warnings": [] }
```

- Problems: 400 `invalid-record` naming the field (a schema mismatch, bad base64 or JSON, a partition out of range, a header name that is empty or starts with `openbroker.`); 404 when the subject or version is gone; 412 `stale-preview`; 403 without `message:produce`; 400 `send-is-not-produce` when `POST …/messages` (send) targets a Kafka topic.
- The etag is SHA-256 over: topic id, partition count, both bindings, the resolved subject versions, and the encoded key, value and headers. End offsets are not in it: they always move.
- `ProduceService` (feature/messages, not `MessageService`) holds preview and produce; `produce` is `@Gated("message.produce")` and runs through `gate.run`. A record carries at most 64 headers. The run is audited first from what was requested, then re-encodes and re-checks the etag; a record that can no longer be encoded (the partition is gone, a binding moved, the registry rejects it) is a 412 `stale-preview`, audited as failed, and access to `message:produce` is checked before the etag. The etag also covers each header's text or base64 flag. The run then sends with `SendTarget.ToDestination(id, empty, partition)`, the key in `MessageHeaders.key()` and the headers as properties.
- `MessageGatedOperations` registers `message.produce`: no traits (it removes nothing; policies select by type or environment), `ON_APPROVAL`, cluster and environment scope. Display rows: topic, partition rule, key (masked preview), value size and encoding, schema subject and version, header count. `redactedPaths`: `/key/content`, `/value/content` and `/headers/N/value` for N in 0..63 (the gate's redaction takes no wildcard, hence the 64-header cap). The full parameters live only in the held row's sealed payload until it runs or expires. `estimate` returns `Effect(1, "records", etag)`, so an approved request whose etag moved is refused.
- Audit `PRODUCE_RECORD`: params are the topic, the partition rule, the encodings, subject and version, header names, sizes and SHA-256 of key, value and header values, never content. `detail.before` is the end offset of the target partition, or of every partition when the producer chooses; `detail.after` is the landed partition and offset from the send receipt, or "not reported". A send whose confirmation never came is in doubt (ADR-0211).
- Permission `message:produce` (resource scope, label "Produce records"). The operator, team operator and administrator roles hold it; viewer roles do not.

Rejected: registering a schema at produce (out of scope, and a preview would write); storing content in the audit (a secret or PII leak); a `DESTRUCTIVE` trait (it removes nothing).

### D6. MCP

`produce_record` (`MUTATE`): `cluster`, `topic`, `partition?`, `key?`, `value`, `headers?`, `etag?`. Without `etag` it returns the preview and its etag; with it, it produces through `MessageService.produce`, so the permission, gate and audit are the screen's. `send_message` refuses a Kafka topic, naming `produce_record`. `browse_messages` accepts a topic as well as a subscription: its rows carry `partition:offset`, key and header count, `filter` is the SQL WHERE dialect and the page returns the `scan` block, and a `position` of `partition:offset` reads one record. A destination that is not a topic is refused. `produce_record` writes each side as REGISTRY when it has a binding and TEXT otherwise, and takes headers as a JSON object of text values.

### D7. Web

- `ProduceRecord.tsx` (a modal opened from the topic's message view, in place of Send on a log): key and value editors (monospace `Textarea`, an encoding `Select` defaulting from the bindings, the version and message name for a registry side), a headers repeater, an optional partition. **Preview** shows the response as a `DescriptionList`. Confirm is `HoldToConfirm` (no danger tone) labelled "Produce 1 record to <topic>". A 412 says the preview is stale and offers to preview again; a 202 shows the held notice; the outcome names the partition and offset, or says the offset was not reported, or that the send is in doubt, through `notify` and an `aria-live` region.
- `MessagesView` on a log: "Filter (SQL WHERE)" with help naming the columns; the scan `Notice`; a Follow toggle (`useLogTail`: running, paused with N waiting, behind, gap, error; the view keeps the newest 1,000 rows and says so); an Export menu (CSV, JSON) through `exportPage.ts` and `ui/download.ts`, stating that masked values stay masked; a headers count column.
- `MessageDetailPanel`: a Headers section.
- Gating: `useMessageGate(clusterId, 'message:produce', 'Produce records', …)` with `CapabilityGate`; never hidden.
- Motion: tail rows that arrive while following do not animate; rows released by a resume fade in at most 150 ms; the preview block enters with opacity and a 4 px translate, 180 ms, `cubic-bezier(0.23, 1, 0.32, 1)`; reduced motion keeps the fades and drops the translate.

## Risks / Trade-offs

- A rarely matching filter reads up to the scan cap per page. The cap is a setting and the page says what it scanned.
- A busy topic outruns one poll's 200 records per partition; the tail says it is behind rather than calling itself live.
- Hashes of a low-entropy key can be guessed; the key's preview is already governed and the content is not stored.
- JSON Schema records may be encoded without validation where OpenBroker reports `validated=false`; the preview says so.

## Migration Plan

No data migration. The `sql_query_ticket` table is replaced by `stream_ticket` (tickets are short-lived; unredeemed ones are dropped). Kafka send is removed (`!`, `BREAKING CHANGE`).
