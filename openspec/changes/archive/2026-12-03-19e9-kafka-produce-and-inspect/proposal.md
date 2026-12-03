## Why

Browsing a Kafka topic picks a partition and an offset or a time, and it never joins a group. The filter on that browse is disabled. An operator still cannot produce a record from the console, cannot see a record's headers on the browse, cannot follow a topic or a partition live, and cannot export the page they are reading. Sending a message addresses a queue, and on a topic it sends no key, no partition and no serde. The SQL console remains the query product.

## What Changes

- **Produce a record** to a Kafka topic with a key, a value, headers, an optional partition and a chosen encoding per side: none, text, JSON, base64, or the schema-registry serde the side is bound to. The registry serde writes against the subject's registered schema (its latest version, or a chosen one) and never registers one (OpenBroker 0.15.0).
- Produce has a **preview** that changes nothing: the partition rule in words, the sizes, the schema subject and version, and any refusal naming the field. An etag pins the preview, a stale one is refused, confirm is press and hold, the approval gate holds it where a policy selects `message.produce`, and the audit records the end offset before and the landed offset after, with sizes and hashes and never the content.
- **Produce is its own permission**, `message:produce`. A role without it sees Produce disabled, with the reason.
- **BREAKING:** sending a message to a Kafka topic through `POST …/messages` or the MCP `send_message` tool is refused, naming Produce. Queues and RabbitMQ streams keep Send.
- **Record headers** are shown on browse as their own list, as text or base64, governed like properties. They no longer appear among the typed properties.
- **Filter a log browse** with the SQL console's WHERE dialect, evaluated by Rahdar over what a page reads, within a scan cap. The page states what it scanned and where the next page resumes. The dialect gains the `key`, `partition` and `offset` columns. A filter on a masked field is refused, naming the field.
- **Follow a topic or one partition live** from the log end, over a server stream, without joining a group: decoded, governed and filtered, with pause, a gap notice when retention removed records between polls, and a notice when the tail falls behind.
- **Export the browsed page** as CSV or JSON, carrying exactly the governed rows shown.
- **MCP:** `produce_record` returns the preview and its etag, and produces only with that etag, under the same permission, gate and audit. `browse_messages` accepts a filter on a log.
- OpenBroker moves to 0.15.0.

## Capabilities

### New Capabilities

- none

### Modified Capabilities

- `message-operations`: produce, record headers, filtered log browse, live tail, export.
- `system-kafka`: browse and produce read and write the record through the bound serde.
- `sql-console`: the filter dialect is shared with browse and tail, and gains `key`, `partition` and `offset`.
- `mcp-server`: `produce_record` and the browse filter on a log.
- `authorization`: `message:produce`.

## Impact

- Backend: `feature/messages` (produce, filter, tail, headers, MCP), `feature/sql` (uses the moved filter core and the shared stream tickets), `kernel/stream` (stream tickets), `platform/broker` (record encoder seam), `system/kafka` (encoder), the security baseline changeset (role seeding), a Liquibase changeset for the stream-ticket table.
- Web: `features/messages` (produce dialog, filter field, follow, export, headers), generated `schema.d.ts`.
- ADR-0240 (produce safety) and ADR-0241 (log filter and tail).
- Depends on OpenBroker 0.15.0 (`SchemaCatalog.encode` against a registered schema).
