## ADDED Requirements

### Requirement: Discovery keeps each cluster's destination names and dead-letter destinations
On each discovery tick, the scrape SHALL record, for each cluster:
- the name and kind of every destination, through the system's batched listing;
- the dead-letter and expiry destinations, where the system has them.

It SHALL remove the names that are gone. A failed read SHALL keep the last rows and record the failure. These reads SHALL go through the same per-node rate limiter as every other scrape read.

#### Scenario: A new topic becomes findable
- **WHEN** a topic is created on a Kafka cluster
- **THEN** after the next discovery tick its name is recorded for that cluster

#### Scenario: A deleted destination is removed
- **WHEN** an address is deleted from an Artemis cluster
- **THEN** after the next discovery tick its name is no longer recorded

#### Scenario: A failed read keeps the last names
- **WHEN** the discovery read of a cluster fails
- **THEN** the names recorded before are kept, and the failure is recorded
