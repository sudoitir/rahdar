## Context

ADR-0258's ledger already hides what a cluster cannot do, from the driver's `Assessment` map and node releases.
OpenBroker 0.21.0 (ADR-0051 there) reads every broker's API table, assesses a feature as available only when every
answering broker serves it, and adds `cause` (version, mode, configuration) to an `Assessment`. Findings in Rahdar:

1. `KafkaModule.QUOTA_RELEASE` names release 2.6, a version table beside the driver's own.
2. The driver assesses `kafka.broker-config-write` (2.3), `kafka.group-offset-delete` (2.4) and
   `kafka.group-member-removal` (2.4), which no Rahdar feature declares. `kafka.transacted-offsets` has no Rahdar path and
   is not declared.
3. `KafkaAccess.probe()` returns what the connection read once. Rahdar keeps one connection per cluster, so a broker
   upgraded in place is never seen again until the connection is rebuilt.

## Decisions

- **One source.** Ledger entries come from the driver's assessment and the node releases it reports. No release number in
  Java or web code. The ledger's `MinVersion` requirement stays for other systems; Kafka declares none.
  *Trade-off:* a `MinVersion` named the nodes behind; the driver's assessment is the oldest broker's, and its remedy says
  "Upgrade every broker to Kafka X", so the cause is kept and per-node naming for quotas goes.
- **No reduced form.** A feature is present or absent. Each per-row action is its own feature, so a screen shrinks by hiding
  the action.
- **Mode is a fact on the view,** not a feature: `mode` is `kraft`, `zookeeper` or `unknown`, from the driver's
  `kafka.cluster_mode`. An entry's `cause` is `version`, `mode`, `configuration` or absent; the remedy text stays the
  driver's.
- **Refresh.** The assessment tick, on the owning replica, asks `BrokerGateway` to rebuild a cluster's connection when
  its ledger holds an UNAVAILABLE or UNKNOWN entry with cause `version`, and the last rebuild was more than ten minutes ago.
  It also rebuilds when a node reports a new release. A cluster with nothing to light up is not reconnected. If this proves
  unsound, OpenBroker gets a re-read method and is released first.
- **Background readers** call no API the ledger says a cluster lacks. A 2.1 cluster stays healthy and its ledger fresh.
- **ZooKeeper.** No dependency or registration field; `ZooKeeperModeTest` fails if one appears. Tests that start a
  ZooKeeper-mode cluster reach it through its brokers.

## API contract

`GET /api/v1/clusters/{clusterId}/features` adds `mode` (string or null) to the view and `cause` (string or null) to each
entry. Both are nullable and additive. A caller without `cluster:read` gets neither reasons nor hosts, as today. A hidden
feature's write returns 409 `feature-unavailable`; no new problem type.

## Risks

- Rebuilding a connection drops its pooled clients; one per ten minutes per cluster, only while something can light up.
- More controls may be found ungated; each becomes its own feature.

## Migration

None. The ledger's JSON gains fields; the previous release ignores them.
