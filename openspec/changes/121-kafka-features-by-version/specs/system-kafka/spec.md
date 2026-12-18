## ADDED Requirements

### Requirement: A Kafka cluster shows exactly the features its brokers serve

The system SHALL take every Kafka feature from the OpenBroker driver's assessment of the cluster, which holds a feature available only when every answering broker serves it, and SHALL NOT hold a Kafka release number in its own code. A menu item, row action, control, route or MCP tool for a feature the cluster lacks SHALL be absent, and the cluster's Supported features SHALL list it with the release, mode or setting that would provide it.

#### Scenario: A Kafka 2.1 cluster

- **WHEN** an operator opens a Kafka 2.1 cluster
- **THEN** Client quotas, Transactions, preferred election, replica moves, broker configuration changes, offset deletion and member removal are not offered, and Supported features lists each with the Kafka release it needs

#### Scenario: A mixed cluster

- **WHEN** a cluster has brokers on 2.3 and 2.4
- **THEN** a write that needs 2.4 is unavailable until every broker is upgraded, and the entry names the release

#### Scenario: A feature the cluster lacks is called directly

- **WHEN** a client calls the endpoint or MCP tool of a feature the cluster lacks
- **THEN** the call is refused with 409 `feature-unavailable`, and a caller without `cluster:read` gets no reason

#### Scenario: A permission is missing on a cluster that has the feature

- **WHEN** a user without `quota:write` opens client quotas on a cluster that serves them
- **THEN** the control is visible and disabled with its reason

### Requirement: Change broker configuration, delete group offsets and remove group members are features of their own

The system SHALL declare Change broker configuration, Delete group offsets and Remove group members as write features that rest on the driver's assessment, and SHALL gate the controls, routes and MCP tools that use them.

#### Scenario: A 2.2 cluster

- **WHEN** a cluster serves incremental configuration changes from 2.3 and its brokers are 2.2
- **THEN** a broker or topic configuration change is not offered and is listed under Supported features with release 2.3

### Requirement: A background reader calls no API the cluster lacks

The system SHALL NOT, in a scrape, health check or sampler, call a Kafka API the ledger says the cluster lacks.

#### Scenario: A 2.1 cluster stays healthy

- **WHEN** Rahdar scrapes a Kafka 2.1 cluster
- **THEN** its health is not degraded by an unsupported call and its ledger is not stale

### Requirement: An upgraded cluster lights up without being registered again

The system SHALL read again what a cluster's brokers serve while a feature is missing for a release, at most once every ten minutes per cluster and when a node reports a new release, and SHALL apply an upgrade to the ledger at once.

#### Scenario: Brokers upgraded in place

- **WHEN** every broker of a 2.3 cluster is upgraded to 2.4
- **THEN** within one refresh the replica moves, offset deletion and member removal appear, with no registration

#### Scenario: Nothing to light up

- **WHEN** no feature is missing for a release
- **THEN** the cluster's connection is not rebuilt for this purpose

### Requirement: Rahdar holds no ZooKeeper connection

The system SHALL hold no ZooKeeper client, dependency, endpoint or registration field, and a ZooKeeper-mode cluster SHALL register through its bootstrap brokers and state its mode.

#### Scenario: A ZooKeeper-mode cluster

- **WHEN** an operator registers a ZooKeeper-mode cluster by its bootstrap brokers
- **THEN** it registers, its mode reads ZooKeeper, and the quorum is stated as unavailable for that reason

#### Scenario: A dependency appears

- **WHEN** a ZooKeeper client or a registration field for one is added
- **THEN** `ZooKeeperModeTest` fails
