## ADDED Requirements

### Requirement: A Classic network draws each broker and its links

The topology of a Classic cluster SHALL draw one group per store group and one `network` edge between two brokers
linked by a network bridge, named by its connector, undirected when duplex. A network of two or more brokers with no
link SHALL say that messages do not flow between them.

#### Scenario: A duplex connector

- **WHEN** broker-a has a duplex network connector to broker-b
- **THEN** the topology shows two broker groups and one undirected edge "Network connector a-to-b, duplex"

#### Scenario: No link

- **WHEN** two brokers have no bridge between them
- **THEN** the strip shows "Network links 0" as a warning with the reason "No network link: messages do not flow between these brokers."

#### Scenario: Split brain stays per broker

- **WHEN** both nodes of one store group serve
- **THEN** only that group shows "Two nodes serve one store"

### Requirement: Discovery asks each stored node at every endpoint it has

Topology rediscovery SHALL seed each stored node with all its stored endpoints, data plane included, so a system that
needs a data endpoint to connect is discovered without error.

#### Scenario: Classic rediscovery

- **WHEN** rediscovery runs for a Classic cluster every ten seconds
- **THEN** no "needs an openwire endpoint" failure is logged and the topology is current

#### Scenario: A node that stopped answering

- **WHEN** one stored node does not answer rediscovery
- **THEN** the other nodes are still read and the node is reported unreached
