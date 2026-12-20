# message-transfer Specification

## Purpose
Moves or copies messages from a queue on one broker node to a queue on another node
of the same or a different cluster — by id, filter, or whole queue, at any queue
size — without losing or duplicating a message, and refuses up front when the target
would not accept them.

## Requirements

### Requirement: A transfer names a source, a target, a mode and a selection

The system SHALL let an operator transfer messages from a source subscription on one node to
a target subscription on another node, in the same cluster or in another registered
cluster. The mode SHALL be **move** (messages leave the source) or **copy** (the
source is unchanged). The selection SHALL be a list of message ids, a filter, or the
whole subscription. A transfer whose source and target are the same subscription on the same node
SHALL be refused. A transfer between two subscriptions on the same node SHALL be carried
out by the broker itself, without leaving it. The source SHALL be named by a
subscription's canonical resource id, and the target by the id of a subscription or of
a destination, as the cluster's system allows; a target of a kind the system cannot
receive transferred messages on SHALL be refused with the reason.

#### Scenario: Cross-cluster move by filter

- **WHEN** an operator moves the messages matching `region = 'eu'` from `orders` on node A of cluster P to `orders` on node C of cluster D
- **THEN** exactly the matching messages are on the target and no longer on the source

#### Scenario: Copy leaves the source unchanged

- **WHEN** an operator copies a selection to another node
- **THEN** the source subscription's messages and depth are unchanged and the target holds one copy of each selected message

#### Scenario: A destination as the target

- **WHEN** an operator names a destination as the target of a transfer
- **THEN** the messages are sent to that destination, and the preview says so

#### Scenario: Same subscription on the same node is refused

- **WHEN** the target is the source subscription on the source node
- **THEN** the preview refuses the transfer and says why

### Requirement: Forced redistribution targets another node of the same cluster

The system SHALL offer, from a subscription on one node, to redistribute selected messages
to the same subscription on another live node of the same cluster. The messages SHALL land
on that node's own subscription, not be routed onward by the cluster at the moment they
arrive. When the target node has no consumers and the cluster may redistribute them
again, the preview SHALL say so.

#### Scenario: Specific messages land on the chosen node

- **WHEN** an operator redistributes three messages by id from `orders` on node 1 to node 2
- **THEN** those three messages are on node 2's `orders` subscription

#### Scenario: Re-redistribution is warned

- **WHEN** the target node's subscription has no consumers and redistribution is enabled for its destination
- **THEN** the preview warns that the broker may move the messages again

### Requirement: The selection is frozen when the run starts

A filter or whole-subscription selection SHALL cover only messages whose timestamp is not
later than the run's start, so that messages produced during the run are not
transferred and a run against a live subscription terminates. A filter SHALL be parsed before
the run and SHALL be refused unless it is one complete expression, so it cannot escape
the time bound it is combined with. An id selection SHALL cover exactly the listed ids.
Selected messages that cannot be taken — being delivered to a consumer, or scheduled
for later delivery — SHALL be counted and reported, never silently left.

#### Scenario: A producer sending during the run

- **WHEN** a producer keeps sending matching messages to the source while a move runs
- **THEN** the run ends, having moved only the messages timestamped up to its start

#### Scenario: Messages in delivery are reported

- **WHEN** some selected messages are being delivered to a consumer when the run reaches them
- **THEN** the run finishes as partial and states how many messages were not transferred and why

#### Scenario: A filter that would escape the bound is refused

- **WHEN** a transfer is requested with the filter `a=1) OR (1=1`
- **THEN** it is refused as an invalid filter before any message moves

### Requirement: Transfers work on subscriptions of any size

The system SHALL take the selection from the source in bounded chunks and SHALL never
hold the whole selection in one broker call or in Rahdar's memory. For a move, the
number of messages parked outside the source subscription at any moment SHALL be bounded.
Throughput SHALL be limited by a configurable messages-per-second rate and batch
size, and every management call SHALL go through the per-node rate limiter of both
nodes.

#### Scenario: A large subscription

- **WHEN** an operator moves a subscription of 100,000 messages
- **THEN** the run completes, the target holds all 100,000, and the number of messages parked at any moment never exceeded the bound

### Requirement: No message is lost or duplicated by an interruption

A move SHALL first take the selection off the source subscription into a Rahdar-owned
staging subscription on the source broker and SHALL relay from there. A message SHALL be
acknowledged on the source only after the target has committed it, so that at every
moment each message exists on a broker. Every transferred message SHALL carry a
duplicate-detection id derived from the run and the source message. A copy SHALL
record which source messages it has copied so that a resumed copy does not copy
them again.

#### Scenario: Rahdar stops between the target commit and the source acknowledgement

- **WHEN** Rahdar stops after a batch is committed on the target and before it is acknowledged on the source, and the run is resumed
- **THEN** the target holds each message of that batch exactly once

#### Scenario: The target becomes unreachable mid-run

- **WHEN** the target node stops answering during a move
- **THEN** the run stops as failed, every message not yet delivered is held in the staging subscription, and nothing is lost

#### Scenario: A resumed copy

- **WHEN** a copy is interrupted and resumed
- **THEN** each selected message is on the target once

#### Scenario: Duplicate detection is off on the target

- **WHEN** the target broker's duplicate-id cache is disabled or not persisted
- **THEN** the preview warns that an interruption at the wrong moment may duplicate messages, and the operator must acknowledge it

### Requirement: The target is checked before a transfer and before every batch

The preview SHALL check whether the target can accept the selection and SHALL classify each finding as a refusal, a warning, or unknown. The checks are the cluster's system's own acceptance rules, with stable finding codes named by role (`same-subscription`, `subscription-missing`, `subscription-unknown`, `transfer-target-destination`). For an Artemis target it SHALL refuse when:

- the target node is not live, is a backup, or is in split-brain;
- the target subscription does not exist and the broker would not create it;
- the target subscription has a filter, since the broker silently drops non-matching messages;
- the target destination's full or page-full policy is `DROP`;
- the target is a ring queue smaller than the selection;
- the projected size exceeds the target's remaining capacity under a `FAIL` or `BLOCK` policy;
- the target's disk is at its limit.

It SHALL warn, requiring acknowledgement, when:

- the target is a last-value queue;
- capacity is tight;
- the broker may redistribute the messages again.

A check that could not be made SHALL be shown as unknown and SHALL NOT count as passing. Before every batch the system SHALL re-read the target's capacity. When the target is near full, the run SHALL wait and continue by itself once capacity returns. If capacity does not return within a configurable wait, the run SHALL stop, resumable.

#### Scenario: Silent-drop policy is refused

- **WHEN** the target Artemis destination's full policy is `DROP`
- **THEN** the preview refuses the transfer and names the policy and the address setting to change

#### Scenario: Not enough room

- **WHEN** the target destination uses `FAIL` with 10 MB of headroom and the selection is estimated at 84 MB
- **THEN** the preview refuses the transfer and states both figures

#### Scenario: Target fills during the run

- **WHEN** the target destination crosses the capacity threshold mid-run and a consumer later drains it
- **THEN** the run shows that it is waiting for capacity, then continues without operator action

#### Scenario: Capacity never returns

- **WHEN** the target stays full beyond the capacity wait
- **THEN** the run stops, states why, and can be resumed

#### Scenario: A target node that did not answer

- **WHEN** the target node does not answer the preview's checks
- **THEN** the affected checks are shown as unknown and the preview does not claim the target can accept the selection

#### Scenario: A finding code is a role

- **WHEN** the source and target are the same subscription
- **THEN** the finding carries the code `same-subscription`

### Requirement: Messages arrive faithfully and carry their provenance

A transferred message SHALL keep its body byte-for-byte for every body type, including large messages, and SHALL keep its durability, priority, timestamp, message id, group, correlation id, reply-to, last-value key and application properties. A copied message SHALL keep its expiration. A moved message SHALL arrive without an expiration, as the broker's own move leaves it, and the preview of a move SHALL say so. The broker's routing bookkeeping from the source SHALL NOT be carried. Each transferred message SHALL carry provenance naming:

- the run;
- the source cluster, node and subscription;
- the source message id.

The preview SHALL state that messages published over a non-Core protocol arrive as their Core form.

#### Scenario: A large binary message

- **WHEN** a 5 MiB bytes message is moved to another cluster
- **THEN** the target message's body is byte-identical to the source's

#### Scenario: Provenance is readable downstream

- **WHEN** a consumer on the target reads a transferred message
- **THEN** its properties name the transfer run, the source subscription and the source message id, and do not include the source's original-destination bookkeeping

### Requirement: A transfer is previewed, confirmed, audited and authorised on both clusters

The preview SHALL cause no state change on either broker. It SHALL state:

- the mode;
- the number of messages and their estimated size, or that either is unavailable;
- the source and target cluster, node and subscription.

A selection over the bulk cap SHALL need an explicit, typed override. A move SHALL be confirmed by typing the source subscription name. Starting a run SHALL require the preview's plan, unexpired and unchanged.

A move SHALL require `message:move` on the source cluster, and a copy `message:read` there. Both SHALL require `message:send` on the target cluster. Permissions SHALL be re-checked during the run, and the run SHALL stop with the reason when a grant is withdrawn. A target cluster the operator has no access to SHALL be indistinguishable from one that does not exist.

The run SHALL be audited on the source cluster before the first broker call, with a linked event on the target cluster. Stop, resume and return SHALL be audited as separate events.

#### Scenario: Preview has no side effect

- **WHEN** an operator previews a move
- **THEN** no staging subscription is created and no message is moved, sent or acknowledged

#### Scenario: No send grant on the target

- **WHEN** an operator without `message:send` on the target cluster previews a transfer to it
- **THEN** the target cluster is reported as not found

#### Scenario: Grant withdrawn mid-run

- **WHEN** the operator's `message:send` on the target cluster is revoked during a run
- **THEN** the run stops at the next batch and states that the permission was withdrawn

### Requirement: A run is observable, stoppable, resumable and returnable

A run SHALL be persisted and observable live. It SHALL be one of these states:

- previewed;
- running;
- waiting for capacity;
- succeeded;
- partial;
- stopped;
- interrupted;
- failed;
- returned.

It SHALL report the counts selected, held in staging, delivered, and not transferred, together with its rate. Stop SHALL finish the batch in flight and then halt. A stopped, interrupted or failed run SHALL offer resume, and a move SHALL also offer return to source, which puts every message still held back on the source subscription.

A run holding messages SHALL NOT be discarded. A Rahdar restart SHALL mark running runs interrupted without losing their messages. Only one active run SHALL exist per source subscription. A staging subscription that belongs to no run SHALL be listed as orphaned, with a way to return its messages.

#### Scenario: Return to source

- **WHEN** an operator returns a stopped move with 4,000 messages still held
- **THEN** those 4,000 messages are back on the source subscription, the staging subscription is removed, and the run is returned

#### Scenario: Restart mid-run

- **WHEN** Rahdar restarts while a move is running
- **THEN** the run is interrupted, its held messages are intact, and resuming completes it

#### Scenario: A second run on the same source subscription

- **WHEN** a run is active on a source subscription and another is started on it
- **THEN** the second is refused with a conflict

#### Scenario: Orphaned staging

- **WHEN** a staging subscription exists on a broker with no run recorded for it
- **THEN** the transfers list shows it as orphaned with its depth and offers to return its messages to a subscription

### Requirement: Unavailable transfers explain themselves

When a transfer is impossible because a node lacks Core connectivity, management write
access, or broker rights on the staging subscription namespace, the control SHALL remain
visible and disabled with the reason and the `broker.xml` snippet that enables it. A
capability not yet established SHALL leave the control enabled with the uncertainty
stated.

#### Scenario: No Core connection to the target

- **WHEN** the target cluster has no Core transport
- **THEN** the transfer is disabled with the reason and the acceptor snippet that enables Core

#### Scenario: Staging rights missing

- **WHEN** the source broker refuses to create the staging subscription
- **THEN** the run fails before moving anything and shows the security-setting snippet for the staging namespace

### Requirement: A log copy is a cursor over pinned offsets

A transfer whose source is a Kafka topic SHALL run as a log run: end offsets pinned at preview, batches of at most 500 records or 8 MiB, a per-partition cursor advanced only after the target acknowledges, and records sent exactly as read. The target SHALL be a Kafka topic on the same cluster or on another Kafka cluster and SHALL never be created by the run. The run SHALL be at least once: after a crash at most one batch is in doubt, resume re-sends it, and the run SHALL report up to N possibly duplicated records.

#### Scenario: Same-cluster copy

- **WHEN** an operator copies offsets 0 to 100 of `orders` to `orders-copy` on the same cluster
- **THEN** the target holds those records exactly and the source is unchanged

#### Scenario: Cross-cluster copy

- **WHEN** the target is a topic on another registered Kafka cluster
- **THEN** the run copies there and writes one audit event per cluster, each naming the other

#### Scenario: Selection is frozen

- **WHEN** records are produced to the source after preview
- **THEN** the run copies only up to the pinned end offsets

#### Scenario: Retention removes records

- **WHEN** retention deletes offsets between preview and run
- **THEN** they are counted as missing and the run ends PARTIAL

#### Scenario: In-doubt batch on resume

- **WHEN** a run is interrupted mid-batch and resumed
- **THEN** the run reports up to N possibly duplicated records

#### Scenario: Target missing

- **WHEN** the target topic does not exist
- **THEN** the preview carries REFUSE `target-missing` and nothing is created

#### Scenario: Not Kafka

- **WHEN** the target cluster is not Kafka
- **THEN** the preview is refused with `different-system`

#### Scenario: Move is refused

- **WHEN** mode MOVE is requested on a log
- **THEN** the request is refused with `append-only` and the driver's reason

#### Scenario: A log run cannot be returned

- **WHEN** return is requested on a log run
- **THEN** 409 `action-unavailable` with the reason

### Requirement: A log copy is checked against both clusters

The source SHALL need visibility and `message:read`; the target SHALL need visibility and `message:produce`. Both SHALL be checked at preview, at execute and before every batch. A target cluster the caller cannot see SHALL answer 404 and never be named. A copy whose target is not the record's origin SHALL need unmasked read, which includes every cross-cluster copy. A filter is not offered with a copy yet and SHALL be refused with 400.

#### Scenario: Invisible target

- **WHEN** a caller cannot see the target cluster
- **THEN** the answer is 404 and the cluster is not named

#### Scenario: Target without produce

- **WHEN** a caller lacks `message:produce` on the target
- **THEN** the preview is refused naming the permission

#### Scenario: Permission lost mid-run

- **WHEN** the caller loses `message:read` during a run
- **THEN** the run stops at that batch and names the principal

#### Scenario: Masked source

- **WHEN** a masked source is copied to a topic that is not the record's origin
- **THEN** the preview is refused with `masked-source`

#### Scenario: Filter not offered

- **WHEN** a copy preview carries a filter
- **THEN** it is refused with 400 saying a filter is not offered with a copy yet

### Requirement: A log copy is held by the gate and audited without content

Executing a log copy SHALL be the gated operation `transfer.execute` whose scope names both clusters, so an approver SHALL need both. The begin audit event SHALL carry the spans and the target end offsets before; the finish event SHALL carry copied, missing, in-doubt and the end offsets after. No key, value or header value SHALL be recorded.

#### Scenario: Gate holds a copy

- **WHEN** a policy selects `transfer.execute`
- **THEN** execute answers 202 held, with a summary that names the source cluster and its topic, and says "another Kafka cluster" for a different target (the summary is saved once and every approver reads it), and nothing is sent

#### Scenario: Approver needs both clusters

- **WHEN** an approver sees only the source cluster
- **THEN** the approver cannot approve the request

#### Scenario: Audit has no content

- **WHEN** a copy finishes
- **THEN** the events hold counts and offsets and no key, value or header values

### Requirement: A Classic backlog transfers to an Artemis queue

The system SHALL transfer messages from an ActiveMQ Classic queue to an Artemis queue on another cluster, with the estimate of the preview and a result for every message.

#### Scenario: Draining a queue

- **WHEN** an operator moves all messages of a Classic queue to an Artemis queue, with no filter
- **THEN** the preview gives the exact count and a projected size that it says is an estimate, and the run reports each message's outcome and ends with the Classic queue empty

#### Scenario: A filter past what Classic can page in reports an unknown remainder

- **WHEN** an operator moves the messages that match a filter, and ActiveMQ Classic, which examines only the messages it can page into memory, leaves matching messages behind that the browse cannot count
- **THEN** the run ends partial, shows the number not transferred as unknown with the reason and the remedy (the destination policy's maxPageSize or memoryLimit, or moving without a filter), and never reports zero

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
