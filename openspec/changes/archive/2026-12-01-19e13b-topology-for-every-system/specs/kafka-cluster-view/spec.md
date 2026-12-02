## REMOVED Requirements

### Requirement: One Kafka cluster is a read-only graph

**Reason**: A Kafka cluster is drawn on the one Topology screen every system shares.

**Migration**: Open Observe → Topology. The requirement's content is in `cluster-topology`.

### Requirement: The graph does not trace a message and it is not Flow

**Reason**: The Topology screen writes nothing and traces nothing, for every system.

**Migration**: See "Every system's cluster is one topology screen" in `cluster-topology`.

### Requirement: A part the cluster cannot show stays visible and disabled

**Reason**: The rule holds for every system and is stated once.

**Migration**: See "Partial, capped and unavailable reads are stated" in `cluster-topology`.

### Requirement: Topic names need the destination permission and MCP reads the graph with the screen's permission

**Reason**: The permission and the tool are the topology's, for every system.

**Migration**: Use `describe_topology` in place of `kafka_describe_cluster`. See "Topic names need the destination permission and MCP reads the topology with the screen's permission" in `cluster-topology`.
