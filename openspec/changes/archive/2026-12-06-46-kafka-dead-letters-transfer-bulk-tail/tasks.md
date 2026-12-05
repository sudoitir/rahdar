## 1. SDK and capabilities (backend)

- [ ] 1.1 Raise `openbroker.version` to 0.16.0 (first commit). Add `applicable` to the per-driver findings, the ledger and MCP `CapabilityEntry`; `system/kafka` contributes the Routing (diverts and bridges) not-applicable row; tighten the Move and Delete reasons. Tests: `CapabilityLedgerTest`, the Kafka access test, `ClusterControllerTest`.
- [ ] 1.2 `ClusterView.views` derived from the system's declarations (dead-letter extension, copy verb). Test: `ClusterViewsTest` per system.

## 2. Log engine (backend)

- [ ] 2.1 Baseline edits: `transfer_run.engine`, `transfer_run.purpose`, nullable node columns, `transfer_log_cursor`; `SchemaLintTest`. Commit marked `!` with `BREAKING CHANGE:` (recreate the database).
- [ ] 2.2 `BrokerRelay` log link positioned by partition and offset, no staging. Test: `BrokerRelayLogTest`.
- [ ] 2.3 `LogTransferService` preview (freeze ends, targets, partition rule, findings, plan hash) and the controller dispatch; problems `append-only`, `different-system`, `masked-source`, `stale-preview`, `action-unavailable`, 404 for an invisible target. Tests: `LogTransferServiceTest`, `TransferControllerTest`.
- [ ] 2.4 `LogCopyRunner`: batches, cursor, pacing, in-doubt, missing, stop, resume, per-batch permission check. Test: `LogCopyRunnerTest`.
- [ ] 2.5 Gate (`transfer.execute` version bump, `OperationScope` naming both clusters) and audit (before, after, one event per cluster, no content). Tests: `GateCoverageTest`, `LogTransferAuditTest`.

## 3. Dead letters (backend)

- [ ] 3.1 `dead_letter_mapping` in the messages baseline; mapping endpoints and suggestions, audited, `dead-letter:manage`. Tests: `DeadLetterControllerTest`, `SchemaLintTest`.
- [ ] 3.2 `KafkaDeadLetterDestinations` from the `DEAD_LETTER` attribute into `DeadLetterCache`; `DlqService` unions cache and mappings; `DeadLetterDestination` gains `source`, `origins`, `depth`, `redrivenThrough`, `mappingId`. Test: `DlqServiceTest`.
- [ ] 3.3 `KafkaDeadLetterOrigins` and the re-drive purpose (grouping, unresolved, watermark, `redrive-overlap`). Tests: `KafkaDeadLetterOriginsTest`, `LogTransferServiceTest`.

## 4. Follow and MCP (backend)

- [ ] 4.1 Prove and fix Follow on `rabbitmq.stream` through `LogTailController`, `LogTails`. Test: `LogTailStreamTest`.
- [ ] 4.2 `copy_records` MCP tool; raise the budget in `McpToolSchemaBudgetTest` with a comment. Tests: `McpToolSchemaBudgetTest`, the messages MCP tool test.

## 5. Web (parallel to 2 to 4, against the contract in design.md)

- [ ] 5.1 Regenerate `web/openapi.json` and `kernel/api/schema.d.ts`; hooks in `features/transfer/api.ts` and `features/messages/api.ts`.
- [ ] 5.2 Nav items by `view`; the capability ledger shows Not applicable with its reason. Tests: `feature.test`, ledger test.
- [ ] 5.3 `DeadLettersView` Kafka variant: source badge, origins, depth, re-driven-through, empty state, the map form with validate-on-blur, suggestions, Re-drive. Test: `DeadLettersView.kafka.test.tsx`.
- [ ] 5.4 `LogCopyDialog`: target cluster and topic, selection summary, findings, partition rule, `HoldToConfirm` naming the count, held-by-gate state; the "Copy to topic…" selection action; disabled Move and Delete with the reason. Test: `LogCopyDialog.test.tsx`.
- [ ] 5.5 Run view with per-partition rows, in-doubt notice, stop and resume, return unavailable with its reason. Test: `TransferRunLog.test.tsx`.
- [ ] 5.6 Follow switch on RabbitMQ streams with the estimated-end status. Test: `MessagesView.rabbitmq.test.tsx`.

## 6. Documents and QA

- [ ] 6.1 ADR-0242, ADR-0243, ADR-0244; docs pages; glossary entries "dead-letter topic", "re-drive" and "in-doubt batch".
- [ ] 6.2 Sweep scenes in `web/scripts/sweep/kafka.ts` and the RabbitMQ stream Follow scene; open and review the captures, light and dark, axe and overflow.
- [ ] 6.3 Archive the change, PR, review, `ci-ok` green, Sonar with no bug or vulnerability, merge.
