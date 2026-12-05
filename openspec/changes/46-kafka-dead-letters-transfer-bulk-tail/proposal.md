## Why

On a Kafka cluster an operator cannot see dead letters, re-drive them, copy records between topics or clusters, or see which capabilities a log lacks and why. The SDK marked copy unavailable together with move and delete, the Dead letters and Transfers views are listed only for Artemis, and an incident on Kafka sends the operator to the command line. OpenBroker 0.16.0 reproduces a record exactly across connections, declares copy on topics and partitions, and reports a share group's dead-letter topic.

## What Changes

- **Dead letters on Kafka.** The Dead letters view lists each dead-letter topic with its source (declared by the broker, or mapped by an operator), the topics it collects for, its depth and the span re-driven so far. An operator maps a dead-letter topic to its origin topics (audited, `dead-letter:manage`); name patterns are only suggestions until confirmed.
- **Re-drive** previews records grouped by the topic each came from (resolved per record by header, then by the mapping) and copies them there. Records are never removed from the dead-letter topic. A second re-drive of the same span warns.
- **Copy to topic.** Copy selected records, or a range by offset or time (optionally with the WHERE filter), to another topic on the same cluster or on another Kafka cluster. The run is a previewed, press-and-hold, gate-able, audited cursor over pinned offsets, at least once, with an in-doubt batch that is reported. Move and delete on a log are refused with the append-only reason.
- **Follow on RabbitMQ streams**, proved and fixed.
- **Capabilities.** The ledger gains `applicable`. Routing (diverts and bridges) is "not applicable" on Kafka with its reason. Move and Delete stay available-to-ask but UNAVAILABLE with the append-only reason.
- **Navigation.** A view is listed by what the cluster's system declares (`views` on the cluster payload), so Dead letters and Transfers appear for Artemis and Kafka.
- **MCP:** `copy_records`, a dry run by default, gated like the REST route.
- **BREAKING:** the transfer and messages baseline changesets are edited (`transfer_run.engine`, `transfer_run.purpose`, nullable node columns, `transfer_log_cursor`, `dead_letter_mapping`). Operators recreate the database (ADR-0192). `transfer.execute` gate operation version is bumped.
- OpenBroker moves to 0.16.0.

## Capabilities

### New Capabilities

- none

### Modified Capabilities

- `dlq-management`: Kafka dead-letter topics, mappings, origins, re-drive and watermark.
- `message-transfer`: the log engine, cross-cluster copy, permissions, gate, audit.
- `message-operations`: move and delete on a record show the append-only reason; copy to topic.
- `broker-capabilities`: `applicable`; routing not applicable on a log.
- `system-kafka`: declared views and the copy verb.
- `system-rabbitmq`: Follow on a stream, with the estimated end stated.
- `operator-ui`: a view listed by a declared view.
- `mcp-server`: `copy_records`.

## Impact

- Backend: `feature/transfer` (`LogTransferService`, `LogCopyRunner`, controller dispatch), `feature/messages` (`DlqService`, `DeadLetterController`, mappings), `platform/broker` (`BrokerRelay` log link), `platform/clusters` (`applicable`, `views`), `system/kafka` (`KafkaDeadLetterDestinations`, `KafkaDeadLetterOrigins`, routing row), `platform/mcp`, the messages and transfer baseline changesets.
- Web: `features/messages`, `features/transfer`, the capability ledger, nav, generated `schema.d.ts`.
- ADR-0242 (dead-letter topic: declared or mapped; re-drive is a copy; amends ADR-0239), ADR-0243 (a log transfer is a cursor over pinned offsets, at least once), ADR-0244 (a view listed by what the system declares; amends ADR-0222).
- Depends on OpenBroker 0.16.0.
