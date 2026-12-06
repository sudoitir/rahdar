## MODIFIED Requirements

### Requirement: Cluster health is formed per system on one scale
Each system's clusters SHALL get a health verdict from their driver's conditions on the same scale as every other system, with each cause stated in words and ordered most severe first (critical, then degraded, then unread). The first cause SHALL be the most severe. Where a condition cannot be read, the verdict SHALL say so and SHALL never present it as healthy.

#### Scenario: A broker is down
- **WHEN** one broker of a three-broker Kafka cluster stops
- **THEN** the cluster is degraded, the cause names the broker and the under-replicated partitions, and the rest of the cluster is still shown

#### Scenario: Offline partitions
- **WHEN** a partition has no leader
- **THEN** the cluster is critical and the cause names how many partitions are offline

#### Scenario: A ZooKeeper-mode cluster
- **WHEN** every broker of a ZooKeeper-mode cluster serves
- **THEN** the cluster is healthy, with a note that its controller quorum cannot be read

#### Scenario: The most severe cause comes first
- **WHEN** a Kafka cluster has both an under-replicated partition and an offline partition
- **THEN** the cause list names the offline partitions first, and the cluster reports that as its cause

#### Scenario: Kafka severity
- **WHEN** a Kafka cluster has offline partitions, a quorum without its majority or no reachable broker
- **THEN** it is critical; a fenced or unreachable broker, under-replicated partitions or a lagging voter make it degraded

### Requirement: The Dashboard is served in one bounded read from the scrape cache
`GET /api/v1/estate/overview` SHALL return the Dashboard's current state in one response built from what the scrape stored, without calling a broker. Every list SHALL state how many entries were cut: attention 50, backlogs 10, stalled 10, recent 15, clusters 200, causes 5. A cut of clusters SHALL keep those most needing attention. The Dashboard SHALL make one request for current state and one for history, refreshing the state every 15 seconds while visible.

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

#### Scenario: The worst clusters survive the cap
- **WHEN** 212 clusters are visible and one critical cluster sorts last by name
- **THEN** that cluster is listed, 12 clusters are reported as not listed, and every cluster not listed was ranked healthy

#### Scenario: Two requests, not one per cluster
- **WHEN** an operator with two hundred clusters opens the Dashboard
- **THEN** the browser makes one request for the current state and one for history, and no broker is called

### Requirement: The Dashboard leads with what needs attention
The Dashboard SHALL open with an attention list of clusters with firing alerts, unreachable, degraded or critical clusters, and held operations the viewer can decide, ordered by severity, then duration, then name. Each entry SHALL state its state, cause and since when in words, name its cluster, and open its view. The list SHALL say nothing needs attention only after a complete read, SHALL name what a partial read missed, and SHALL never be narrowed by a filter.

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

#### Scenario: A health finding says it is first-seen
- **WHEN** a cluster has been critical since before this server started
- **THEN** its entry reads "Seen since" the time this server first saw the level, and does not claim an exact start

#### Scenario: Filters do not hide attention
- **WHEN** an operator filters the clusters panel to one system
- **THEN** the attention list still covers every visible cluster

### Requirement: Clusters are compared on the Dashboard, grouped by system
The Dashboard SHALL list the visible clusters grouped by system, as cards or a table chosen in the address, each showing environment, health with its first cause, nodes, backlog, in-flight, consumers, dead letters, alerts, a rate sparkline and freshness. Clusters needing attention SHALL come first; past 96 healthy clusters the rest SHALL fold into one counted line per system. An unreadable figure SHALL read unavailable with its reason, never zero; an unreported one SHALL say so.

#### Scenario: An unreachable cluster is never zero
- **WHEN** a cluster has never been read
- **THEN** its backlog, in-flight and consumer figures read "Unavailable" with the reason, and none reads 0

#### Scenario: A stale cluster
- **WHEN** a cluster's last read is older than twice the slowest scrape interval
- **THEN** its row shows its last figures marked stale with their age

#### Scenario: Dead letters on a system that has none
- **WHEN** a Kafka cluster's row is shown
- **THEN** its dead letters read "Not applicable" with the reason

#### Scenario: In-flight on Kafka
- **WHEN** a Kafka cluster row is shown
- **THEN** its in-flight messages read "Not reported" with the reason, and not 0

#### Scenario: A healthy fold
- **WHEN** more than 96 visible clusters are healthy
- **THEN** each system lists its healthy clusters as one line with their count, which a control expands

#### Scenario: The view is in the address
- **WHEN** an operator switches to the table view and reloads
- **THEN** the table view is shown

#### Scenario: Filtered to nothing
- **WHEN** the filters match no cluster
- **THEN** the panel says the filters match nothing and offers to clear them

### Requirement: A cluster's rate sparkline is honest about its samples
Each cluster row SHALL carry a one-hour sparkline of messages added. It SHALL leave a gap where samples are missing, SHALL read "Not enough samples" with fewer than two, and SHALL carry an accessible description of its last value and trend. A system that does not report messages added SHALL read "Not reported", never a flat zero line.

#### Scenario: Too few samples
- **WHEN** a cluster was registered a minute ago
- **THEN** its sparkline reads "Not enough samples"

#### Scenario: A gap is not zero
- **WHEN** a cluster was not sampled for ten minutes within the hour
- **THEN** the sparkline shows a gap for those ten minutes, not a drop to zero

#### Scenario: Kafka has no added counter
- **WHEN** a Kafka cluster row is shown
- **THEN** its sparkline reads "Not reported by Kafka" and draws no line

### Requirement: Estate totals say whether they are exact
The Dashboard SHALL total clusters by health, nodes, backlog, in-flight, consumers, dead letters and firing alerts across the visible clusters, including the installation's own alerts when the viewer may read them. Each total SHALL be marked exact or an estimate, in words and to assistive technology, with its reason: a cluster left out or an estimated backlog. A total SHALL be unavailable, with its reason, when no cluster could be read.

#### Scenario: A cluster left out of the total
- **WHEN** one of three clusters cannot be read
- **THEN** the backlog total is marked an estimate, and its reason names the cluster left out

#### Scenario: Nothing readable
- **WHEN** no visible cluster can be read
- **THEN** each total reads "Unavailable" with its reason

#### Scenario: Dead letters leave Kafka out
- **WHEN** the estate has Kafka and Artemis clusters
- **THEN** the dead-letter total counts the Artemis clusters and its reason says Kafka is not applicable

#### Scenario: Alerting off
- **WHEN** alerting is turned off
- **THEN** the firing-alert total reads "Off" with that reason, not 0

## ADDED Requirements

### Requirement: The Dashboard charts the estate over time in one bounded read
The Dashboard SHALL chart messages added, messages acknowledged and backlog across the estate for a chosen range from one bounded read of stored samples, per viewer. It SHALL NOT call a broker, SHALL leave out of every series each cluster the viewer may not read in full, and SHALL name each cluster left out with its cause. It SHALL compare a window with the previous one only when both are mostly sampled.

#### Scenario: A withheld cluster is named
- **WHEN** a viewer may read only some subscriptions of a cluster
- **THEN** the series leave that cluster out and a note names it as withheld

#### Scenario: A gap is a gap
- **WHEN** no sample exists for part of the range
- **THEN** the chart shows a gap for it and not a drop to zero

#### Scenario: A comparison needs coverage
- **WHEN** the previous window is less than 80% sampled
- **THEN** no comparison is shown and the note says the previous window is not fully sampled

#### Scenario: History fails alone
- **WHEN** the history read fails
- **THEN** the charts say so with a retry, and the rest of the Dashboard is unaffected

#### Scenario: A range the server does not know
- **WHEN** a history request names an unknown range
- **THEN** the server refuses it with a problem response
