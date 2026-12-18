## MODIFIED Requirements

### Requirement: A RabbitMQ topology draws nodes and links

The Topology view of a RabbitMQ cluster SHALL show each node's state, alarms, partitions and load, and each federation upstream and shovel end as an outside tile with a link entry stating its state and direction in words. An outside address SHALL carry no credential, links beyond 500 SHALL be stated as omitted, and the Nodes page SHALL NOT exist.

#### Scenario: A memory alarm

- **WHEN** a RabbitMQ node raises a memory alarm
- **THEN** its tile says so in words and its memory figure is shown as it is, even past its limit

#### Scenario: A link address carries a password

- **WHEN** a shovel's address holds a user name and password
- **THEN** neither appears in the topology, the table, the panel, the tool answer or any log
