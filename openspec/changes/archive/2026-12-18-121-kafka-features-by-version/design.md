## Context

ADR-0258's ledger already hides what a cluster cannot do, from the driver's `Assessment` map and node releases.
OpenBroker 0.21.0 (ADR-0051 there) reads every broker's API table, assesses a feature as available only when every
answering broker serves it, and adds `cause` (version, mode, configuration) to an `Assessment`. Findings in Rahdar:

1. `KafkaModule.QUOTA_RELEASE` names release 2.6, a version table beside the driver's own.
2. The driver assesses `kafka.broker-config-write` (2.3) and `kafka.group-offset-delete` (2.4), which no Rahdar feature
   declares: a topic or broker configuration change needs the first, and deleting a consumer group the second.
   `kafka.group-member-removal` and `kafka.transacted-offsets` have no Rahdar path (Rahdar never disconnects a group's
   members) and are not declared.
3. `KafkaAccess.probe()` returns what the connection read once. Rahdar keeps one connection per cluster, so a broker
   upgraded in place is never seen again until the connection is rebuilt.

## Decisions

- **One source.** Ledger entries come from the driver's assessment and the node releases it reports. No release number in
  Java or web code. The ledger's `MinVersion` requirement stays for other systems; Kafka declares none.
  *Trade-off:* a `MinVersion` named the nodes behind; the driver's assessment is the oldest broker's, and its remedy says
  "Upgrade every broker to Kafka X", so the cause is kept and per-node naming for quotas goes.
- **No reduced form.** A feature is present or absent. Each per-row action is its own feature, so a screen shrinks by hiding
  the action.
- **Mode is a fact on the view.** `mode` is `KRaft`, `ZooKeeper` or null (unknown), read from the controller quorum's
  ledger entry: a quorum there is KRaft's, a quorum missing for its mode is ZooKeeper's, anything else is not guessed.
- **Cause** is a field of an entry's remedy: `version`, `mode` or `configuration`, taken from the driver's
  `Assessment.cause`. It is a field and not a new kind of remedy, because the ledger is stored as JSON and the previous
  release reads it during a rolling upgrade: a kind it does not know fails to read, an unknown field does not. A mode
  is stored with the kind `CONFIGURATION` and the cause `mode`. A cause with no remedy text gives a remedy with empty text.
- **Refresh.** The assessment tick, on the owning replica, publishes a signal when its ledger holds an UNAVAILABLE or UNKNOWN
  entry with a remedy of kind `VERSION` and the last one was more than ten minutes ago. Every replica, the sender included,
  then has its held connection read its brokers again (`ClusterConnection.reconfigure` with its own spec: a new Admin
  client, the answers dropped; the connection and its notification stream stay). Only Kafka's connection keeps such an
  answer, so only Kafka is asked. A cluster with nothing to light up is not asked. If this proves unsound, OpenBroker gets a
  re-read method and is released first.
- **Background readers** call no API the ledger says a cluster lacks. A 2.1 cluster stays healthy and its ledger fresh.
- **ZooKeeper.** No dependency or registration field; `ZooKeeperModeTest` fails if one appears. Tests that start a
  ZooKeeper-mode cluster reach it through its brokers.

## API contract

`GET /api/v1/clusters/{clusterId}/features` adds `mode` (string or null) to the view and `cause` (string or null) to each remedy. Both are additive. A caller without `cluster:read` gets neither reasons nor hosts, as today. A hidden
feature's write returns 409 `feature-unavailable`; no new problem type.

## Risks

- A re-read replaces each replica's Admin client and reads every broker's API table, once per ten minutes per cluster, for as long as a feature is missing for a release.
- More controls may be found ungated; each becomes its own feature.

## Migration

None. The ledger's JSON gains fields; the previous release ignores them.
