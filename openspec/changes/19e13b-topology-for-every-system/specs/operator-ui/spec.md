## MODIFIED Requirements

### Requirement: Topology states each node's role and health in words

The Topology view SHALL show, for every node of every system, its role, its state, the group it belongs to and its version where reported, with the state in words and colour only as emphasis. An unreachable node SHALL be shown as unreachable. Above the level-of-detail bound the view SHALL say what it is not showing. The view SHALL be operable from the keyboard, SHALL offer the same information as a table, and SHALL teach how to register a cluster when there is none.

#### Scenario: A backup node is labelled
- **WHEN** a cluster has a primary and a backup node
- **THEN** each node is labelled with its role and its pair in words

#### Scenario: The topology as a table
- **WHEN** an operator switches the Topology view to its table
- **THEN** every node, role, group, state, load figure and version shown in the graph is listed

#### Scenario: A rack is labelled
- **WHEN** a Kafka cluster's brokers report racks
- **THEN** each broker is labelled with its rack in words
