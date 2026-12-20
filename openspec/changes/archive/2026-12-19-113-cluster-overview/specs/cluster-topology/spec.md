## MODIFIED Requirements

### Requirement: Every system's cluster is one topology screen

The system SHALL show the topology of an Artemis, a Kafka and a RabbitMQ cluster on one screen, opened from Observe → Topology, with a health summary in words, a diagram of grouped tiles, a panel for the chosen node, a table that states the same facts, and a list of what needs attention. The diagram, the panel, the table and the MCP tool SHALL read one derivation, so they state the same facts. Nothing on the screen SHALL write.

#### Scenario: Kafka brokers by rack

- **WHEN** an operator opens the topology of a Kafka cluster whose brokers report racks
- **THEN** the brokers are grouped by rack, the controller quorum is its own band naming its leader in words, and a link between two brokers that hold copies of the same partition is listed in words under the group it concerns

#### Scenario: A copy is out of sync

- **WHEN** a shared partition has a copy out of sync, or no leader
- **THEN** its link is listed in words as out of sync or offline, not by colour alone, and the attention list names the partitions

#### Scenario: RabbitMQ network split

- **WHEN** two RabbitMQ nodes report that they are partitioned from each other
- **THEN** a broken link between them says so in words, each node's state names the nodes it is partitioned from, and the health summary counts the split

#### Scenario: RabbitMQ federation and shovels

- **WHEN** a RabbitMQ cluster has a federation upstream and a shovel
- **THEN** each remote endpoint is an outside tile named by host and port, a link entry carries the link's state and direction, and no credential from the link's address is shown, logged or returned

#### Scenario: Artemis keeps its pairs

- **WHEN** an operator opens the topology of an Artemis cluster
- **THEN** each primary and its backup are a pair group with who is serving and the replication state in words, and a pair in trouble is stated in words

## ADDED Requirements

### Requirement: Topology reads health, figures and attention through the Overview's parts and is not the landing

Topology's health summary, the system's figures and the list of what needs attention SHALL be the same shared parts the cluster's Overview uses, so each reads the same on both. Topology SHALL NOT be the cluster's landing page.

#### Scenario: Topology is not the landing

- **WHEN** an operator opens a cluster's address
- **THEN** the cluster's Overview is shown, and Topology opens only from its own entry, its shortcut or a link

#### Scenario: The same figures as the Overview

- **WHEN** an operator reads the Kafka figures on a cluster's Overview and on its Topology
- **THEN** each figure has the same label, value, floor wording and reason on both
