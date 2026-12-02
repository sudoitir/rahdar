## Why

An operator reads a cluster as a picture first. Artemis has one: HA pairs, who is serving, which pair is in trouble, a panel per node and the same facts as a table. Kafka has a plainer diagram on a page of its own, and RabbitMQ has only a table of nodes. Three systems give three ways to find out what a cluster looks like and what is wrong with it.

## What Changes

- One Topology screen for every system, under Observe → Topology: a health strip in words, a diagram, a panel for the chosen node, a table that states the same facts, and what needs attention.
- Kafka: brokers grouped by rack, the controller quorum, and an edge between brokers that hold copies of the same partition, marked when copies are out of sync or offline. **Removes** the Kafka Cluster page and `GET …/kafka/cluster`.
- RabbitMQ: nodes, a network split as a broken edge, memory and disk alarms, and federation and shovel endpoints as outside nodes with the link state. **Removes** the Nodes page.
- Artemis: the same screen as today on the shared canvas, with load figures added.
- Each node box shows up to three load figures when OpenBroker reports them (release 0.14.0). One that is not reported says so and is never zero.
- One neutral server read, `GET /clusters/{id}/topology/graph`, feeds the screen, its table, its panel and the MCP tool `describe_topology`, which **replaces** `kafka_describe_cluster`.
- Live: the Kafka and RabbitMQ scrapes publish the `topology` stream topic when the graph changes, and a refresh never moves a box inside the diagram's frame.
- ADR-0234 supersedes ADR-0233.

## Capabilities

### New Capabilities

- None.

### Modified Capabilities

- `cluster-topology`: The topology is one screen for every system with a health strip, load figures, a cap and states.
- `kafka-cluster-view`: Removed. Its requirements move into `cluster-topology`.
- `system-kafka`: The cluster view requirement becomes a topology requirement.
- `system-rabbitmq`: A RabbitMQ topology draws nodes and links.
- `mcp-server`: One topology tool.
- `operator-ui`: Topology states every system's nodes in words.

## Out of scope

Queue leaders per RabbitMQ node, heap memory, any write from the diagram, and the shared diagram part that plugins use.

## Depends on

- `19e13-kafka-cluster-view` (archived), whose honesty rules carry over.
- OpenBroker 0.14.0 (node load measures, OpenBroker ADR-0041).

## Execution

Inline lead, a backend and a web implementer once the contract in `design.md` is fixed, and a reviewer on the PR for the credential redaction and for anything that writes.

## Impact

Topology API, the Kafka and RabbitMQ modules, the web Topology screen, MCP, the generated client.
