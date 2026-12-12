## 1. Artifacts
- [ ] 1.1 Proposal, design, spec deltas, tasks, ADR-0258; `openspec validate --strict`

## 2. Server: ledger
- [ ] 2.1 `ClusterFeatureDef` and requirements in the kernel; `FeatureLedger` evaluation; `FeatureLedgerTest`
- [ ] 2.2 `CapabilityLedger` → `WriteEvidence` with `reset`; credentials/node edit resets it
- [ ] 2.3 Table `cluster_feature_ledger`, repository, owner-only assessment (60 s tier and events), stale, flicker rules, SSE signal
- [ ] 2.4 Catalog: each module declares its features; `FeatureCatalogTest`
- [ ] 2.5 Plugin checks and namespace validation

## 3. Server: API
- [ ] 3.1 `GET /clusters/{id}/features`, `ClusterDetail.features`, `ClusterSummary.features`, redaction
- [ ] 3.2 `POST /clusters/{id}/features/write-evidence/reset` (audited)
- [ ] 3.3 `ClusterFeatures.require` at service entries (409/404); MCP resource
- [ ] 3.4 Remove `/capabilities`, `views`, `versionGates`, `VersionGate`; `BrokerCommands.Command.requires`
- [ ] 3.5 Regenerate `web/openapi.json` and `schema.d.ts`

## 4. Web kernel
- [ ] 4.1 Nav characterisation test on today's main
- [ ] 4.2 `useClusterFeature`, nav and slot `feature`, `FeatureRoute`, `FeatureUnavailable`
- [ ] 4.3 `permissionGate`/`PermissionGate`, `RemedyBlock`; palette group; hotkey toast; node note; mid-session notice; last place
- [ ] 4.4 SDK exports, plugin validation, contract bump

## 5. Web surfaces
- [ ] 5.1 Artemis features and callers
- [ ] 5.2 Kafka features and callers
- [ ] 5.3 RabbitMQ features and callers
- [ ] 5.4 Common features (resources, messages, bulk, transfer, flow, events, SQL, rr) and the target-cluster picker
- [ ] 5.5 Supported features section; remove the old capability ledger and header popover

## 6. Documents and finish
- [ ] 6.1 Rewrite the gating rule and non-negotiable 5; glossary; architecture
- [ ] 6.2 Sweep captures, `ux-reviewer`, fixes
- [ ] 6.3 Archive, PR, review, Sonar, merge, cleanup
