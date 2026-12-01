## ADDED Requirements

### Requirement: A RabbitMQ topology draws nodes and links

The Topology view of a RabbitMQ cluster SHALL draw each node with its state, its alarms, the nodes it is partitioned from and the load it reports, and SHALL draw each federation upstream and each shovel source and destination as an outside node with an arrow carrying the link's state. The address of an outside node SHALL carry no credential. Links beyond 500 SHALL be stated as omitted. The Nodes page SHALL NOT exist, and its facts SHALL be in the topology's table and panel.

#### Scenario: A memory alarm

- **WHEN** a RabbitMQ node raises a memory alarm
- **THEN** its box says so in words and its memory figure is shown as it is, even past its limit

#### Scenario: A link address carries a password

- **WHEN** a shovel's address holds a user name and password
- **THEN** neither appears in the topology, the table, the panel, the tool answer or any log
