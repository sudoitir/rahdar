## ADDED Requirements

### Requirement: A dead-letter destination carries its resource class

A system's default dead-letter names SHALL be listed with the resource class the system gives them, so a dead-letter
queue is listed as a queue with its depth and a dead-letter address as an address with its queues.

#### Scenario: The Classic DLQ

- **WHEN** `ActiveMQ.DLQ` holds two messages on a Classic cluster
- **THEN** Dead letters lists `activemq.queue/ActiveMQ.DLQ` with one subscription and depth 2, not `activemq.topic`

#### Scenario: Artemis unchanged

- **WHEN** an Artemis cluster has `DLQ` with two queues
- **THEN** Dead letters lists the address `DLQ` with both queues, as before
