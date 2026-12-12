## Why

An operator on an old or partly configured cluster meets disabled controls, empty "unavailable" panels and not-found
pages. Rahdar gates in five different ways, and Kafka and RabbitMQ probe the broker on every cluster read. Operators
decided that a feature the cluster cannot do has no menu item and is explained in one place. Classic and Kafka 2.1
support build on it.

## What Changes

- **BREAKING:** one server-side ledger of a cluster's features (state, reason, remedy, per-node detail) replaces
  `GET /clusters/{id}/capabilities`, `ClusterDetail.capabilities`, `ClusterDetail.views` and
  `ClusterSummary.views`. It is assessed by the replica that owns the cluster, stored, and read by every replica.
- A feature the cluster cannot do is not offered: no sidebar row, palette entry, hotkey, slot action, row action or
  option. Its address shows "Not available on this cluster" with the reason and how to turn it on; the palette says
  why it is off here.
- Cluster settings → **Supported features** lists every feature with its state, reason and remedy (a target version, a
  copyable configuration snippet, a broker plugin, or the account's rights).
- A missing permission is still visible and disabled with its reason; an unknown capability is still shown.
- On a partly upgraded cluster a write waits until every node supports it, and a read says which nodes do not report it.
- A refused write can be tried again after the account is fixed (**Allow a new attempt**; a credentials edit also resets it).
- The API and MCP refuse an unavailable feature with the same reason (409 `feature-unavailable`).
- **BREAKING:** web SDK `CapabilityGate`/`gateFor` capability argument become `PermissionGate`/`permissionGate`; nav and slot
  `system`/`view`/`resourceClass` become `feature`; the plugin contract is raised. A plugin may gate its entries on a built-in feature; declaring its own cluster features is a follow-up.
- `VersionGate` and the `broker.xml`-only snippet fields are removed; `BrokerCommands.Command.requires` is a broker version.

## Capabilities

### New Capabilities

### Modified Capabilities

- `broker-capabilities`: the ledger; mixed versions; not applicable; refusal reset.
- `operator-ui`: hidden, not disabled; Supported features; unavailable page; palette; node note.
- `feature-modules`: a feature declares cluster features.
- `mcp-server`: the capabilities resource is the features resource.

## Impact

- Backend: `platform/clusters` (new `features/` package, `CapabilityLedger` → `WriteEvidence`, `ClusterService`,
  `SystemRegistration`, `ClusterKinds`), `platform/broker` (`VersionGate` removed), `kernel/plugin`
  (`FeatureDescriptor`, `Contract`), `platform/mcp`, every module's descriptor. New table `cluster_feature_ledger`
  (expand only).
- Web: `kernel/` (feature, nav, shell gates, slots, plugins validate, sdk), `ui/` (permission gate, remedy block),
  `features/clusters` (Supported features), every feature that reads `capabilities` or declares `system`.
- ADR-0258 amends ADR-0222 and ADR-0244 and supersedes the skip-older-nodes rule of ADR-0142.
