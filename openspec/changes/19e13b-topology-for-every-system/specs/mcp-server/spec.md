## ADDED Requirements

### Requirement: One topology tool reads the same topology as the screen

The MCP server SHALL offer `describe_topology` for any cluster, requiring `cluster:read`, returning the same facts as the Topology screen under the same bound. It SHALL replace the Kafka-only cluster tool.

#### Scenario: An assistant reads a RabbitMQ topology

- **WHEN** an assistant with `cluster:read` calls `describe_topology` for a RabbitMQ cluster
- **THEN** it receives the nodes, alarms, splits and links the screen shows, with no link credential

#### Scenario: The old tool is gone

- **WHEN** an assistant lists the tools
- **THEN** `kafka_describe_cluster` is not among them
