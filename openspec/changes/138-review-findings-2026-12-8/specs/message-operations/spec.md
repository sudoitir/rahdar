## ADDED Requirements

### Requirement: A message can be sent to a topic

Send SHALL accept a destination as well as a subscription, in the UI row menu of a destination and through MCP, gated
by `message:send`.

#### Scenario: Send to a Classic topic

- **WHEN** an operator with `message:send` sends a message to `activemq.topic/rd.compat.topic`
- **THEN** the message is sent and the outcome announced

#### Scenario: No permission

- **WHEN** a user without `message:send` opens the topic's row menu
- **THEN** "Send message…" is visible, disabled, with its reason

### Requirement: An address-less move target is checked on the target

A move or copy to a subscription with no destination SHALL require `message:send` on that subscription and SHALL
answer 403 naming it when missing, never "No such cluster".

#### Scenario: Move to a Classic queue without permission

- **WHEN** a caller without `message:send` on `activemq.queue/target` previews a move to it
- **THEN** the answer is 403 naming `activemq.queue/target`

### Requirement: Retry is for dead-letter subscriptions only

Retry SHALL be disabled, with the reason, on a subscription that is not a dead-letter subscription, and the server
SHALL refuse it with `not-dead-letter-subscription` before calling the broker.

#### Scenario: Retry on an ordinary queue

- **WHEN** an operator selects messages on `rd.compat.dlqtest`
- **THEN** Retry is visible and disabled with "rd.compat.dlqtest is not a dead-letter subscription, so it holds none to retry."

#### Scenario: Retry on the Classic DLQ

- **WHEN** an operator retries two messages from `ActiveMQ.DLQ`
- **THEN** the messages return to their origin and the outcome is announced

#### Scenario: A client bypasses the UI

- **WHEN** a client posts a retry for `rd.compat.dlqtest`
- **THEN** the answer is 409 `not-dead-letter-subscription` and no broker call is made

### Requirement: A retry reports every message it did not retry

A retry that leaves messages behind SHALL report them as a partial outcome with the broker's reason.

#### Scenario: Artemis declines one message

- **WHEN** an Artemis retry returns one of two messages and declines the other
- **THEN** the outcome is partial, names the message left behind, and gives the reason

### Requirement: A move goes to the picked subscription

A move SHALL target the picked subscription's own id, never an id built from its destination's name.

#### Scenario: Artemis queue and address differ

- **WHEN** an operator moves two messages to queue `orders.retry` bound to address `orders`
- **THEN** the messages arrive in `orders.retry`

### Requirement: The destination picker fits its dialog

The picker inside a dialog SHALL open above the dialog without clipping, show routing-type filters only where rows
have routing types, show each name on one line with the full name on hover and to assistive technology, and say why
it has no option.

#### Scenario: Classic queues in the Move dialog

- **WHEN** an operator opens Move on a Classic queue
- **THEN** the picker lists the cluster's queues by name, with no routing-type filter

#### Scenario: Nothing the user may send to

- **WHEN** every subscription lacks `message:send` for the user
- **THEN** the picker says none lets them send and that sending needs message:send

#### Scenario: A long name

- **WHEN** a subscription name is longer than the field
- **THEN** it is cut with an ellipsis and its full name is in the tooltip and the option's accessible name

### Requirement: Dialog and toolbar controls read as their action

The send dialog SHALL end with the standard dialog footer and a primary "Send message" button; a group's browse
toolbar SHALL hold its controls on one aligned row, with its helper note beneath.

#### Scenario: Sending a record

- **WHEN** an operator opens Send message on a Kafka topic
- **THEN** the last row holds Cancel and a primary "Send message" with a send icon, aligned to the end

#### Scenario: A consumer group's messages

- **WHEN** an operator opens a group's messages
- **THEN** Follow, Export and Copy to topic share one row and one height, and the helper note is on the line below
