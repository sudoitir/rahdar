## MODIFIED Requirements

### Requirement: Browse and SQL show the record

Browse and a SQL result for a Kafka topic SHALL show a decoded key or value as the record when the registry can decode it. A key or value that cannot be decoded SHALL stay visible with the reason. Producing a record SHALL encode a side bound to a registry serde against the subject's registered schema, its latest version or one the operator names, without registering a schema, and the record SHALL read back on browse as the record that was produced.

#### Scenario: Browse shows the record

- **WHEN** an operator browses a value whose schema id the registry has
- **THEN** the page shows the decoded record, not the wire bytes

#### Scenario: SQL shows the same record

- **WHEN** an operator queries that value in the SQL console
- **THEN** the result shows the decoded record

#### Scenario: Nothing matches

- **WHEN** an operator browses a value the registry cannot decode
- **THEN** the value is shown undecoded with the reason

#### Scenario: A tombstone is no-schema-id

- **WHEN** an operator browses a tombstone
- **THEN** the decoded field is `no-schema-id` and is not an empty record

#### Scenario: A produced record reads back

- **WHEN** an operator produces a value through the topic's Avro binding against version 4 of its subject
- **THEN** browsing the landed offset shows the same record decoded with version 4's schema id, and the subject still has the versions it had
