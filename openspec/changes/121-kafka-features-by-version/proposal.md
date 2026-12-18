## Why

Rahdar supports Kafka 2.1 and later, and a feature exists only on some releases. The OpenBroker driver (0.21.0) now
assesses what every broker of a cluster serves, from the APIs the brokers answer, and says which release, mode or
setting would provide what is missing. Rahdar still names one Kafka release in its own code (client quotas, 2.6), does
not declare the features the driver now assesses (configuration writes, consumer group deletion), and
never reads the brokers again after the first probe, so a cluster upgraded in place keeps its old answer. An operator of an
older cluster should see an honest, smaller console, and an upgraded one should light up by itself.

## What Changes

- **Kafka features come from the driver's assessment alone.** The one release Rahdar named (client quotas) is
  removed; the web code holds no version. The ledger says why a feature is missing: a release to reach, a mode, or a
  setting.
- **New ledger features**: Change topic and broker configuration, Delete consumer groups, and Controller quorum (which
  states the mode). Each control, route and MCP tool that needs them is hidden or refused (409) when a cluster lacks them;
  background readers do not call an API a cluster lacks. Member removal has no Rahdar path and is not declared.
- **Cause and mode.** A ledger entry's remedy carries the driver's cause (version, mode, configuration), and the features
  view states the cluster's metadata mode (KRaft, ZooKeeper, unknown), read from the controller quorum's entry. Supported
  features words both.
- **An upgraded cluster lights up without being registered again.** While a feature is missing for a release, the
  replica that owns the cluster has every replica read what the brokers serve again, at most every ten minutes. The
  connection and its notification stream stay; only its Admin client is replaced.
- **No ZooKeeper anywhere in Rahdar**, shown by a test: no dependency, no registration field. A ZooKeeper-mode cluster
  registers through its brokers and states its mode. Tests that start a ZooKeeper-mode cluster are named for what they
  prove and reach it through the Admin API only.
- **Real-broker legs** for Kafka 2.1 and 2.8 (ZooKeeper mode) and for 3.9 and the newest (KRaft); the pre-KRaft legs run
  once on each pull request.
- Raises OpenBroker to 0.21.0.

## Impact

- Backend: `system/kafka` (module declaration, background readers), `platform/clusters` (ledger view, connection
  refresh), `platform/broker` (gateway). Web: Supported features, registration preview, the gated controls.
- API: `GET /clusters/{id}/features` gains `mode` and an entry `cause` (additive). No database change.
- CI: the Kafka shard pins the pre-KRaft tests to one matrix entry.
- ADR-0267; amends ADR-0258.
