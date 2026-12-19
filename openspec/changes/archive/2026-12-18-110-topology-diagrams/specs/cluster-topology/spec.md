## MODIFIED Requirements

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

### Requirement: Every system's cluster is one topology screen

The system SHALL show the topology of an Artemis, a Kafka and a RabbitMQ cluster on one screen, opened from Observe → Topology, with a health strip in words, a diagram of grouped tiles, a panel for the chosen node, a table that states the same facts, and a list of what needs attention. The diagram, the panel, the table and the MCP tool SHALL read one derivation, so they state the same facts. Nothing on the screen SHALL write.

#### Scenario: Kafka brokers by rack

- **WHEN** an operator opens the topology of a Kafka cluster whose brokers report racks
- **THEN** the brokers are grouped by rack, the controller quorum is its own band naming its leader in words, and a link between two brokers that hold copies of the same partition is listed in words under the group it concerns

#### Scenario: A copy is out of sync

- **WHEN** a shared partition has a copy out of sync, or no leader
- **THEN** its link is listed in words as out of sync or offline, not by colour alone, and the attention list names the partitions

#### Scenario: RabbitMQ network split

- **WHEN** two RabbitMQ nodes report that they are partitioned from each other
- **THEN** a broken link between them says so in words, each node's state names the nodes it is partitioned from, and the health strip counts the split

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

## REMOVED Requirements

### Requirement: The graph is keyboard reachable and states its interactivity

**Reason**: The diagram is no longer a canvas: there are no zoom, fit or re-fit controls or viewport to keep. Its keyboard and visibility rules are restated in "The diagram is keyboard reachable and states its interactivity".

**Migration**: None for data. Operators open and close groups instead of panning and zooming.

## ADDED Requirements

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
