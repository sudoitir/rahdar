# estate-view Specification

## Purpose
Defines the estate: the clusters of every connected system seen side by side, the Dashboard that says what needs attention across them and how each is doing, the estate Subscriptions page, and find across clusters, all limited to what the viewer may read and honest about what could not be read.

## Requirements

### Requirement: An estate view across systems
The UI SHALL list the clusters of every connected system side by side, with comparable health, on the Clusters page and the Dashboard, and their subscriptions together on the estate Subscriptions page, headed "Subscriptions", with each row's native kind. A Kafka cluster's own subscriptions page SHALL be headed "Groups on topics". An action a system cannot perform SHALL be disabled with its reason, and system-only screens SHALL appear only for that system.

#### Scenario: A mixed estate
- **WHEN** an operator opens the Clusters page with an Artemis cluster and a cluster of another system registered
- **THEN** both are listed with comparable health from their conditions, and the estate Subscriptions page shows rows from both with their native kinds

#### Scenario: An action the system cannot perform
- **WHEN** an operator selects a message on a system that cannot move messages
- **THEN** the move action is disabled and says why

#### Scenario: A disabled action says why, in order
- **WHEN** an action is unavailable for more than one reason
- **THEN** the shown reason is the first of: the kind lacks the verb, a capability is unavailable, a permission is missing, and a missing permission names the permission

#### Scenario: An empty estate
- **WHEN** an operator with no registered cluster opens the Dashboard, the Clusters page or the estate Subscriptions page
- **THEN** each explains that a cluster is a set of brokers of one system and offers to register one

#### Scenario: A cluster that cannot be reached
- **WHEN** one cluster of the estate cannot be reached
- **THEN** its row on the Clusters page and on the Dashboard states that in words, the rest of the estate is shown, and its subscriptions on the estate Subscriptions page are noted as unavailable rather than the page failing

#### Scenario: A filter that matches nothing
- **WHEN** an operator filters the estate subscriptions so that none match
- **THEN** the table states that no subscriptions match the filter and offers to clear it, distinct from an estate that has none

#### Scenario: Only what the caller may read
- **WHEN** a team member opens the Dashboard, the Clusters page and the estate Subscriptions page
- **THEN** the clusters and subscriptions listed are only those the member may read

#### Scenario: A system-only screen is absent elsewhere
- **WHEN** an operator opens a cluster that is not Artemis
- **THEN** the Artemis-only screens (broker configuration, configuration diff, setup review) are absent from its navigation, and opening one by address shows not found

### Requirement: Native labels come from the broker SDK
Every screen SHALL show a resource's kind with the label its system's driver declares, singular or plural as the sentence needs, and SHALL never derive a label from a kind id.

#### Scenario: Kafka's words
- **WHEN** an operator opens the subscriptions table with a Kafka cluster in the estate
- **THEN** the table is headed "Subscriptions", Kafka rows show "Group on topic" or "Share group on topic", and Artemis rows show "Queue"

#### Scenario: A Kafka cluster's subscriptions page
- **WHEN** an operator opens the subscriptions page of a Kafka cluster
- **THEN** the page heading is "Groups on topics", not "Subscriptions"

#### Scenario: A plural from the driver
- **WHEN** an action is refused for every selected Kafka subscription
- **THEN** the reason names them with the driver's plural, "Groups on topics"

### Requirement: A backlog says whether it is exact, an estimate or unavailable
Every subscription's backlog SHALL carry its accuracy: exact, an estimate with its reason, or unavailable with its reason. An estimate SHALL be marked as one in words and to assistive technology, and the subscription SHALL offer the per-partition breakdown the driver reports, slowest first, with the sample's age. An unavailable backlog SHALL never be shown as zero.

#### Scenario: Lag in the estate
- **WHEN** a Kafka group lags on a topic with six partitions
- **THEN** its row shows the total lag marked as an estimate, and its breakdown shows each partition's committed offset, end offset and lag, slowest first

#### Scenario: No committed offset
- **WHEN** a group has committed no offset on one partition
- **THEN** that partition's lag reads unavailable with the reason, and the total says it leaves that partition out

### Requirement: Cluster health is formed per system on one scale
Each system's clusters SHALL get a health verdict from their driver's conditions on the same scale as every other system, with each cause stated in words. A Kafka cluster SHALL be critical when partitions are offline, the controller quorum has lost its majority or no broker is reachable, and degraded when a broker is fenced or unreachable, partitions are under-replicated or a quorum voter lags. Where the quorum cannot be read, the verdict SHALL say so and SHALL never present it as healthy.

#### Scenario: A broker is down
- **WHEN** one broker of a three-broker Kafka cluster stops
- **THEN** the cluster is degraded, the cause names the broker and the under-replicated partitions, and the rest of the cluster is still shown

#### Scenario: Offline partitions
- **WHEN** a partition has no leader
- **THEN** the cluster is critical and the cause names how many partitions are offline

#### Scenario: A ZooKeeper-mode cluster
- **WHEN** every broker of a ZooKeeper-mode cluster serves
- **THEN** the cluster is healthy, with a note that its controller quorum cannot be read

### Requirement: The Dashboard is served in one bounded read from the scrape cache
`GET /api/v1/estate/overview` SHALL return everything the Dashboard shows in one response. It SHALL be built from what the scrape stored, and serving it SHALL NOT call a broker. Every list it returns SHALL be bounded and SHALL state how many entries were cut: attention 50, top backlogs 10, stalled subscriptions 10, recent changes 15, clusters 200. The Dashboard SHALL make one request for its data, whatever the number of clusters, and SHALL refresh it every 15 seconds while the page is visible.

#### Scenario: One cluster
- **WHEN** an operator with one registered cluster opens the Dashboard
- **THEN** the page shows that cluster's row, its totals and its attention entries, and the address stays on the Dashboard

#### Scenario: Many clusters, one request
- **WHEN** an operator with twenty registered clusters opens the Dashboard
- **THEN** the browser makes one request for the Dashboard's data, and every cluster has a row

#### Scenario: A broker that does not answer does not hold the page
- **WHEN** every broker of a cluster stops answering
- **THEN** the overview is served from the cache without waiting on that cluster's brokers

#### Scenario: A bounded list says it was cut
- **WHEN** more than 10 subscriptions across the estate have a backlog
- **THEN** the top backlogs list shows the 10 deepest and states how many more there are

### Requirement: The Dashboard leads with what needs attention
The Dashboard SHALL open with an attention list of: clusters with firing alerts, unreachable clusters, reachable clusters that are degraded or critical, and held operations the viewer can decide. Each entry SHALL state its state and cause in words, name its cluster, and open its view. The list SHALL say that nothing needs attention only after a complete read, and SHALL name what could not be read after a partial one.

#### Scenario: A firing alert
- **WHEN** a cluster has two firing alerts
- **THEN** the attention list has an entry naming the cluster and "2 alerts firing", which opens the Alerts page for that cluster

#### Scenario: An unreachable cluster is not called degraded
- **WHEN** no node of a cluster has answered since its last successful read
- **THEN** its attention entry reads "Unreachable", with when it was last seen, and not "Degraded"

#### Scenario: An approval waiting for the viewer
- **WHEN** an operation another operator requested is held and the viewer may decide it
- **THEN** the attention list has an entry for it that opens the held operation

#### Scenario: All healthy is said only after a complete read
- **WHEN** every cluster was read and nothing is firing, degraded, unreachable or held
- **THEN** the list reads "Nothing needs attention across" the number of clusters

#### Scenario: A partial read is named
- **WHEN** one cluster's cache is stale
- **THEN** the attention list does not claim that nothing needs attention, and it names the stale cluster

#### Scenario: Alerting turned off
- **WHEN** alerting is turned off in the installation
- **THEN** the Dashboard still opens, its alert figures read "Off" with that reason, and no alert entry is listed

#### Scenario: Consumer health turned off
- **WHEN** consumer health is turned off in the installation
- **THEN** the Dashboard still opens, and its stalled subscriptions say consumer health is turned off rather than listing none

### Requirement: Clusters are compared on the Dashboard, grouped by system
The Dashboard SHALL list the visible clusters in a table grouped by system, each row showing health in words with its cause, nodes reachable of total, backlog, in-flight messages, consumers, dead letters, firing alerts and a rate sparkline. A figure that cannot be read SHALL read unavailable with its reason, never zero. A stale cluster SHALL keep its last figures, flagged with their age. A system without dead-letter destinations SHALL show them as not applicable.

#### Scenario: An unreachable cluster is never zero
- **WHEN** a cluster has never been read
- **THEN** its backlog, in-flight and consumer figures read "Unavailable" with the reason, and none reads 0

#### Scenario: A stale cluster
- **WHEN** a cluster's last read is older than twice the slowest scrape interval
- **THEN** its row shows its last figures marked stale with their age

#### Scenario: Dead letters on a system that has none
- **WHEN** a Kafka cluster's row is shown
- **THEN** its dead letters read "Not applicable" with the reason

### Requirement: A cluster's rate sparkline is honest about its samples
Each cluster row SHALL carry a one-hour sparkline of messages added. It SHALL leave a gap where samples are missing, SHALL read "Not enough samples" with fewer than two, and SHALL carry an accessible description of its last value and trend.

#### Scenario: Too few samples
- **WHEN** a cluster was registered a minute ago
- **THEN** its sparkline reads "Not enough samples"

#### Scenario: A gap is not zero
- **WHEN** a cluster was not sampled for ten minutes within the hour
- **THEN** the sparkline shows a gap for those ten minutes, not a drop to zero

### Requirement: Estate totals say whether they are exact
The Dashboard SHALL total the clusters, backlog, in-flight messages and consumers across the visible clusters. Each total SHALL be marked exact or an estimate, in words and to assistive technology. An estimate SHALL state its reason: a cluster left out, or a backlog that is itself an estimate. A total SHALL be unavailable, with its reason, when no cluster could be read.

#### Scenario: A cluster left out of the total
- **WHEN** one of three clusters cannot be read
- **THEN** the backlog total is marked an estimate, and its reason names the cluster left out

#### Scenario: Nothing readable
- **WHEN** no visible cluster can be read
- **THEN** each total reads "Unavailable" with its reason

### Requirement: The Dashboard lists top backlogs, stalled subscriptions and recent changes
The Dashboard SHALL list the deepest backlogs across the estate, and the subscriptions whose consumer-health verdict is stalled or has no consumers with messages waiting. Each SHALL name its cluster and open the subscription. It SHALL list the most recent audited changes across the clusters whose audit the viewer may read. Each change SHALL name who, what, the target, the outcome and when, and SHALL open that event in its cluster's audit.

#### Scenario: A stalled subscription across clusters
- **WHEN** a subscription on one cluster has consumers that have stopped taking messages
- **THEN** it is listed under stalled subscriptions with its cluster and the verdict's cause in words

#### Scenario: A recent change opens its audit event
- **WHEN** an operator activates a recent change
- **THEN** the cluster's audit opens on that event

#### Scenario: No audit the viewer may read
- **WHEN** the viewer may read the audit of none of the visible clusters
- **THEN** recent changes states that it is restricted, rather than showing an empty list

### Requirement: Find a destination, topic or group across clusters
`GET /api/v1/estate/find` SHALL find destinations (topics, addresses, exchanges) and subscriptions (queues, groups) by name across the visible clusters, case-insensitively. Prefix matches SHALL rank before other matches. A query shorter than two characters SHALL be refused with a problem. Results SHALL be capped at 50 (20 by default), and SHALL state how many more matched. Find SHALL be offered in the command palette on every page.

#### Scenario: A topic nobody reads
- **WHEN** an operator searches for a Kafka topic that has no consumer group
- **THEN** the topic is found, naming its cluster

#### Scenario: A query too short
- **WHEN** a client calls find with a one-character query
- **THEN** the response is 400 problem+json of type `query-too-short`

#### Scenario: Capped results
- **WHEN** a query matches 80 names
- **THEN** the response holds the limit's worth of results and states how many more matched
