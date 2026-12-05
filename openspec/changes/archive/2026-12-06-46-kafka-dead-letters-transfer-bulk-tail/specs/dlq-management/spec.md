## ADDED Requirements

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
