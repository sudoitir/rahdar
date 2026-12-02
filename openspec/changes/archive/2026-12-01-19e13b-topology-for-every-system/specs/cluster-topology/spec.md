## ADDED Requirements

### Requirement: Every system's cluster is one topology screen

The system SHALL show the topology of an Artemis, a Kafka and a RabbitMQ cluster on one screen, opened from Observe → Topology, with a health strip in words, a diagram, a panel for the chosen node, a table that states the same facts, and a list of what needs attention. The diagram, the panel, the table and the MCP tool SHALL read one derivation, so they state the same facts. Nothing on the screen SHALL write.

#### Scenario: Kafka brokers by rack

- **WHEN** an operator opens the topology of a Kafka cluster whose brokers report racks
- **THEN** the brokers are grouped by rack, the controller quorum is its own group naming its leader in words, and an edge joins two brokers that hold copies of the same partition

#### Scenario: A copy is out of sync

- **WHEN** a shared partition has a copy out of sync, or no leader
- **THEN** the edge between its brokers is marked in words as out of sync or offline, not by colour alone, and the attention list names the partitions

#### Scenario: RabbitMQ network split

- **WHEN** two RabbitMQ nodes report that they are partitioned from each other
- **THEN** a broken edge between them says so in words, each node's state names the nodes it is partitioned from, and the health strip counts the split

#### Scenario: RabbitMQ federation and shovels

- **WHEN** a RabbitMQ cluster has a federation upstream and a shovel
- **THEN** each remote endpoint is an outside node named by host and port, an arrow carries the link state, and no credential from the link's address is shown, logged or returned

#### Scenario: Artemis keeps its pairs

- **WHEN** an operator opens the topology of an Artemis cluster
- **THEN** each primary and its backup are drawn as a pair with who is serving, and a pair in trouble is stated in words

### Requirement: A load figure is reported or stated as not reported

A node box SHALL show up to three load figures, and the panel SHALL show all of them with their limits. A figure the system does not report SHALL read "Not reported" with its reason, and SHALL never be shown as zero. A figure MAY lie beyond its limit, and SHALL then be stated as it is.

#### Scenario: A system that reports no memory

- **WHEN** a Kafka broker's memory is not reported by the system
- **THEN** its box and panel say "Not reported", the table cell says so, and no zero is drawn

### Requirement: A partial or capped read says so

The screen SHALL say, in words, how many nodes answered of how many are known, when a node did not answer and why, and when edges were left out and how many. A figure from a capped read SHALL be stated as at least what was read.

#### Scenario: One broker does not answer

- **WHEN** one broker of three is unreachable
- **THEN** its box says it was not reached with the reason, the strip says two of three answered, and the cluster is not described as healthy

#### Scenario: More edges than the cap

- **WHEN** a Kafka cluster has more than 200 broker pairs sharing partitions
- **THEN** the diagram draws 200 and says how many it left out, and the table still lists every broker

#### Scenario: An incomplete snapshot says at least

- **WHEN** a Kafka cluster holds more topics than one read describes
- **THEN** the topics and partitions are stated as at least their figures, with the reason

### Requirement: A part the system cannot read stays visible and is never healthy

A part of a cluster the system cannot read SHALL stay visible with the system's reason and SHALL NOT be counted as healthy.

#### Scenario: The quorum cannot be read

- **WHEN** a Kafka cluster's controller quorum cannot be read, as in ZooKeeper mode
- **THEN** the quorum stays on the page, says why, and is not counted as a majority

#### Scenario: Fenced brokers are not reported

- **WHEN** a Kafka cluster is KRaft and older than 4.0 and a broker is fenced
- **THEN** the screen says that a fenced broker is not reported before Kafka 4.0, so its absence is not read as healthy

### Requirement: Every state of the screen has its own presentation

Loading, empty, error with a retry, no permission and withheld names SHALL each have a state of their own, in light and dark.

#### Scenario: No permission

- **WHEN** an operator without cluster read opens the topology address
- **THEN** the navigation row is disabled with its reason and the server refuses the read

#### Scenario: Nothing answered

- **WHEN** no node of a registered cluster answers
- **THEN** the screen says so with the reason and offers to retry, and it does not draw an empty diagram as if the cluster had no nodes

### Requirement: Topic names need the destination permission and MCP reads the topology with the screen's permission

The topology SHALL require `cluster:read`. The partitions that need attention SHALL state their counts to a caller with `cluster:read`, and their topic names SHALL be shown only to a caller who also holds `destination:read`; without it the names SHALL be withheld with a note saying so, and the counts SHALL stay. The MCP tool that reads the topology SHALL require the same `cluster:read`, SHALL return the same facts as the screen, and SHALL be held to the same bound as the screen's read.

#### Scenario: A caller reads the cluster but not its topics

- **WHEN** a caller with `cluster:read` and without `destination:read` reads a Kafka topology
- **THEN** the counts are shown, the topic names are withheld, and a note says the names need `destination:read`

#### Scenario: An assistant reads the topology

- **WHEN** an assistant without `cluster:read` calls the topology tool
- **THEN** the call is refused and nothing is read from the cluster

### Requirement: The diagram follows the cluster without moving

A refresh of the topology SHALL NOT move any box that is still present inside the diagram's frame (a pair's members are placed by a fixed order, never by which one serves), and a node that appears or disappears SHALL be announced in words to assistive technology. The chosen node and the view (graph or table) SHALL live in the address.

#### Scenario: A live refresh

- **WHEN** the cluster's state changes while the screen is open
- **THEN** the changed box updates in place, the others keep their positions, and the chosen node stays chosen

### Requirement: The diagram is operable by keyboard

The diagram SHALL be one tab stop. Arrow keys SHALL move between boxes, Enter SHALL open the panel, and Escape SHALL close it and return focus to the box.

#### Scenario: Keyboard only

- **WHEN** an operator uses only the keyboard
- **THEN** they reach every node, open its panel, read its facts and links, and close it with focus returned
