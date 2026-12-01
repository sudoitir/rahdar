## REMOVED Requirements

### Requirement: The cluster view shows brokers and the controller quorum

**Reason**: The Cluster page is removed; a Kafka cluster is shown on the Topology screen.

**Migration**: Open Observe → Topology. A broker's own configuration is one link from its panel.

## ADDED Requirements

### Requirement: The topology shows a Kafka cluster's brokers

The Topology view of a Kafka cluster SHALL show each broker with its rack, advertised address, whether Rahdar reaches it, the partitions it leads, the replicas it holds and those out of sync or offline. An unreachable broker SHALL be stated in words, with the rest still shown. Each broker's panel SHALL link to its own configuration.

#### Scenario: A broker is down

- **WHEN** one broker of three is unreachable
- **THEN** it is shown as unreachable with the cluster's reason, and the partitions whose replicas it holds are counted as under-replicated or offline

#### Scenario: A broker's own settings

- **WHEN** an operator follows a broker from its panel to its configuration
- **THEN** that broker's settings open, and the way back returns to the topology

### Requirement: The topology shows the controller quorum honestly

The Topology view of a Kafka cluster SHALL show the controller quorum with its mode, its leader, its voters, their lag and whether it has a majority. On a ZooKeeper-mode cluster it SHALL show the quorum as unavailable with the reason and SHALL NOT count it as healthy. On a KRaft cluster older than 4.0 it SHALL state that a fenced broker is not listed.

#### Scenario: A ZooKeeper-mode cluster

- **WHEN** an operator opens the topology of a ZooKeeper-mode cluster
- **THEN** the brokers are shown with their edges, and the quorum says the controller is kept in ZooKeeper and cannot be read

#### Scenario: The quorum loses its majority

- **WHEN** fewer than a majority of the quorum's voters are caught up
- **THEN** the quorum says it has no majority, and the strip says so
