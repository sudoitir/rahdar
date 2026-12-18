## 1. The 0.21.0 driver

- [ ] 1.1 `openbroker.version` 0.21.0 and a check that no Kafka client is pinned to an older one
- [ ] 1.2 `KafkaRegistrarTest` states the supported range as 2.1 and later

## 2. Features the cluster serves

- [ ] 2.1 Remove `QUOTA_RELEASE`; quota features rest on `kafka.client-quotas` alone
- [ ] 2.2 Declare Change broker configuration, Delete group offsets and Remove group members; ids in Java and web; routes
- [ ] 2.3 Gate every Kafka control, route and MCP tool on its feature; audit the background readers against the ledger
- [ ] 2.4 Ledger tests: a 2.1 map hides each, a 2.4 map shows; 409 route tests; a caller without `cluster:read` sees no reason

## 3. Cause, mode, and lighting up

- [ ] 3.1 `cause` on each entry and `mode` on the features view (regenerate `schema.d.ts`, `docs` if the contract lists it)
- [ ] 3.2 Refresh of what the brokers serve while a feature is missing for a version; bounded to one per ten minutes per cluster
- [ ] 3.3 Test: a feature unavailable, then available, with no registration between

## 4. Web

- [ ] 4.1 Gate the new controls; Supported features words cause and mode; registration preview states mode and range
- [ ] 4.2 vitest for Supported features and the gated controls
- [ ] 4.3 Sweep of the changed screens on a 2.1 cluster and a KRaft cluster, light and dark, every state; `ux-reviewer`

## 5. Real brokers

- [ ] 5.1 Rename the version-named ZooKeeper-mode tests and the helper for what they prove; no test connects to ZooKeeper
- [ ] 5.2 A Kafka 2.1 test: ledger hides what 2.1 lacks, health OK, scrape clean, ledger not stale
- [ ] 5.3 CI: pre-KRaft tests run in one Kafka matrix entry

## 6. Documents

- [ ] 6.1 ADR-0267; pointer from ADR-0233; glossary (cause, mode); docs page on Kafka versions
- [ ] 6.2 QA compose override for a Kafka 2.1 cluster, seeded through Rahdar's API
