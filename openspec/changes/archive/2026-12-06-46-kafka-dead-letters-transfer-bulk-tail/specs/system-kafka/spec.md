## ADDED Requirements

### Requirement: Kafka declares its views and the copy verb

The Kafka system SHALL declare the views `dead-letters` and `transfers` (from its dead-letter extension and its copy verb), copy on topics and partitions, and share-group dead-letter topics where the broker version reports them. Copy SHALL reproduce each record exactly, including duplicate and binary headers, null values and tombstones.

#### Scenario: Views are declared

- **WHEN** a Kafka cluster payload is read
- **THEN** `views` lists `dead-letters` and `transfers`

#### Scenario: Older broker

- **WHEN** the broker version does not report the share-group dead-letter topic
- **THEN** no broker-declared topic is listed and mappings still work

#### Scenario: Exact copy

- **WHEN** a record with duplicate and non-UTF-8 headers is copied
- **THEN** the target record has the same headers in order, key, value and tombstone-ness
