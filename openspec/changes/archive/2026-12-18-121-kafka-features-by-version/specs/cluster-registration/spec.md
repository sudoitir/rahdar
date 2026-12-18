## ADDED Requirements

### Requirement: Kafka registration has no ZooKeeper field and states the supported range

The system SHALL register a Kafka cluster by its bootstrap brokers only, SHALL state that Kafka 2.1 and later is supported, and SHALL show the cluster's mode in the Check result before anything is saved.

#### Scenario: Registering an old cluster

- **WHEN** an operator checks a Kafka 2.1 cluster in the registration form
- **THEN** the preview shows its mode and which features will not be offered, and the form has no ZooKeeper field
