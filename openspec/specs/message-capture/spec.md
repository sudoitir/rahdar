# message-capture Specification

## Purpose
Defines complete message capture: an opt-in, per-queue tap that copies every message routed
to an address into a Rahdar-owned, bounded queue so that the SQL Console, the message index
and request-reply correlation observe what actually passed through rather than what happened
to still be sitting on a queue when Rahdar last looked.

## Requirements

### Requirement: Capture is opt-in, per queue, and never a side effect

The system SHALL NOT capture any message unless an operator has created a capture
subscription naming the queue. Running a query, browsing a queue, tailing a queue, or
registering a cluster SHALL NOT create one.

Creating, modifying or deleting a capture subscription SHALL require a permission distinct
from the one that governs Rahdar's own settings, because capture mutates the broker. It
SHALL be audited, naming the queue, the retention period and the operator.

#### Scenario: No subscription means no broker mutation

- **WHEN** an operator queries or tails a queue that has no capture subscription
- **THEN** no divert, capture queue, address setting or security setting is created on any broker

#### Scenario: Creating a capture subscription is audited

- **WHEN** an operator creates a capture subscription
- **THEN** an audit record is written naming the queue, the retention period and the operator, before the broker is contacted

### Requirement: Capture states its full blast radius before it can be armed

The interface that creates a capture subscription SHALL state, before it can be confirmed:
the broker objects that will be created and on which nodes; that Rahdar will store complete
message bodies for the chosen retention period; and how the capture will be removed.

Where the estate is configuration-managed, the system SHALL show the equivalent broker
configuration for an operator who would rather apply it permanently themselves.

#### Scenario: The operator is told what will be created

- **WHEN** an operator opens the capture creation dialog
- **THEN** it names the divert, the bounded capture queue, the address setting and the security setting that will be created, and the nodes they will be created on

#### Scenario: The configuration equivalent is offered

- **WHEN** an operator opens the capture creation dialog
- **THEN** the equivalent permanent broker configuration is shown alongside the runtime action

### Requirement: Capture never blocks, pages or grows a broker

The capture queue SHALL be bounded to a fixed number of messages, and the capture address
SHALL be configured to drop rather than block, page or fail when that bound is reached.

The system SHALL NOT be capable of causing a broker to block a producer, page to disk, or
grow without limit as a consequence of capture, whether or not Rahdar is draining the queue.

#### Scenario: An undrained capture queue stays bounded

- **WHEN** Rahdar stops draining a capture queue and messages continue to be routed to the source address
- **THEN** the capture queue discards its oldest messages and the broker continues to accept and route production traffic unaffected

#### Scenario: Production routing is unaffected by capture

- **WHEN** a message is routed to a captured address
- **THEN** it is delivered to its original destinations exactly as it would have been without capture

### Requirement: Loss is measured and reported, never silent

Where the system cannot record every captured message — because the capture queue dropped
messages, because Rahdar could not keep up, or because a configured ingest rate limit was
reached — it SHALL report the estimated number not recorded, per subscription.

A capture subscription that is losing messages SHALL be reported as degraded rather than as
healthy.

#### Scenario: Dropped messages are counted

- **WHEN** a capture queue drops messages because it reached its bound
- **THEN** the subscription reports an estimate of how many messages were not recorded

#### Scenario: Sustained loss is visible as degradation

- **WHEN** a subscription is persistently unable to record everything routed to its address
- **THEN** it is presented as degraded, with the cause named, rather than as an active healthy capture

### Requirement: Capture is per node and survives failover

A capture subscription SHALL be asserted on every live node of its cluster, and SHALL report
its state per node rather than as a single aggregate.

When a node becomes live that does not carry the tap — including a backup promoted by
failover — the system SHALL install the tap on it without operator action, and SHALL record
the period during which that node was live and uncaptured.

#### Scenario: A promoted backup is captured

- **WHEN** a backup is promoted to live and does not carry the capture tap
- **THEN** the system installs the tap on it and the subscription reports that node as captured

#### Scenario: The gap created by failover is recorded

- **WHEN** a node was live for a period during which it carried no tap
- **THEN** that period is recorded as uncovered for that node, and a query reaching into it is told so

#### Scenario: Per-node state is reported

- **WHEN** the tap is installed on one node of a cluster and refused on another
- **THEN** the subscription reports both outcomes with the reason for the refusal, rather than a single combined status

### Requirement: Capture is address-scoped and says what that means

A capture tap observes messages as they are routed to an address, before they are
distributed to the queues bound to that address. Where an address has more than one bound
queue, the system SHALL state that captured rows record what was routed to the address and
do not record which of its queues received them.

The system SHALL NOT present an address-scoped capture as though it were a per-queue record.

#### Scenario: A multicast address states its scope

- **WHEN** a query returns captured rows for a queue bound to an address with more than one queue
- **THEN** the result states that the rows record what was routed to the address, not what that queue received

### Requirement: Capture refuses rather than silently capturing nothing

Where a condition on the broker would cause the tap to observe no messages or to create an
unsafe object, the system SHALL refuse to install the tap and SHALL name the condition.

This SHALL include, at minimum: an existing exclusive divert on the source address, which
would route messages away before the capture tap sees them; and the absence of authority to
restrict access to the capture queue.

#### Scenario: An exclusive divert is refused with its reason

- **WHEN** an operator captures an address that already carries an exclusive divert
- **THEN** the request is refused, naming the exclusive divert and explaining that it would route messages away before capture sees them

#### Scenario: Capture is refused when it cannot be secured

- **WHEN** Rahdar lacks the authority to restrict access to the capture queue on a node
- **THEN** capture is refused on that node with the reason and the configuration that would grant it, and no capture queue is created there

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

### Requirement: Capture is bounded in what it stores as well as what it observes

A captured message body larger than the configured per-message limit SHALL be stored
truncated and marked as truncated, and SHALL NOT be transferred to Rahdar in full.

A capture subscription SHALL be bounded by a stored-size limit as well as by a retention
period, and SHALL report what it currently holds against both. What a subscription holds,
enforces its size limit against, removes on delete, and ages out by retention SHALL be the
rows captured for the addresses it covers. This SHALL hold even where an address's name
differs from the names of the queues bound to it.

Changing a live subscription's bounds or filter SHALL take effect on the broker. The capture
objects SHALL be re-created with the new values, the change SHALL be audited with the old and
new values, and the gap SHALL be recorded.

#### Scenario: An oversized body is truncated, not streamed

- **WHEN** a captured message's body exceeds the configured per-message limit
- **THEN** it is stored truncated and marked as truncated

#### Scenario: A subscription reports both bounds

- **WHEN** an operator views a capture subscription
- **THEN** it reports the messages and bytes held against both its retention period and its size limit

#### Scenario: A multicast address's footprint is counted

- **WHEN** a subscription captures a multicast address whose bound queues have different names from the address
- **THEN** its reported holdings, size-limit enforcement, deletion and retention all include those captured rows

#### Scenario: Narrowing a filter takes effect

- **WHEN** an operator narrows the filter of a live capture subscription
- **THEN** the broker's capture divert uses the new filter, the change is audited with the old and new filter, and the gap is recorded

### Requirement: Capture does not claim delivery

A captured message records that a message was routed to an address. It SHALL NOT be
presented as evidence that the message was delivered to, or consumed from, any queue bound
to that address.

#### Scenario: Capture is not presented as delivery

- **WHEN** a captured row is displayed
- **THEN** it is described as what was routed to the address, and no interface element asserts that it was delivered or consumed

### Requirement: Only one Rahdar instance reconciles a cluster's capture

Where more than one Rahdar instance is running against the same estate, at most one SHALL
perform capture reconciliation for a given cluster at a time.

#### Scenario: A second instance does not reconcile concurrently

- **WHEN** two Rahdar instances run against the same cluster
- **THEN** only one performs capture reconciliation for it, and the other does not create or destroy that cluster's capture objects

### Requirement: Captured messages are stored governed

A captured message SHALL be governed by the content policy before it is stored, exactly as a sampled message is: sensitive values masked, credentials dropped, uninspectable content withheld, and non-credential originals sealed.

The interface that arms capture SHALL state that sensitive values are stored masked.

Governing a captured batch SHALL NOT slow the drain enough to block a producer. When governing cannot keep pace, the loss SHALL be measured and reported like any other capture loss.

#### Scenario: A captured credential is never stored

- **WHEN** capture stores a message carrying an `Authorization` property
- **THEN** the stored row holds a dropped-credential marker and no sealed original for that property

#### Scenario: Capture states what it stores

- **WHEN** an operator arms capture for a queue
- **THEN** the interface states that complete message bodies are stored for the retention period, with sensitive values masked

### Requirement: A captured message is acknowledged only after it is stored

The system SHALL acknowledge a captured message on the broker only after it has been durably
stored, or after it has been counted as loss with its cause.

If storing fails, the messages SHALL remain on the capture queue. Draining SHALL pause and
retry with increasing delay, the node SHALL be reported as degraded with the cause, and
draining SHALL resume without operator action once storing succeeds. A message redelivered
after an unacknowledged write SHALL NOT be stored twice.

A message that repeatedly cannot be read SHALL be counted as loss with its cause before it is
acknowledged. It SHALL NOT be skipped silently. Stopping a drain SHALL store what it has
received before acknowledging it.

#### Scenario: A database outage loses nothing within the bound

- **WHEN** Rahdar's database is unavailable for a period during which fewer messages are routed than the capture queue's bound, and then becomes available
- **THEN** every message routed during the outage is stored once, and none is acknowledged before it was stored

#### Scenario: A database outage beyond the bound is reported

- **WHEN** Rahdar's database is unavailable long enough that the capture queue reaches its bound
- **THEN** the dropped messages are counted as loss with the database outage named as the cause, and production traffic is unaffected

#### Scenario: Draining pauses while storing fails

- **WHEN** storing captured messages fails
- **THEN** the drain pauses and retries with increasing delay rather than consuming continuously, and the node is reported as degraded with the cause

#### Scenario: One drain's acknowledgement never covers another drain's unstored rows

- **WHEN** two capture queues are drained concurrently and one of their writes is slow or fails
- **THEN** each drain acknowledges only messages whose own rows have been stored

#### Scenario: An unreadable message is counted

- **WHEN** a captured message cannot be read after repeated attempts
- **THEN** it is counted as loss with the cause named before it is acknowledged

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

### Requirement: Capture reconcile does not fail on Classic

Capture reconcile SHALL finish on a Classic cluster: it uses the capture extension Classic provides, or skips what the
system does not offer without failing.

#### Scenario: Reconcile on broker-a

- **WHEN** capture reconcile runs on a Classic cluster
- **THEN** no "does not offer this" failure is logged and the cluster's captures are reconciled
