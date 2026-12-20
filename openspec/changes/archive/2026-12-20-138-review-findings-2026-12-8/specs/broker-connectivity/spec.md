## ADDED Requirements

### Requirement: Clock offsets skip nodes without management

The clock-offset job SHALL skip a node that has no management URL and SHALL leave its offset unknown.

#### Scenario: A Kafka cluster

- **WHEN** the clock-offset job runs over a Kafka cluster
- **THEN** it succeeds, and Kafka nodes show no clock offset rather than 0
