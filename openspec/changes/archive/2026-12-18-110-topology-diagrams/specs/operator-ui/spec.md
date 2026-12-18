## MODIFIED Requirements

### Requirement: Topology states each node's role and health in words

The Topology view SHALL show, for every node of every system, its role, state, group and version where reported, with the state in words and colour only as emphasis. An unreachable node SHALL be shown as unreachable. A diagram of reduced tiles SHALL say so and point to the panel and table. The view SHALL be keyboard operable, offer a table, and teach registration when there is no cluster.

#### Scenario: A backup node is labelled
- **WHEN** a cluster has a primary and a backup node
- **THEN** each node is labelled with its role and its pair in words

#### Scenario: The topology as a table
- **WHEN** an operator switches the Topology view to its table
- **THEN** every node, role, group, state, load figure and version shown in the diagram is listed

#### Scenario: A rack is labelled
- **WHEN** a Kafka cluster's brokers report racks
- **THEN** each broker is labelled with its rack in words

#### Scenario: A large cluster says what it reduces
- **WHEN** the diagram draws compact tiles or cells for a cluster of more than 24 nodes
- **THEN** the view says that tiles are reduced and points to the panel and the table for the full figures
