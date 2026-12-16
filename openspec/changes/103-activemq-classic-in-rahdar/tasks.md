## 1. Message ids are opaque strings (behaviour-neutral)

- [x] 1.1 `String` message ids through platform/broker, feature/messages (and MCP), feature/transfer, feature/bulk, sql and rr edges
- [x] 1.2 `feature/transfer/changes/0002-copied-message-ref.sql` (expand) with dual write and fallback read
- [x] 1.3 Web message id types are strings; tests updated

## 2. Endpoint policy

- [x] 2.1 `EndpointPolicy` with settings and the `endpoint-refused` problem; `EndpointPolicyTest`
- [x] 2.2 Enforced in registration, the Artemis seed path, `NodeStateRecorder.adopt` and `BrokerGateway`
- [x] 2.3 Settings UI rows for the three lists

## 3. One registration flow

- [x] 3.1 `ConnectionCheck.features` through `ClusterFeatureService.preview`; `nodes[].serving`
- [x] 3.2 `RegisterClusterForm`, endpoints sections, `FeaturePreview`; the three old forms removed

## 4. ActiveMQ Classic system

- [x] 4.1 Dependency `openbroker-activemq` at 0.19.0; module, registrar, DTOs, persistence and changelog
- [x] 4.2 Scrape, health, pair key, topology, dead letters, reserved names, browse window
- [x] 4.3 Connection settings (edit) for Classic

## 5. Transfer

- [x] 5.1 `ActiveMqTransferStaging` and `ActiveMqTransferAcceptance`

## 6. Alerts

- [x] 6.1 `NodeLoads`, `NodeLoadCondition`, per-system `SystemRules`, seeded Classic rules

## 7. Documents

- [x] 7.1 ADR-0261, ADR-0262, ADR-0263 (supersedes 0201); `NOTICE`; `CLAUDE.md`; README and About trademark lines
- [ ] 7.2 Docs page for registering ActiveMQ Classic; glossary terms
