## MODIFIED Requirements

### Requirement: A shared-store pair with two live brokers is not registered

The system SHALL refuse to register an ActiveMQ Classic cluster whose check found two serving nodes that share one
store, with the problem `two-serving-nodes`. Two serving nodes with different stores SHALL be registered as a network.

#### Scenario: Two live at registration

- **WHEN** both nodes of one declared store serve
- **THEN** Check reports the failure `two-serving`, naming both nodes, and Save is refused

#### Scenario: Two independent brokers

- **WHEN** broker-a and broker-b each have their own store and both serve
- **THEN** Check passes with the topology "Network of 2 brokers" and Save registers the cluster

## ADDED Requirements

### Requirement: Each Classic node declares its message store

The registration and connection forms SHALL show, for each node when there are two or more, a "message store" choice:
"Its own store" (the default) or "Shared with <node>". A choice naming a node no longer in the list SHALL be reported
on that node and cleared when fixed. The form SHALL state the resulting topology in words.

#### Scenario: Declaring a standby

- **WHEN** an operator sets node 2's message store to "Shared with broker-a1"
- **THEN** the summary reads "Shared-store pair" and the request sends one store group for both nodes

#### Scenario: Renaming the primary

- **WHEN** the operator renames broker-a1 after node 2 chose it
- **THEN** node 2 shows "broker-a1 is no longer in this list. Choose another node, or Its own store." until it is fixed

#### Scenario: A store group held by one node

- **WHEN** a client sends a `storeGroup` that no other node holds
- **THEN** the request is refused 400 with a field error on that node and nothing is stored

### Requirement: A Classic check states the topology

The check of a Classic connection SHALL label its topology: "Single broker", "Shared-store pair", "Shared-store group
of n nodes", "Network of n brokers", or "Network of n brokers, k with a shared-store standby".

#### Scenario: A network with one pair

- **WHEN** a1 and a2 share a store and b1 has its own
- **THEN** Check reports "Network of 2 brokers, one with a shared-store standby"
