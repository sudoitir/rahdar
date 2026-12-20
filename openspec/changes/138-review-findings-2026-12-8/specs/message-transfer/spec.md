## ADDED Requirements

### Requirement: Transfers work between Classic and Artemis

A transfer SHALL preview and run with a Classic queue as source or target, to and from Artemis, on the node the
operator chose.

#### Scenario: Artemis to Classic

- **WHEN** an operator transfers messages from Artemis `ExpiryQueue` to Classic queue `orders` on broker-a
- **THEN** the preview names broker-a and the queue, and the run delivers them there

#### Scenario: Classic to Artemis

- **WHEN** an operator transfers messages from a Classic queue to an Artemis queue
- **THEN** the run completes and each node's outcome is shown

### Requirement: A target node is eligible by its system

A transfer target node SHALL be selectable when its system can receive the transfer on it: on Kafka every reachable
broker, on the others a node with a live manageable endpoint. An ineligible node SHALL be shown disabled with its
reason. Target clusters SHALL be those that can take a queue transfer (the `transfers.queues` feature); Kafka is not
offered as a queue-transfer target.

#### Scenario: Kafka target

- **WHEN** an operator picks Kafka Stage as the target cluster
- **THEN** broker-1, broker-2 and broker-3 are selectable

#### Scenario: Artemis node without management

- **WHEN** an Artemis node has no live manageable endpoint
- **THEN** it is disabled with the reason, and a run naming it is refused `transfer-node-unmanaged`

### Requirement: Copy to topic accepts what the dialog sends

Confirming a copy to a topic SHALL succeed with the body the dialog sends; an unreadable request body SHALL be refused
`invalid-request` naming the field, and logged with the path and field but never the body.

#### Scenario: Copy from a Kafka group's row

- **WHEN** an operator previews and confirms "Copy to topic…" from a group's row menu
- **THEN** the records are copied, the audit records the run, and no "Failed to read request" appears

#### Scenario: A malformed body

- **WHEN** a client sends `override: "yes"`
- **THEN** the answer is 400 `invalid-request` naming `override`, and the log names the field

### Requirement: A row without a destination is labelled by its name

A transfer or move picker row whose subscription has no destination SHALL be labelled by the subscription's own name.

#### Scenario: Classic target queues

- **WHEN** an operator picks Classic broker-a as a transfer target
- **THEN** the target list shows each queue by name and offers no routing-type filter
