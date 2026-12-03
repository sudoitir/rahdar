## 1. Filter core and columns

- [x] 1.1 Move the WHERE-only filter core from `feature/sql` into `feature/messages`: `FilterAst`, `MessageFilterParser`, `MessagePredicate`, `PredicateText` and `FilterGovernance`. SQL uses them through its existing dependency. Tests: `MessageFilterParserTest`, `MessagePredicateTest`, `SqlQueryParserTest`, `ModularityTest`.
- [x] 1.2 Add the `key`, `partition` and `offset` columns on a log. `props.<name>` reads a header's decoded value, and `key` is guarded like a property. Tests: `MessagePredicateTest`, `FilterGovernanceTest`.

## 2. Filtered log browse and headers

- [x] 2.1 `MessageService.browseLog` with a filter: scan cap (`rahdar.messages.log-filter-scan-cap`, default 5,000), shared round-robin across partitions, the `scan` block, `filterDialect`, and the resume after the scanned offsets. `BrokerMessages` no longer passes a filter on a log. Problems `invalid-filter` and `filter-masked-field`. Test: `MessageServiceLogFilterTest`.
- [x] 2.2 Headers: `MessageDetailView.headers` and `MessageSummaryView.headerCount` from `BrowsedMessages`, excluding `openbroker.*`, governed, and removed from the typed properties on a log. Test: `BrowsedMessagesTest`.

## 3. Live tail

- [x] 3.1 `kernel/stream` `StreamTickets` over a `stream_ticket` table replacing `sql_query_ticket` (managed store, single use, owner-bound). SQL streams use it. Tests: `StreamTicketsTest`, the SQL stream controller test, `SchemaLintTest`.
- [x] 3.2 `LogTail` and `LogTailController`: start at the log end, poll per partition, `record`, `gap`, `behind`, `caughtUp` and `error` frames, the 64-partition refusal, the per-user stream cap, and stopping on disconnect. Never joins a group. Test: `LogTailTest`.

## 4. Produce

- [x] 4.1 Raise `openbroker.version` to 0.15.0. Add `platform/broker/RecordEncoder` and `system/kafka/KafkaRecordEncoder` over `SchemaCatalog.encode` with `EncodeOptions`: none, text, JSON, base64 and registry. Test: `KafkaRecordEncoderTest`.
- [x] 4.2 Preview and produce endpoints, the etag, `@Gated("message.produce")`, `MessageGatedOperations` (no traits, redacted content, `Effect(1, records, etag)`), and the audit `PRODUCE_RECORD` with before and after and no content. In-doubt outcome. Tests: `MessageServiceProduceTest`, `GateCoverageTest`.
- [x] 4.3 The `message:produce` permission in the catalogue and the built-in roles. Test: `BuiltInRolesCoverageTest`.
- [x] 4.4 Refuse send to a Kafka topic (`send-is-not-produce`) in the controller and the service, and remove the Kafka send path. Test: `MessageControllerTest`, or its equivalent.
- [x] 4.5 One Kafka Testcontainers round trip: produce through a registry binding, then browse the landed offset decoded, with no new subject version. Test: `KafkaProduceRealBrokerTest`.

## 5. MCP

- [x] 5.1 `produce_record` (preview without an etag, produce with one), the `send_message` refusal on Kafka, and `filter` on `browse_messages` for a log. Tests: `MessagesMcpActionToolsTest`, `McpToolSchemaBudgetTest` (budget raised only as far as needed, with a comment).

## 6. Web

- [ ] 6.1 Regenerate `web/openapi.json` and `kernel/api/schema.d.ts`. Add the hooks to `features/messages/api.ts`.
- [ ] 6.2 `ProduceRecord.tsx` in place of Send on a log: the key, value and headers form, the preview, hold to confirm, the stale, held, in-doubt and refused outcomes, and the disabled reason without `message:produce`. Test: `ProduceRecord.test.tsx`.
- [ ] 6.3 The filter field labelled by dialect, the scan notice, and filtered-empty with clear. Remove `SELECTOR_REFUSAL`. Test: `MessagesView.partitioned.test.tsx`.
- [ ] 6.4 Follow with `useLogTail`: running, paused with records waiting, behind, gap, error, and the row cap stated. Tests: `useLogTail.test.ts` and the view test.
- [ ] 6.5 Export as CSV and JSON of the governed rows (`exportPage.ts`), the header count column, and the Headers section in `MessageDetailPanel`. Tests: `exportPage.test.ts`, `MessageDetailPanel.test.tsx`.
- [ ] 6.6 Screenshot sweep of the produce dialog, the filtered browse, Follow and the headers, in light and dark at desktop widths, with axe. Captures reviewed and fixed.

## 7. Documents

- [ ] 7.1 ADR-0240 and ADR-0241. Glossary terms: produce, follow (tail), scan, gap. Docs for browsing, filtering, following and producing on a topic. Test: `DocumentationTest` where it applies.
