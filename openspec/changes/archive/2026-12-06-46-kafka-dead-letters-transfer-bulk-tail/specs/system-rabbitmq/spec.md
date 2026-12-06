## ADDED Requirements

### Requirement: Follow works on a stream

The Messages view of a RabbitMQ stream SHALL offer Follow from the stream end over a server stream. On RabbitMQ 4.x with no committed offset the end SHALL be stated as an estimate.

#### Scenario: Follow a stream

- **WHEN** an operator turns on Follow on a stream
- **THEN** new messages appear as they arrive

#### Scenario: Estimated end

- **WHEN** the stream has no committed offset on 4.x
- **THEN** the status says the end is an estimate

#### Scenario: Not offered on a queue

- **WHEN** an operator opens a classic queue
- **THEN** Follow is not offered
