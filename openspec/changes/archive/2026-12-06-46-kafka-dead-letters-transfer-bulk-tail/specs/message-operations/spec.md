## ADDED Requirements

### Requirement: Move and delete on a log record state the append-only reason

On a Kafka topic, single-record Move and Delete SHALL stay visible and disabled with the append-only reason, reachable by keyboard. Copy to topic SHALL be offered for the selected records and for a range, confirmed by press and hold naming the count.

#### Scenario: Disabled with reason

- **WHEN** an operator selects a record on a Kafka topic
- **THEN** Move and Delete are disabled and the reason is reachable from a focusable control

#### Scenario: Copy confirmed by hold

- **WHEN** an operator copies three selected records
- **THEN** the confirmation names 3 records and arms only on hold

#### Scenario: Attempted move through the API

- **WHEN** a move is requested on a log record
- **THEN** the answer is `append-only`
