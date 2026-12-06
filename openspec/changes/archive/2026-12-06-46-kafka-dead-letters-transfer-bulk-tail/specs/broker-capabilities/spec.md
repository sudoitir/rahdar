## ADDED Requirements

### Requirement: A capability may be not applicable

Each capability row SHALL carry `applicable`. A feature that cannot exist on a system SHALL be shown as not applicable with its reason, and SHALL never be shown as unavailable. A feature the system could offer but this connection cannot SHALL stay unavailable, or unknown until tried. On Kafka, Routing (diverts and bridges) SHALL be the not-applicable row; Move and Delete SHALL be unavailable with the append-only reason; Copy SHALL be unknown until tried.

#### Scenario: Routing on Kafka

- **WHEN** the ledger of a Kafka cluster is read
- **THEN** Routing (diverts and bridges) is not applicable with a reason

#### Scenario: Move and delete on Kafka

- **WHEN** the ledger of a Kafka cluster is read
- **THEN** Move and Delete are applicable and unavailable with the append-only reason

#### Scenario: Artemis is unchanged

- **WHEN** the ledger of an Artemis cluster is read
- **THEN** every row is applicable
