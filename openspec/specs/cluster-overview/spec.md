# cluster-overview Specification

## Purpose

Defines a cluster's Overview, the page a cluster opens on: its health, what needs attention, its key figures, recent
activity and nodes, with one layout on every system. It is served in one bounded, time-boxed read from neutral sources
(ADR-0272), and every figure says whether it is exact, an estimate, not reported, withheld or unavailable.

## Requirements

### Requirement: A cluster opens on its Overview

Opening a cluster by its address, the context switcher with no last place, the command palette or the `g g` shortcut SHALL show the cluster's Overview, the first view of Observe, without redirecting to another view. The Overview SHALL be offered on every system.

#### Scenario: The address opens the Overview

- **WHEN** an operator opens `/clusters/prod-eu`
- **THEN** the Overview of `prod-eu` is shown at that address, and the sidebar marks Overview as the current view

#### Scenario: The shortcut opens the Overview

- **WHEN** an operator on the Subscriptions view of `prod-eu` presses `g` then `g`
- **THEN** the Overview of `prod-eu` opens

#### Scenario: Choosing a cluster with no last place

- **WHEN** an operator on the estate Dashboard chooses `prod-us`, which they have not opened before, in the switcher
- **THEN** the Overview of `prod-us` opens

### Requirement: The Overview has the same parts on every system

The Overview SHALL show, in this order and under these headings, Health, Needs attention, Key figures, Recent activity and Nodes, on every system. A system SHALL contribute data to these parts and never its own layout.

#### Scenario: An Artemis cluster

- **WHEN** an operator opens the Overview of an Artemis cluster
- **THEN** it shows Health, Needs attention, Key figures with a row of Artemis figures, Recent activity and Nodes, in that order

#### Scenario: A Kafka cluster

- **WHEN** an operator opens the Overview of a Kafka cluster
- **THEN** it shows the same five parts in the same order, and the system row holds Kafka's topics, partitions and preferred-leader mismatches

#### Scenario: A RabbitMQ cluster

- **WHEN** an operator opens the Overview of a RabbitMQ cluster
- **THEN** it shows the same five parts in the same order, and the system row holds its shovels and federation links

#### Scenario: An ActiveMQ Classic cluster

- **WHEN** an operator opens the Overview of an ActiveMQ Classic cluster
- **THEN** it shows the same five parts in the same order, and an unreached node is among the attention items

### Requirement: Health states the verdict, the nodes that answered, why, and the next step

The Health part SHALL state the verdict in words (Healthy, Degraded, Critical, Unknown, Unreachable or Not contacted yet), how many nodes answered of how many are known, at most five causes most severe first with the count of the rest, how current the figures are when they are not, and at most one next action. Colour SHALL only emphasise a verdict that is not healthy.

#### Scenario: A degraded cluster

- **WHEN** one of six nodes of a cluster does not answer
- **THEN** Health reads "Degraded" and "5 of 6 nodes answered", names the node that did not answer, and offers "Open Topology"

#### Scenario: A rejected account

- **WHEN** a broker rejects the management account
- **THEN** Health states the rejection and offers "Open the connection settings" instead of Topology

#### Scenario: Many causes

- **WHEN** a cluster has eight health notes
- **THEN** Health lists the five most severe and says "and 3 more"

#### Scenario: A healthy cluster reads plain

- **WHEN** every node answers and nothing is wrong
- **THEN** Health reads "Healthy" with no colour and no action

### Requirement: A figure is exact, an estimate or stated as missing, never zero

Each key figure SHALL say whether it is exact, an estimate (with "at least" where it is a floor and the reason), not reported by the system, withheld from the caller, or unavailable, and SHALL give the reason whenever it is not exact. A figure SHALL never read zero unless zero was read, and SHALL never be hidden.

#### Scenario: A system that does not report a figure

- **WHEN** an operator opens the Overview of a RabbitMQ cluster
- **THEN** In flight reads "Not reported" with the reason that RabbitMQ does not report in-flight messages per queue

#### Scenario: A floor

- **WHEN** two subscriptions of a cluster report no backlog
- **THEN** Messages waiting reads "at least" the sum of the others, with that reason

#### Scenario: The shared figures are always present

- **WHEN** an operator opens the Overview of any cluster
- **THEN** Nodes answered, Messages waiting, In flight, Consumers, Messages added, Dead letters and Firing alerts are each shown with a value or a stated reason

#### Scenario: The rate keeps its gaps

- **WHEN** the last hour of the rate has intervals with no sample
- **THEN** the sparkline breaks at those intervals and draws no zero there

### Requirement: System figures come from the system's own declaration

The second row of Key figures SHALL hold the figures the cluster's system declares for its topology, each with its label, value, unit, whether it is a floor, and the reason when it is missing. A new system SHALL appear there by declaring its figures, with no change to the page.

#### Scenario: Kafka declares its figures

- **WHEN** an operator opens the Overview of a Kafka cluster with 2,000 or more topics
- **THEN** the Kafka figures read "Topics: at least 2,000" with the other figures Kafka declares

### Requirement: Needs attention merges every source, most severe first, bounded

Needs attention SHALL merge firing alerts on the cluster, the system's own attention items, open setup-review findings where the cluster has that feature, and stalled subscriptions into one list ordered critical, warning, info, then oldest first. It SHALL list at most 20 items and state how many more there are. Each item SHALL give its subject, severity in words, source, cause, since when, and where to open it.

#### Scenario: Sources merged and ordered

- **WHEN** a cluster has a critical offline-partition item, a warning alert and a stalled subscription
- **THEN** the list shows the offline partitions first, then the alert and the subscription, each with its source and since when

#### Scenario: The list is bounded

- **WHEN** 32 items need attention
- **THEN** the 20 most severe are listed and the list says "and 12 more"

#### Scenario: Each item leads somewhere

- **WHEN** an operator activates Open on an alert item
- **THEN** the cluster's Alerts view opens

### Requirement: "Nothing needs attention" is said only of a complete read

The Overview SHALL say "Nothing needs attention" only when every applicable source answered. When a source was withheld, did not answer in time or failed, the list SHALL say it is incomplete and name each source it is missing and why.

#### Scenario: Empty and complete

- **WHEN** every source answers and none has an item
- **THEN** Needs attention reads "Nothing needs attention."

#### Scenario: Empty but incomplete

- **WHEN** no source has an item but the topology did not answer in time
- **THEN** Needs attention reads "Nothing reported needs attention, but this list is incomplete." and names the topology as not read in time

### Requirement: Recent activity is merged and bounded

Recent activity SHALL list at most the 10 newest entries on the cluster, newest first, merged from changes made through the console, alerts fired and resolved, and broker events where the cluster has live events. Broker events that are traffic SHALL be left out: a message delivered or expired, a channel opened or closed, a client connected and a consumer attached. Each entry SHALL give its time, kind, words, the actor and outcome of a change, and SHALL link to the full Audit and Events.

#### Scenario: Merged by time

- **WHEN** a queue was purged at 12:03, an alert fired at 11:58 and a broker left at 11:52
- **THEN** the three appear in that order, each with its kind

#### Scenario: Nothing recent

- **WHEN** a cluster has no changes, alert firings or broker events
- **THEN** Recent activity says there is none and what would appear there

### Requirement: A source the caller may not read is named, and none of its content is returned

The Overview SHALL require cluster:read on the cluster. Within it, each source SHALL be filtered by its own permission on the server; a source the caller may not read SHALL return no item, count or words, and SHALL be named with the permission it needs, in the response and on the screen.

#### Scenario: No alert:read, on the screen

- **WHEN** an operator without alert:read on a cluster with firing alerts opens its Overview
- **THEN** no alert appears in Needs attention or Recent activity, the list says "Not shown: Alerts need alert:read on this cluster.", and Firing alerts reads "Withheld" with that reason

#### Scenario: No alert:read, through the API

- **WHEN** a client without alert:read requests the cluster's overview
- **THEN** the response holds no alert subject, words or count, and names the alerts source as withheld with the permission alert:read

#### Scenario: No cluster:read

- **WHEN** a client without cluster:read on a cluster requests its overview
- **THEN** the request is refused as any read of that cluster is, and nothing of the cluster is returned

#### Scenario: Subscriptions the caller may not read

- **WHEN** an operator may read only some of a cluster's subscriptions
- **THEN** stalled subscriptions they may not read are not listed, and Messages added reads "Withheld" with the reason that the total would include subscriptions they may not read

### Requirement: A topic name in the Overview needs the destination permission

The Overview SHALL show a topic or destination name in an attention item, a figure or a node only to a caller who holds destination:read on the cluster, as Topology does, and SHALL otherwise state that names are withheld and which permission shows them.

#### Scenario: Names withheld

- **WHEN** an operator without destination:read opens the Overview of a Kafka cluster with offline partitions
- **THEN** the attention item states the offline partitions without naming the topic, and the list says names are withheld until destination:read is granted

### Requirement: A source that does not answer in time makes the Overview partial, not slow

Each source SHALL have a time budget; a source that has not answered within it SHALL be left out of that response and named in its part as not read in time, and the rest SHALL be returned. The Overview SHALL answer within three seconds whatever its sources do.

#### Scenario: Alerts are slow

- **WHEN** the alerts source takes ten seconds to answer
- **THEN** the Overview answers within three seconds, Needs attention says alerts were not read in time, and every other part is shown

#### Scenario: The figures are slow

- **WHEN** the cluster's figures do not arrive in time
- **THEN** each key figure reads "Unavailable" with the reason that the figures did not arrive in time, never zero

### Requirement: A feature the cluster cannot do contributes nothing

A source tied to a feature the cluster does not have SHALL be left out of the Overview entirely, with no note, link or empty place for it.

#### Scenario: Setup review on Kafka

- **WHEN** an operator opens the Overview of a Kafka cluster
- **THEN** Needs attention neither lists nor mentions setup review

#### Scenario: A cluster without live events

- **WHEN** an operator opens the Overview of a cluster whose system has no live broker events
- **THEN** Recent activity has no broker-events entries, note or link

### Requirement: An unreachable or never contacted cluster is stated, not shown as empty

When no node answers, the Overview SHALL say Unreachable with when a node last answered, every figure SHALL read "Unavailable" with that reason, and the node list SHALL name the nodes that could not be reached. A cluster never contacted since it was registered SHALL say "Not contacted yet" and lead to its connection settings.

#### Scenario: Every node down

- **WHEN** every node of a cluster stops answering
- **THEN** Health reads "Unreachable" and "0 of 6 nodes answered", each figure reads "Unavailable" with the reason that no node answered, and Nodes names the six nodes as not reached

#### Scenario: Registered but never reached

- **WHEN** an operator opens the Overview of a cluster that has never answered
- **THEN** Health reads "Not contacted yet" and offers "Check the connection settings", and Nodes says nodes appear once the seed answers

### Requirement: The Overview is one bounded read that adds no broker load

The Overview SHALL be served by one request that reads only caches and stores the console already keeps, sharing the topology read with Topology and with other users within its freshness window. Every list in the response SHALL have a fixed upper bound.

#### Scenario: Overview and Topology share a read

- **WHEN** two operators open the Overview and a third opens Topology of one cluster within five seconds
- **THEN** the brokers are read for the topology once

#### Scenario: Bounds hold on a large cluster

- **WHEN** a cluster has 300 nodes and 500 firing alerts
- **THEN** the response lists at most 50 nodes, 20 attention items and 10 activity entries, each with how many more there are

#### Scenario: Topology reads are refused under load

- **WHEN** a caller already holds every topology read they are allowed
- **THEN** the Overview still answers, with Nodes and the system figures stated as unavailable and why

### Requirement: The node list orients and leads to Topology

Nodes SHALL list the cluster's nodes with name, role, state in words, version or "Not reported", and whether it answered, nodes in trouble first, at most 50 with the count of the rest, each leading to that node in Topology.

#### Scenario: A node in trouble comes first

- **WHEN** broker-3 does not answer and five others serve
- **THEN** broker-3 is the first row, its state says it did not answer, and its name opens Topology with broker-3 chosen

### Requirement: The Overview keeps still while it refreshes

The Overview SHALL refresh on its own at least every 15 seconds and when the window regains focus, changing figures and rows in place without animation, layout shift or change of scroll position. Its first paint SHALL hold the final layout while loading, a failed first read SHALL state the cause with a retry, and a failed refresh SHALL keep the last figures and say they are not current.

#### Scenario: A refresh does not move the page

- **WHEN** the Overview refreshes while an operator reads it halfway down
- **THEN** the figures change in place and the scroll position is unchanged

#### Scenario: The first read fails

- **WHEN** the overview request fails on the first paint
- **THEN** the page states the cause and offers to retry, and shows no figure

#### Scenario: A refresh fails

- **WHEN** a refresh fails after the Overview has been shown
- **THEN** the last figures stay, and a notice says they are as of the last successful read and offers to retry

#### Scenario: A new item is announced

- **WHEN** a refresh adds an item to Needs attention
- **THEN** the item appears without animation and the change is announced politely
