# ADR-0267: A Kafka cluster's features by version come from the driver's assessment alone

- **Status**: accepted
- **Date**: 2026-12-18
- **Deciders**: Mahdi Amirabdollahi
- **Change**: `openspec/changes/121-kafka-features-by-version`
- **Amends**: [ADR-0258](0258-a-clusters-features-come-from-one-ledger.md) (entries carry a cause, the view a mode)

## Context

Rahdar supports Kafka 2.1 and later (OpenBroker 0.21.0). The driver reads every broker's API table and assesses a feature
as available only when every answering broker serves it; an unavailable feature carries a reason, a remedy and a cause
(version, mode or configuration). Rahdar still named one release itself (client quotas, 2.6), did not declare the features
the driver now assesses, and kept one connection per cluster that never read the brokers again, so a cluster upgraded in
place kept its old answer.

## Decision

- Kafka features come from the driver's assessment and the node releases it reports. Rahdar holds no Kafka release number,
  in Java or in the web code.
- A feature is present or absent. Each per-row action is its own ledger feature; there is no reduced form of a screen.
- A ledger entry carries its cause, and the features view states the cluster's metadata mode (KRaft, ZooKeeper, unknown).
  Both are shown in words on Supported features.
- While an entry is missing for a version, the replica that owns the cluster rebuilds its connection, at most once every ten
  minutes and when a node reports a new release, so the next assessment reads the brokers again. A cluster with nothing to
  light up is never rebuilt.
- Rahdar holds no ZooKeeper client, dependency, endpoint or registration field. A ZooKeeper-mode cluster registers through its
  brokers. Tests may start one and reach it through the Admin API only.

## Consequences

- A broker upgraded in place lights its features up within a refresh and one assessment, without registration.
- The ledger no longer names the nodes behind for client quotas: the driver's answer is the oldest broker's, and its remedy
  says to upgrade every broker.
- A rebuild of the connection costs a reconnection every ten minutes per cluster while something is missing for a release.
- An OpenBroker method that re-reads capabilities would replace the rebuild; it is not needed yet.

## Alternatives considered

- **A version table in Rahdar**: it drifts from the driver, and the issue forbids it.
- **A reduced form of a screen on old versions**: a second gating mechanism; ADR-0258 rejected it.
- **A ZooKeeper field or fallback**: Kafka 4 clients cannot reach brokers before 2.1 and nothing may connect to ZooKeeper.
- **Rebuild the connection on every assessment**: a reconnect each minute for every cluster breaks the broker-friendly rule.
