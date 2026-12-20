## REMOVED Requirements

### Requirement: An ActiveMQ Classic broker or shared-store pair is a managed system

**Reason**: A Classic network of brokers is now one managed cluster too, so the requirement no longer covers every
case it must.

**Migration**: Replaced by "An ActiveMQ Classic broker, shared-store pair or network of brokers is a managed system".
A cluster registered as a pair keeps working unchanged.

## ADDED Requirements

### Requirement: An ActiveMQ Classic broker, shared-store pair or network of brokers is a managed system

The system SHALL manage ActiveMQ Classic through its driver, from nodes the operator declares, each with an OpenWire
URL, a Jolokia URL and a message store: its own, or shared with another declared node. Nodes that share a store SHALL
be one broker with a standby; nodes with different stores SHALL be brokers of one network.

#### Scenario: A pair is registered

- **WHEN** an operator registers two nodes, the second sharing the first's store
- **THEN** the cluster holds both nodes, one serving and one standby

#### Scenario: A network is registered

- **WHEN** an operator registers broker-a and broker-b, each with its own store, and both serve
- **THEN** the cluster is registered with both brokers serving and no split-brain state

#### Scenario: A node without Jolokia

- **WHEN** a declared node has no Jolokia URL
- **THEN** the form says that every node is asked who is live, and the request is refused

### Requirement: Every broker of a network is read and acted on

On a Classic network, health, scrape, the resource views, browse, send, lifecycle actions and the transfer node lists
SHALL cover every broker, and a node-scoped action SHALL run on the broker it names.

#### Scenario: A queue on the second broker

- **WHEN** an operator purges a queue that lives on broker-b
- **THEN** the purge runs on broker-b and the audit names broker-b

#### Scenario: One broker unreachable

- **WHEN** broker-b does not answer
- **THEN** the views show broker-a's resources and say that broker-b did not answer, naming it

### Requirement: A Classic dead-letter queue is listed as a queue

The Classic dead-letter queue SHALL appear in Dead letters as the queue it is, with its subscription and depth.

#### Scenario: ActiveMQ.DLQ holds two messages

- **WHEN** `ActiveMQ.DLQ` holds two messages
- **THEN** Dead letters lists `activemq.queue/ActiveMQ.DLQ` with depth 2
