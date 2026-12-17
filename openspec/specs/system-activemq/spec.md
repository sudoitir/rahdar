# system-activemq Specification

## Purpose

Manages Apache ActiveMQ Classic, a single broker or a shared-store pair declared node by node, through the broker SDK: who serves is asked of every node, the shared screens work on it, and what Classic cannot do is listed under Supported features.

## Requirements

### Requirement: An ActiveMQ Classic broker or shared-store pair is a managed system

The system SHALL manage ActiveMQ Classic through its driver, from nodes the operator declares, each with an OpenWire URL and a Jolokia URL.

#### Scenario: A pair is registered

- **WHEN** an operator registers two nodes of one shared store
- **THEN** the cluster holds both nodes, one serving and one standby

#### Scenario: A node without Jolokia

- **WHEN** a declared node has no Jolokia URL
- **THEN** the form says that every node is asked who is live, and the request is refused

### Requirement: The live broker is found by asking each node

The system SHALL learn which node serves by asking every node on every scrape, never from the registration, and SHALL raise the critical split-brain state when two nodes of one store both serve.

#### Scenario: Failover

- **WHEN** the serving node stops and the standby takes the lock
- **THEN** the next scrape shows the former standby serving, and the topology shows it

#### Scenario: Two live brokers on one store

- **WHEN** both nodes of a pair report that they serve
- **THEN** the cluster is critical, the Split-brain alert fires, and registration of such a pair is refused

### Requirement: What Classic cannot do appears only under Supported features

The system SHALL hide every screen, control and MCP tool for a feature Classic does not have and SHALL list it, with the reason, under the cluster's Supported features.

#### Scenario: Expiry by hand

- **WHEN** an operator opens a Classic queue's messages
- **THEN** no Expire action is shown, and Supported features lists expiry with its reason

### Requirement: Classic's browse is marked as a window

The system SHALL say, when the broker bounded a browse, that the page is a window of the queue, with the broker's limit and the setting that widens it.

#### Scenario: A long queue

- **WHEN** an operator browses a Classic queue longer than the broker's browse page size
- **THEN** the page says it shows a window of the first messages, names `maxBrowsePageSize`, and the total stays exact
