## ADDED Requirements

### Requirement: Capture is offered on Artemis, RabbitMQ and ActiveMQ Classic

Capture SHALL be offered on Artemis, RabbitMQ and ActiveMQ Classic, and not on Kafka, whose retained log is searched
directly. Each system SHALL capture through its own mechanism (Artemis a divert into a bounded queue, RabbitMQ a
bounded capture stream bound like the queue, Classic a consumer queue on the broker's mirror topic), and the preview
SHALL name its broker objects. Capture SHALL stay armed only from Message index settings, after a dry run, by
press-and-hold, audited first.

#### Scenario: The RabbitMQ preview names its bindings

- **WHEN** an operator previews capture for a quorum queue bound to two exchanges
- **THEN** the preview names the capture stream, its size and age bounds, and the two bindings with their keys and arguments, on that cluster

#### Scenario: Kafka offers no capture

- **WHEN** an operator opens the Message index settings of a Kafka cluster
- **THEN** no capture is offered, and the Supported features list says that a Kafka topic is searched from its retained log

### Requirement: RabbitMQ capture follows the queue's bindings and states what it cannot copy

A RabbitMQ capture SHALL bind its stream to each source exchange of the queue with the queue's keys and arguments,
follow binding changes on every reconcile, and state that a default-exchange publish straight to the queue is not
copied. It SHALL read from an offset Rahdar stores and report a gap to the stream's first offset as loss. It SHALL be
refused when another user's read permission on the virtual host matches the stream's name.

#### Scenario: A default-exchange publish is named as a blind spot

- **WHEN** a search reads captured rows of a RabbitMQ queue
- **THEN** the coverage states that messages published to the default exchange straight to that queue are not captured

#### Scenario: A binding added later is followed

- **WHEN** a new binding is added to a captured queue
- **THEN** the next reconcile adds the matching binding to the capture stream

#### Scenario: A truncated stream reports its loss

- **WHEN** the capture stream was truncated past Rahdar's stored offset while Rahdar was stopped
- **THEN** the capture reports the number of messages lost in the gap

#### Scenario: A cluster-wide capture resumes where it was

- **WHEN** another node begins serving a capture that reads one log for the whole cluster
- **THEN** it resumes from the offset kept on the subscription and stores no message twice, and when the tap is removed the offset is cleared so a re-created stream is read from its start

#### Scenario: A pattern is read in the cluster's own wildcards

- **WHEN** an index subscription or capture pattern is set on a RabbitMQ or ActiveMQ Classic cluster
- **THEN** capture, retention and coverage match it with that system's wildcard rules, as a search of the same name does

#### Scenario: A readable capture stream is refused

- **WHEN** another user's read permission on the virtual host would match the capture stream
- **THEN** capture is refused, naming that user and the permission change that would restrict it

### Requirement: ActiveMQ Classic capture never blocks a producer

A Classic capture SHALL be armed only when the broker mirrors the queue and the holding queue reports no producer
flow control; otherwise it SHALL be refused, naming the condition and the configuration that provides it. When the
holding queue's depth exceeds the ring size, the system SHALL remove it, mark the capture degraded and report loss
from then.

#### Scenario: Mirroring is off

- **WHEN** an operator previews capture for a Classic queue whose mirror topic does not exist
- **THEN** capture is refused, saying the broker does not mirror the queue and showing the configuration that turns mirroring on

#### Scenario: Flow control would block producers

- **WHEN** the Classic holding queue reports producer flow control on
- **THEN** capture is refused, naming the policy entry that turns it off for the holding queue

#### Scenario: An overflowing holding queue is removed

- **WHEN** the holding queue's depth exceeds the ring size
- **THEN** the holding queue is removed, the capture reads degraded, and the loss is reported from that time

## MODIFIED Requirements

### Requirement: The captured copy is protected on the broker

A capture queue or stream holds a complete copy of its source's traffic. The system SHALL restrict access to Rahdar's
own broker identity where the broker lets it set or check access (Artemis security settings, RabbitMQ virtual host
permissions), and SHALL NOT create one it could not restrict there. Where the broker reports no access configuration
(ActiveMQ Classic), the preview and the status SHALL say so and show the configuration that restricts it.

#### Scenario: The capture queue is restricted at creation

- **WHEN** a capture tap is installed on Artemis
- **THEN** access to the capture queue is restricted to Rahdar's broker identity as part of the same installation

#### Scenario: Unverifiable access is stated

- **WHEN** an operator previews capture on an ActiveMQ Classic cluster
- **THEN** the preview says that the broker does not report who may read the holding queue, and shows the authorization entry that restricts it
