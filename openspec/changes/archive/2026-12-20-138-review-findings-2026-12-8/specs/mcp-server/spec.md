## ADDED Requirements

### Requirement: MCP send, create and move work on Classic

`send_message` SHALL accept a destination; `produce_record` on a non-Kafka cluster SHALL point to `send_message`;
`create_destination` and `create_subscription` SHALL work on Classic; a move to an address-less target SHALL be checked
on the target.

#### Scenario: Send to a topic

- **WHEN** a key with `message:send` calls `send_message` on `activemq.topic/rd.compat.topic`
- **THEN** the message is sent

#### Scenario: produce_record on Classic

- **WHEN** a key calls `produce_record` on a Classic topic
- **THEN** the refusal names the Kafka-only tool and points to `send_message`

#### Scenario: Create a Classic queue

- **WHEN** a key calls `create_subscription` for `activemq.queue/jobs` with no destination
- **THEN** the queue is created, and its dry run said it would be

#### Scenario: A key without the grant

- **WHEN** a key without `message:send` on the target dry-runs a move to `activemq.queue/target`
- **THEN** the tool answers a permission refusal naming the target, not "No such cluster"
