# dlq-management Specification

## Purpose

Defines the dead-letter management view: how Rahdar learns which
addresses are dead-letter and expiry targets for a cluster, how it presents the
queues on those addresses across nodes, and how an operator replays messages out
of them safely.

## Requirements

### Requirement: Dead-letter and expiry addresses are discovered from broker settings

The system SHALL determine a cluster's dead-letter and expiry addresses by reading the broker's address settings (`getAddressSettingsAsJSON`) on the scrape's discovery tier, never by matching names against a pattern, and SHALL keep the last addresses read. The DLQ view and the estate overview SHALL read those kept addresses without reading the broker. When the settings have never been read, the view SHALL say so rather than guess from names.

#### Scenario: Addresses come from settings

- **WHEN** the DLQ view is opened for a cluster whose address settings define a dead-letter address
- **THEN** that address and its queues are listed

#### Scenario: Unreadable settings are stated, not guessed

- **WHEN** the broker's address settings have never been read
- **THEN** the view reports that the dead-letter configuration is unavailable and lists nothing inferred from names

#### Scenario: Opening the view does not read the broker

- **WHEN** the DLQ view is opened
- **THEN** its addresses come from the last discovery read, and no settings read is sent to a broker

### Requirement: DLQ queues are shown with per-node depth

The system SHALL list, for each discovered dead-letter or expiry address, the
queues on that address with their message depth per logical node, drawn from the
cached queue state.

#### Scenario: Depth per node

- **WHEN** a dead-letter queue exists on two nodes of a logical node
- **THEN** the row shows the queue's depth for each node

### Requirement: Replay from a DLQ is preview-gated and capped

The system SHALL offer replaying the messages of a dead-letter queue back to
their original addresses as a by-filter retry, subject to the same dry-run
preview, bulk cap, and audit rules as any other bulk mutation. The view SHALL
also link to the message browser for that queue.

#### Scenario: Replay all runs a previewed retry

- **WHEN** an operator chooses "replay all" on a dead-letter queue
- **THEN** a dry-run count is shown first and the retry is audited when run

#### Scenario: Replay over the cap requires override

- **WHEN** the replay count exceeds the bulk cap
- **THEN** the operator must confirm the override exactly as for any other bulk
  mutation

### Requirement: DLQ operations require the same permission as the message path they use

Viewing the DLQ SHALL require read permission at the cluster's scope. Replaying
messages from the DLQ, including replay-all, SHALL require the same write
permission the underlying move or retry operation requires.

#### Scenario: Replay-all requires write permission

- **WHEN** a user without write permission on a cluster attempts a DLQ
  replay-all
- **THEN** the request is rejected

### Requirement: A Kafka dead-letter topic is declared by the broker or mapped by an operator

The Dead letters view of a Kafka cluster SHALL list each dead-letter topic with its source (`broker` or `operator`), the topics it collects for, its depth and the span re-driven through, per partition. Broker-declared topics SHALL come from the discovery cache without reading a broker when the view opens. Names SHALL never be guessed: a topic matching a naming pattern SHALL be offered as a suggestion and listed only after an operator confirms a mapping.

#### Scenario: Declared topic comes from discovery

- **WHEN** a share group declares a dead-letter topic and the view is opened
- **THEN** it is listed with source broker and no broker is read

#### Scenario: A suggestion is not listed

- **WHEN** a topic named `orders.dlt` exists and no mapping does
- **THEN** the view does not list it and the suggestions endpoint offers it

#### Scenario: Empty Kafka cluster

- **WHEN** a Kafka cluster has no declared or mapped dead-letter topic
- **THEN** the view explains that Kafka has no broker-wide dead-letter topic and offers Map a dead-letter topic

#### Scenario: Unreachable is not empty

- **WHEN** the discovery read has never succeeded
- **THEN** the view says the configuration is unavailable and lists nothing inferred

### Requirement: An operator maps a dead-letter topic

Mapping a dead-letter topic to one or more origin topics SHALL need `dead-letter:manage`, SHALL check that every named topic exists on the cluster, and SHALL be audited. Removing a mapping SHALL never change a topic.

#### Scenario: A mapping is audited

- **WHEN** an operator with `dead-letter:manage` maps `orders.dlt` to `orders`
- **THEN** the mapping is listed with source operator and a `DEAD_LETTER_MAP` audit event exists

#### Scenario: Missing permission

- **WHEN** a caller without `dead-letter:manage` maps a topic
- **THEN** the request is refused with 403 and nothing is stored

#### Scenario: Unknown topic

- **WHEN** an origin names a topic that does not exist
- **THEN** the request is refused with `unknown-topic` naming the field

### Requirement: Re-drive copies a dead letter to the topic it came from

A re-drive SHALL resolve each record's target in order: `openbroker.origin.topic`, `kafka_dlt-original-topic`, `__connect.errors.topic`, the mapping's origin when it has exactly one. A record with none SHALL be counted as unresolved and not sent. Records SHALL never be removed from the dead-letter topic and SHALL keep their dead-letter headers. The preview SHALL group records by target topic.

#### Scenario: Origin by header

- **WHEN** a record carries `kafka_dlt-original-topic: orders`
- **THEN** the preview lists it under `orders` with resolution HEADER

#### Scenario: Single-origin mapping

- **WHEN** a record has no origin header and its mapping has one origin
- **THEN** it is listed under that origin with resolution MAPPING

#### Scenario: Unresolved is counted, not sent

- **WHEN** a record has no header and the mapping has two origins
- **THEN** it is counted as unresolved and the run never sends it

#### Scenario: The source is untouched

- **WHEN** a re-drive finishes
- **THEN** the dead-letter topic has the same records and offsets

### Requirement: The re-drive watermark advances only over a whole range

The per-partition `redrivenThrough` offset SHALL advance only when a run over a whole range finishes. A preview overlapping an earlier run SHALL carry the WARN `redrive-overlap`, which SHALL be acknowledged and is not a refusal.

#### Scenario: Whole range advances

- **WHEN** a run over a partition's full range is DONE
- **THEN** `redrivenThrough` equals the run's pinned end

#### Scenario: A selection does not advance

- **WHEN** a run over selected ids is DONE
- **THEN** `redrivenThrough` is unchanged

#### Scenario: Overlap warns

- **WHEN** a preview covers offsets already re-driven
- **THEN** it carries `redrive-overlap` and executing without acknowledging it is refused
