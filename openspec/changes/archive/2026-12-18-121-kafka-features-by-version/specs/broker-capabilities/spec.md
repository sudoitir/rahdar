## ADDED Requirements

### Requirement: A ledger entry states its cause and the cluster its mode

The system SHALL carry on each ledger entry a cause of `version`, `mode` or `configuration` when the driver gives one, and SHALL state on the features view the cluster's metadata mode as `kraft`, `zookeeper` or `unknown`. Supported features SHALL word the cause (a release to reach, a mode, a setting) and SHALL state the mode, and an unknown mode SHALL be shown as unknown.

#### Scenario: A feature needs a release

- **WHEN** a feature is unavailable because brokers lack an API
- **THEN** its entry has cause `version` and Supported features says which release to upgrade every broker to

#### Scenario: A ZooKeeper-mode cluster

- **WHEN** an operator opens Supported features of a ZooKeeper-mode cluster
- **THEN** the page says the cluster runs in ZooKeeper mode and is reached through its brokers, and the quorum entry has cause `mode`

#### Scenario: The mode is not known

- **WHEN** the cluster has not reported its mode
- **THEN** the page says the mode is unknown and does not guess
