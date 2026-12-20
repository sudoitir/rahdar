## Purpose

Defines how Rahdar learns and maintains a cluster's node topology from
a seed, how it identifies logical nodes by their shared `NodeID`, how manual
address overrides are preserved across rediscovery, and how it derives
live-node, replication-state, and split-brain signals from periodic reads.

## Requirements

### Requirement: A logical node is keyed by NodeID

The system SHALL treat `NodeID` as the identity of a logical node. Two
endpoints reporting the same `NodeID` SHALL be represented as one logical node
with a live side and a backup side, not as two independent nodes.

#### Scenario: Synced backup shares the primary's NodeID

- **WHEN** a backup reports the same `NodeID` as its primary
- **THEN** Rahdar groups both endpoints under that one `NodeID`

#### Scenario: Survivor keeps the NodeID through failover

- **WHEN** a backup becomes live and continues to report the pair's `NodeID`
- **THEN** Rahdar still treats it as the same logical node

### Requirement: Discovered connectors that are not management URLs are surfaced, not dialed

`listNetworkTopology()` advertises broker-to-broker connectors, never management URLs. For each
discovered node, the system SHALL derive a management URL from the cluster's management URL
pattern: the pattern's scheme, port and path, with the host of the node's connector. It SHALL
probe that URL with the management account, and SHALL attach it only when the broker answering
there reports the node's `NodeID`. A node whose derived URL does not answer, rejects the
management account, or reports another `NodeID` SHALL be recorded as known but not manageable,
with that reason, and SHALL be presented as a next step inviting the operator to supply a
management URL, not as an error. The connector itself SHALL never be dialed as a management URL.

#### Scenario: Derived URL proved by NodeID
- **WHEN** a discovered node's connector host serves management on the pattern's port and path and reports the expected `NodeID`
- **THEN** the node is stored with that management URL, marked as derived, and is manageable

#### Scenario: Derived URL answers for another broker
- **WHEN** the derived URL answers with a different `NodeID`
- **THEN** the URL is not attached, and the node is marked as needing a management URL because a different broker answered

#### Scenario: Internal hostname advertised
- **WHEN** a discovered node's connector is an internal host name Rahdar cannot reach
- **THEN** the node is stored with its connector and no management URL, and marked as needing one because the derived URL did not answer

#### Scenario: Operator supplies the management URL
- **WHEN** the operator adds a reachable Jolokia URL for that node
- **THEN** the node becomes manageable, its URL is marked manual, and it is refreshed on the normal schedule

### Requirement: Manual address overrides are never overwritten by discovery

Each node SHALL record where its management URL came from: a seed, derived from the pattern, or
set manually. Discovery MAY replace a derived URL, and SHALL NOT change a seed or manual URL.
Only an explicit update SHALL change a manual URL. This applies independently to the node's
management URL and its Core URL: either may be set manually, a manual value SHALL take
precedence over the value learned from topology, and a node-override request SHALL supply at
least one of the two.

#### Scenario: Override survives rediscovery
- **WHEN** a node's management URL is set manually and rediscovery then runs
- **THEN** that node's URL is unchanged and still marked manual

#### Scenario: A derived URL follows the pattern
- **WHEN** the management URL pattern changes and rediscovery runs
- **THEN** each derived URL is re-derived and re-proved, while seed and manual URLs are unchanged

#### Scenario: Manual Core URL survives rediscovery
- **WHEN** a node's Core URL is set manually and rediscovery then runs
- **THEN** the node's Core URL is unchanged and it remains marked as overridden

#### Scenario: Node override requires at least one URL
- **WHEN** a node-override request supplies neither a management URL nor a Core URL
- **THEN** the request is rejected with a validation message

#### Scenario: Missing side is not a deletion
- **WHEN** a topology response omits the `backup` entry for a pair (for example right after failover)
- **THEN** Rahdar treats the backup side as not currently announced and does not delete the node row

### Requirement: Live node and replication state are read, never configured

The system SHALL determine which endpoint is serving from the polled `Active`
attribute and node health from the polled `Started` attribute, treating a
backup with `Started` true and `Active` false as healthy. It SHALL flag
replication as behind when a node reporting `Backup` true reports `ReplicaSync`
false. It SHALL NOT infer any of this from broker configuration.

#### Scenario: Healthy standby is not reported as down

- **WHEN** a backup reports `Started` true and `Active` false
- **THEN** its state is healthy standby, not down

#### Scenario: Replication behind

- **WHEN** a node reports `Backup` true and `ReplicaSync` false
- **THEN** the cluster health reports replication as not caught up for that pair

### Requirement: Split-brain requires corroborated evidence

The system SHALL flag split-brain only when two endpoints sharing one `NodeID`
both report `Active` true, observed within the same refresh cycle, and the same
condition is still true on the next consecutive refresh cycle. A first
single-cycle observation SHALL be reported as suspected, not critical. Readings
from two different refresh cycles SHALL NOT by themselves raise the flag.

The refresh-cycle counter and the one-cycle corroboration state SHALL be
maintained per cluster by the scrape schedule and advanced only by it. Reading
the topology or health view SHALL NOT advance the counter or the corroboration
state.

#### Scenario: First sighting is suspected

- **WHEN** two nodes with the same `NodeID` first both read `Active` true in one cycle
- **THEN** the health status is suspected split-brain, not critical

#### Scenario: Confirmed on the next cycle

- **WHEN** the same two nodes still both read `Active` true on the next cycle
- **THEN** the health status is critical split-brain

#### Scenario: Planned failover does not false-alarm

- **WHEN** one node reads `Active` true in cycle N and the other reads `Active`
  true only in cycle N+1 (sampling skew during failover)
- **THEN** no split-brain flag is raised

#### Scenario: Reading health does not corroborate

- **WHEN** the health view is requested several times between two refresh cycles
  while a split-brain is suspected
- **THEN** the status stays suspected until the next refresh cycle confirms or clears it

#### Scenario: Cycles are per cluster

- **WHEN** two clusters are being scraped
- **THEN** each advances its own refresh-cycle counter independently and a
  split-brain in one has no effect on the other's corroboration state

### Requirement: Capabilities, topology, and health are separately readable

The system SHALL expose, per cluster, a capabilities view, a topology view
(logical nodes, their endpoints, addresses, roles, and whether each is
manageable or overridden), and a health view (live endpoint per pair,
replication state, and split-brain status).

The topology and health views SHALL be served from the most recent persisted
scrape results, not from a fresh broker probe performed on each read.

#### Scenario: Health view content

- **WHEN** the health view for a cluster is requested
- **THEN** it reports, per logical node, which endpoint is live, whether
  replication is caught up, and the split-brain status (none, suspected, or critical)

#### Scenario: Topology view content

- **WHEN** the topology view for a cluster is requested
- **THEN** each logical node lists its endpoints with role, address, manageable
  flag, and overridden flag

#### Scenario: Reads do not probe the broker

- **WHEN** the topology or health view is requested
- **THEN** the response is built from persisted scrape data and no broker request
  is issued to satisfy the read

### Requirement: The topology graph groups each logical node's endpoints

The topology diagram SHALL render the endpoints of one logical node as the tiles of a single group, in a fixed order that depends only on their names, never on which one serves. The group SHALL show the shared `NodeID` and state the pair's replication in words. A logical node with one endpoint SHALL still render as a group. Two endpoints that both report serving SHALL be shown as split-brain.

#### Scenario: Grouping survives interaction

- **WHEN** an operator scrolls the diagram, or a refresh changes which endpoint of a pair is serving
- **THEN** each group keeps its tiles in the same order and places, and only a tile's mark and words change

#### Scenario: Split-brain reads as two serving endpoints in one group

- **WHEN** a logical node's two endpoints both report serving
- **THEN** both tiles carry the split mark and say serving, and the group's words say two are serving

#### Scenario: A lone endpoint is still a group

- **WHEN** a logical node has one endpoint
- **THEN** it renders as a group containing that one tile

### Requirement: Endpoint state is distinguished by mark shape, not by brightness alone

Each node's state mark SHALL be distinguishable by shape: serving, standby, replication-behind, split, down, unmanaged and unknown each have a distinct glyph, and the state is also written in words on the tile. Colour SHALL enter only for a fault state and SHALL never be the only carrier. The legend SHALL be part of the view, not an overlay, and SHALL name every mark and every link tone the diagram can show.

#### Scenario: Serving and standby are told apart without colour

- **WHEN** a group shows a serving endpoint and a standby endpoint
- **THEN** their glyphs differ in shape, each tile says its state in words, and neither uses colour to say it is healthy

#### Scenario: Legend covers what is drawn

- **WHEN** the topology diagram renders
- **THEN** the legend names each mark and each link tone the diagram can show

### Requirement: An unmanaged endpoint offers the action that fixes it

An endpoint discovered without a usable management URL SHALL say so on its tile, and the node's panel SHALL offer the action that opens the add-a-management-URL flow for it, rather than a disabled control or a direction to navigate elsewhere. Where the panel is rendered without that action, such as a static example, the invitation SHALL be plain text.

#### Scenario: Adding a URL from the graph

- **WHEN** an operator activates the call to action in the panel of an unmanaged node
- **THEN** the add-a-management-URL flow opens for that endpoint

#### Scenario: No dead controls in an example

- **WHEN** the panel is rendered in a context with no add-a-management-URL action
- **THEN** the invitation is shown as text rather than as a disabled button

### Requirement: The graph states its empty and loading conditions

A cluster whose topology holds no nodes SHALL render an explanation of why the diagram is empty, and that Rahdar keeps looking on its own schedule, and not a blank area. The add-a-management-URL flow is deliberately NOT offered here: it attaches a URL to a discovered endpoint, and a cluster with no nodes has none. While the topology is loading, the diagram area SHALL be occupied by a placeholder of the diagram's own size rather than a bare spinner in an empty area.

#### Scenario: Empty cluster

- **WHEN** a cluster's topology contains no nodes
- **THEN** the diagram area explains that Rahdar learns topology from the first broker it reaches, that nothing has answered on the seed address, and that it keeps looking

#### Scenario: Loading

- **WHEN** the topology has not yet loaded
- **THEN** the diagram area shows a placeholder occupying the diagram's area

### Requirement: Topology is discovered from the seed and rediscovered on a schedule

The system SHALL call `listNetworkTopology()` on a reachable node to enumerate every logical
node and its advertised connectors, SHALL persist newly learned nodes, and SHALL derive and
prove their management URLs. It SHALL re-run discovery on its own schedule, at a cadence the
administrator can change at runtime, for every cluster with a reachable manageable node. Each
derived-URL probe SHALL go through the per-node rate limiter. A node whose derived URL did not answer
SHALL be asked again no sooner than ten minutes later, and one whose URL was refused (credentials
rejected, another broker, or the wrong endpoint) only after the pattern, the TLS bundle or the
management account changes.

#### Scenario: Pair discovered from one seed
- **WHEN** discovery runs against a primary whose topology lists a backup
- **THEN** the backup is persisted under the same cluster, with a proved management URL when its derived URL answers with its `NodeID`

#### Scenario: A refused URL is not asked again every interval
- **WHEN** a derived URL rejects the management account and the next discovery interval passes with nothing changed
- **THEN** that URL is not probed again until the pattern or the account changes

#### Scenario: Rediscovery on a schedule
- **WHEN** a broker joins a registered cluster and serves management on the cluster's pattern
- **THEN** within one discovery interval it is persisted as manageable and shown on open topology views without a reload

### Requirement: Every system's cluster is one topology screen

The system SHALL show the topology of an Artemis, a Kafka and a RabbitMQ cluster on one screen, opened from Observe → Topology, with a health summary in words, a diagram of grouped tiles, a panel for the chosen node, a table that states the same facts, and a list of what needs attention. The diagram, the panel, the table and the MCP tool SHALL read one derivation, so they state the same facts. Nothing on the screen SHALL write.

#### Scenario: Kafka brokers by rack

- **WHEN** an operator opens the topology of a Kafka cluster whose brokers report racks
- **THEN** the brokers are grouped by rack, the controller quorum is its own band naming its leader in words, and a link between two brokers that hold copies of the same partition is listed in words under the group it concerns

#### Scenario: A copy is out of sync

- **WHEN** a shared partition has a copy out of sync, or no leader
- **THEN** its link is listed in words as out of sync or offline, not by colour alone, and the attention list names the partitions

#### Scenario: RabbitMQ network split

- **WHEN** two RabbitMQ nodes report that they are partitioned from each other
- **THEN** a broken link between them says so in words, each node's state names the nodes it is partitioned from, and the health summary counts the split

#### Scenario: RabbitMQ federation and shovels

- **WHEN** a RabbitMQ cluster has a federation upstream and a shovel
- **THEN** each remote endpoint is an outside tile named by host and port, a link entry carries the link's state and direction, and no credential from the link's address is shown, logged or returned

#### Scenario: Artemis keeps its pairs

- **WHEN** an operator opens the topology of an Artemis cluster
- **THEN** each primary and its backup are a pair group with who is serving and the replication state in words, and a pair in trouble is stated in words

### Requirement: A load figure is reported or stated as not reported

A tile SHALL show one load figure as a labelled bar with its number: the node's first figure that has a value and a limit (a ratio against the limit), else its first figure with a value as a number. The panel SHALL show all of the node's figures with their limits. A figure the system does not report SHALL read "Not reported" with its reason, and SHALL never be shown as zero. A figure MAY lie beyond its limit, and SHALL then be stated as it is, with the bar full.

#### Scenario: A system that reports no memory

- **WHEN** a Kafka broker's memory is not reported by the system
- **THEN** its tile and panel say "Not reported", the table cell says so, and no zero is drawn

#### Scenario: A figure past its limit

- **WHEN** a RabbitMQ node's memory is above its high watermark
- **THEN** the tile shows the figure as it is, the bar is full, and the words say it is over its limit

### Requirement: A partial or capped read says so

The screen SHALL say, in words, how many nodes answered of how many are known, when a node did not answer and why, and when links were left out and how many. A figure from a capped read SHALL be stated as at least what was read.

#### Scenario: One broker does not answer

- **WHEN** one broker of three is unreachable
- **THEN** its tile says it was not reached with the reason, the strip says two of three answered, and the cluster is not described as healthy

#### Scenario: More edges than the cap

- **WHEN** a Kafka cluster has more than 200 broker pairs sharing partitions
- **THEN** the screen lists the links in trouble, states exactly how many links it left out, and the table still lists every broker

#### Scenario: An incomplete snapshot says at least

- **WHEN** a Kafka cluster holds more topics than one read describes
- **THEN** the topics and partitions are stated as at least their figures, with the reason

### Requirement: A part the system cannot read stays visible and is never healthy

A part of a cluster the system cannot read SHALL stay visible with the system's reason and SHALL NOT be counted as healthy.

#### Scenario: The quorum cannot be read

- **WHEN** a Kafka cluster's controller quorum cannot be read, as in ZooKeeper mode
- **THEN** the quorum stays on the page, says why, and is not counted as a majority

#### Scenario: Fenced brokers are not reported

- **WHEN** a Kafka cluster is KRaft and older than 4.0 and a broker is fenced
- **THEN** the screen says that a fenced broker is not reported before Kafka 4.0, so its absence is not read as healthy

### Requirement: Every state of the screen has its own presentation

Loading, empty, error with a retry, no permission and withheld names SHALL each have a state of their own, in light and dark.

#### Scenario: No permission

- **WHEN** an operator without cluster read opens the topology address
- **THEN** the navigation row is disabled with its reason and the server refuses the read

#### Scenario: Nothing answered

- **WHEN** no node of a registered cluster answers
- **THEN** the screen says so with the reason and offers to retry, and it does not draw an empty diagram as if the cluster had no nodes

### Requirement: Topic names need the destination permission and MCP reads the topology with the screen's permission

The topology SHALL require `cluster:read`. The partitions that need attention SHALL state their counts to a caller with `cluster:read`, and their topic names SHALL be shown only to a caller who also holds `destination:read`; without it the names SHALL be withheld with a note saying so, and the counts SHALL stay. The MCP tool that reads the topology SHALL require the same `cluster:read`, SHALL return the same facts as the screen, and SHALL be held to the same bound as the screen's read.

#### Scenario: A caller reads the cluster but not its topics

- **WHEN** a caller with `cluster:read` and without `destination:read` reads a Kafka topology
- **THEN** the counts are shown, the topic names are withheld, and a note says the names need `destination:read`

#### Scenario: An assistant reads the topology

- **WHEN** an assistant without `cluster:read` calls the topology tool
- **THEN** the call is refused and nothing is read from the cluster

### Requirement: The diagram follows the cluster without moving

A refresh SHALL NOT move a tile that is still present, open or close a group, or change the density tier unless the node count crossed a threshold. A node that appears or disappears SHALL move only the tiles after it in its group and SHALL be announced to assistive technology. A collapsed group that turns troubled SHALL show it in its header and stay collapsed. The chosen node and the view SHALL live in the address.

#### Scenario: A live refresh

- **WHEN** the cluster's state changes while the screen is open
- **THEN** the changed tile updates in place, the others keep their positions, and the chosen node stays chosen

#### Scenario: A healthy group turns troubled while collapsed

- **WHEN** a node of a collapsed group goes down on a refresh
- **THEN** the group stays collapsed, its header shows the danger glyph and words, and nothing below it moves

#### Scenario: A node joins

- **WHEN** a broker joins a rack of 20
- **THEN** its tile takes its place in that rack's order and only the tiles after it in that rack move; when the rack gains a row, the groups below it move down by that row and nothing beside or above it moves; and the join is announced

### Requirement: The diagram is operable by keyboard

The diagram SHALL be one tab stop for its tiles. Arrow keys SHALL move between tiles (left and right to the previous and next, up and down to the nearest tile above and below), Home and End SHALL go to the first and last, Enter SHALL open the panel, and Escape SHALL close it and return focus to the tile. A tile inside a collapsed group is not reachable until the group is opened; the table twin lists every node.

#### Scenario: Keyboard only

- **WHEN** an operator uses only the keyboard
- **THEN** they reach every node of the open groups, open its panel, read its facts and links, and close it with focus returned

### Requirement: The diagram is keyboard reachable and states its interactivity

Every tile SHALL show a visible focus indicator when reached by keyboard. A group header SHALL be a button that says whether it is open, and above 24 nodes the diagram SHALL offer controls to open all groups and to collapse the healthy ones. The diagram SHALL NOT offer pan, zoom or fit controls, and SHALL NOT scroll a tile out of view by itself when a refresh arrives.

#### Scenario: Keyboard focus is visible

- **WHEN** an operator moves focus to a tile with the keyboard
- **THEN** a focus indicator is shown on that tile

#### Scenario: A group states whether it is open

- **WHEN** a group is collapsed
- **THEN** its header is a button that says it is collapsed and how many nodes it holds

### Requirement: Density follows the node count, with hysteresis

The diagram SHALL draw full tiles up to 24 nodes, compact tiles from 25 to 60 and cells above 60. The tier SHALL become denser only when the count passes a threshold and lighter only when it falls to 20 or 50, and a change SHALL be announced in words. A compact tile and a cell SHALL name the state in words unless it is serving, which the glyph and the group's count say.

#### Scenario: A hundred brokers

- **WHEN** a Kafka cluster of 100 brokers is opened
- **THEN** the tiles are cells, the diagram states that tiles are reduced and that the panel and table carry the figures, and every cell shows its glyph and bar, with its state in words unless it is serving

#### Scenario: A count that hovers

- **WHEN** a cluster's node count moves between 24 and 25 on successive refreshes
- **THEN** the tier changes once, at 25, and does not change back until the count is 20 or fewer

### Requirement: A group states its health and can be collapsed

Every group SHALL have a header that shows its tone as a glyph and in words, its own words (readable without hovering), and an aggregate of its nodes by state ("18 serving, 1 behind, 1 down"). On first render, a group whose tone is not ok SHALL be open, and a healthy group SHALL be open when the diagram has at most 24 nodes and collapsed otherwise. Afterwards only the operator opens or closes a group, and choosing a node opens its group.

#### Scenario: A healthy group has no blank line

- **WHEN** a healthy group has no words of its own
- **THEN** the line its words would take shows its busiest node and its version, at the same height as a troubled group's words, so a refresh that turns it troubled moves nothing

#### Scenario: A large cluster with one bad rack

- **WHEN** a cluster of 100 brokers opens with one rack down and four healthy
- **THEN** the troubled rack is open, the four healthy ones show their headers with "20 of 20 serving", and the operator can open any of them

### Requirement: Links are stated in words

A link between two nodes SHALL be stated as an entry with its tone, its direction when it has one, its count and its words, in one vocabulary used for every system. A link in trouble SHALL be listed under the group of its source node; every link of the chosen node SHALL be listed in its panel; links that are in step are counted, not listed, once there are more than 12. The number of links a cap left out SHALL be exact.

#### Scenario: A broken shovel

- **WHEN** a RabbitMQ shovel is failing
- **THEN** the group of its source node lists it as broken, with its direction and its words, and the table and the panel agree

### Requirement: A rolling upgrade is stated from the versions that answer

When the nodes that answered report more than one version, the topology SHALL say so in a note ("Mixed versions: 2.43.0 on 2 nodes, 2.44.0 on 4 nodes. An upgrade may be in progress."), and SHALL add the mixed versions to the words of a group whose own members differ, with the tone at least warn. A node whose version is not reported SHALL say "Not reported" on its version fact, and a system that reports no per-node version SHALL NOT be described as having none mixed.

#### Scenario: One backup runs the next version

- **WHEN** an Artemis pair's primary reports 2.43.0 and its backup 2.44.0
- **THEN** the pair's words say the versions are mixed, its tone is warn, and the topology note names the versions and node counts

#### Scenario: Kafka reports one version for the cluster

- **WHEN** a Kafka cluster is read
- **THEN** each broker's version fact says "Not reported" with the reason that Kafka reports a version for the cluster, and no note claims the versions agree

### Requirement: The diagram keeps to stated budgets

At 100 nodes in a real browser, the diagram SHALL be ready within 400 ms of mount, a change of the chosen node SHALL settle within 100 ms, opening or closing a group of 20 within 100 ms, and scrolling the diagram SHALL cause no long task over 50 ms. The diagram SHALL hold no more than 1,500 elements at 100 nodes.

#### Scenario: Budgets at the largest proven size

- **WHEN** the browser test mounts the diagram with 100 nodes
- **THEN** the readiness, selection and expand times and the element count are within the budgets, and no long task over 50 ms occurs while it scrolls

### Requirement: Topology reads health, figures and attention through the Overview's parts and is not the landing

Topology's health summary, the system's figures and the list of what needs attention SHALL be the same shared parts the cluster's Overview uses, so each reads the same on both. Topology SHALL NOT be the cluster's landing page.

#### Scenario: Topology is not the landing

- **WHEN** an operator opens a cluster's address
- **THEN** the cluster's Overview is shown, and Topology opens only from its own entry, its shortcut or a link

#### Scenario: The same figures as the Overview

- **WHEN** an operator reads the Kafka figures on a cluster's Overview and on its Topology
- **THEN** each figure has the same label, value, floor wording and reason on both

### Requirement: A Classic network draws each broker and its links

The topology of a Classic cluster SHALL draw one group per store group and one `network` edge between two brokers
linked by a network bridge, named by its connector, undirected when duplex. A network of two or more brokers with no
link SHALL say that messages do not flow between them.

#### Scenario: A duplex connector

- **WHEN** broker-a has a duplex network connector to broker-b
- **THEN** the topology shows two broker groups and one undirected edge "Network connector a-to-b, duplex"

#### Scenario: No link

- **WHEN** two brokers have no bridge between them
- **THEN** the strip shows "Network links 0" as a warning with the reason "No network link: messages do not flow between these brokers."

#### Scenario: Split brain stays per broker

- **WHEN** both nodes of one store group serve
- **THEN** only that group shows "Two nodes serve one store"

### Requirement: Discovery asks each stored node at every endpoint it has

Topology rediscovery SHALL seed each stored node with all its stored endpoints, data plane included, so a system that
needs a data endpoint to connect is discovered without error.

#### Scenario: Classic rediscovery

- **WHEN** rediscovery runs for a Classic cluster every ten seconds
- **THEN** no "needs an openwire endpoint" failure is logged and the topology is current

#### Scenario: A node that stopped answering

- **WHEN** one stored node does not answer rediscovery
- **THEN** the other nodes are still read and the node is reported unreached
