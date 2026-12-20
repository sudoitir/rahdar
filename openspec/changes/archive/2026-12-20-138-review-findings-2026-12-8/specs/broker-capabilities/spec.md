## ADDED Requirements

### Requirement: A successful write is evidence on every system

For a cluster registered by declared nodes, a successful management write SHALL make management write, moving,
copying, deleting and purging messages, managing subscriptions and destinations and closing connections available, as
it does for Artemis, unless a probe established them unavailable.

#### Scenario: After a Classic purge

- **WHEN** an operator purges a Classic queue successfully
- **THEN** the features of the cluster show those capabilities available, not unknown

#### Scenario: A refusal stays

- **WHEN** the probe established `management.write` unavailable
- **THEN** a later success elsewhere does not mark it available

### Requirement: A feature its mode lacks is not applicable

A capability unavailable because of the cluster's mode SHALL be not applicable: hidden from navigation and listed in
Supported features in a group named for the mode, with the reason.

#### Scenario: A ZooKeeper-mode Kafka cluster

- **WHEN** an operator opens Supported features of a ZooKeeper-mode cluster
- **THEN** controller quorum, fenced brokers, eligible leader replicas, share, streams and consumer-protocol groups are under "Not in ZooKeeper mode", each with "Only on KRaft clusters", and none is in the navigation

#### Scenario: Replication stays

- **WHEN** the same cluster is opened
- **THEN** Replication is in the navigation
