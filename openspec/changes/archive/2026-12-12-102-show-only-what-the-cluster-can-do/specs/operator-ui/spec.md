## ADDED Requirements

### Requirement: Every way into a hidden feature explains itself

A feature the cluster cannot do SHALL have no sidebar row, command-palette entry, `g` shortcut, slot action, row action, selection action or form option. The address of a hidden view SHALL show "Not available on this cluster" with the reason and how to turn it on, and a link to the feature in Supported features; a feature that cannot exist on the system SHALL say so in those words instead. A search in the command palette for a hidden feature SHALL answer with why it is off here, and a shortcut for one SHALL say so and offer the reason. A remembered last place whose feature is hidden SHALL fall back to the first view the cluster offers.

#### Scenario: A direct address
- **WHEN** an operator opens the address of Schemas on a Kafka cluster with no schema registry
- **THEN** the page is titled Schemas, says it is not available on this cluster, gives the reason and the remedy, and links to the feature's row in Supported features

#### Scenario: Not applicable
- **WHEN** an operator opens the address of Routes on a Kafka cluster
- **THEN** the page says routing does not exist on Kafka and gives no remedy

#### Scenario: The palette
- **WHEN** an operator searches the palette for a hidden feature
- **THEN** a group "Not on this cluster" lists it with its reason, and Enter opens its row in Supported features

#### Scenario: A shortcut
- **WHEN** an operator presses `g` and the letter of a hidden view
- **THEN** a notice says it is not available on this cluster, with an action to see why

#### Scenario: Keyboard
- **WHEN** a keyboard user opens the unavailable page
- **THEN** focus starts on the heading and the remedy's copy button and both links are reachable in order

### Requirement: Supported features lists every feature of the cluster

Cluster settings SHALL have a Supported features section that lists every feature the cluster's system declares, grouped as the sidebar is, each with its state in words, its reason and its remedy. It SHALL offer a filter to the features that are not available, a search, a link to one feature that opens and scrolls to its row, and a copy control on every snippet. Features that cannot exist on the system SHALL be in a closing group that is collapsed. It SHALL state when it was assessed, say when the list is stale or pending, withhold hosts and snippets from a caller without the connection permission, and show no count of features that are off.

#### Scenario: Remedy kinds
- **WHEN** an unavailable feature is opened
- **THEN** its remedy reads as a target version, a copyable configuration snippet, a broker plugin to enable, the rights to grant the account, or a Rahdar plugin's own text

#### Scenario: A deep link
- **WHEN** the section is opened with a feature in the address
- **THEN** that row is open, scrolled into view and focused without moving the page on later filter changes

#### Scenario: States
- **WHEN** the section is loading, pending, stale, redacted, in error, empty after a filter or has nothing unavailable
- **THEN** each says so in words and offers the next step

#### Scenario: Reduced motion
- **WHEN** the operator prefers reduced motion
- **THEN** rows open and the deep link scrolls without animation

### Requirement: A feature that changes under an open page is explained

When a feature becomes unavailable while its page is open, the page SHALL stay and show a notice with the reason and the time of the data, and its controls SHALL go away. When a write is refused for the account's authority, the failed outcome SHALL say what changed and link to Supported features, and the control SHALL go away when the dialog closes. A feature that becomes available SHALL appear without an interruption.

#### Scenario: Becomes unavailable
- **WHEN** a ledger update makes the open page's feature unavailable
- **THEN** a notice names the reason and the time, and the controls are removed

### Requirement: A read on a partly upgraded cluster carries a node note

A page whose feature is available but not reported by every node SHALL show one notice under its header naming the nodes that do not report it and what they need, which SHALL stay while the nodes differ.

#### Scenario: Mixed nodes
- **WHEN** a read feature is available and two nodes do not report it
- **THEN** one notice names both nodes and the release they need

### Requirement: A target-cluster picker lists only clusters that can take the action

A picker of target clusters SHALL list only the clusters whose ledger lets the action run, and SHALL say how many it left out with a link to the first one's Supported features.

#### Scenario: Omitted clusters
- **WHEN** two clusters cannot receive moved messages
- **THEN** the picker omits them and says two clusters are not listed

## MODIFIED Requirements

### Requirement: An unavailable capability is explained where the action would be

Where an operation is unavailable because the cluster cannot do it, its control SHALL NOT be shown, and the cluster's Supported features SHALL list it with the reason and the change that would enable it. Where an operation is unavailable because the user lacks a permission, the control SHALL be present and disabled with the reason. Where a capability is not yet known rather than known to be missing, the control SHALL be shown and enabled with the uncertainty stated, so that an operator is not blocked by the absence of evidence.

The explanation of a disabled control SHALL be reachable by keyboard and SHALL NOT be available only on hover.

#### Scenario: A missing capability explains itself in place

- **WHEN** a cluster cannot perform an operation
- **THEN** the control is not shown, and Supported features lists the operation with the reason and the change that would enable it

#### Scenario: A missing permission explains itself in place

- **WHEN** the user lacks the permission an operation needs
- **THEN** the control is visible and disabled, with the reason

#### Scenario: An unknown capability does not block the operator

- **WHEN** a capability has not yet been established
- **THEN** the control is enabled and the uncertainty is stated

#### Scenario: The explanation is reachable without a pointer

- **WHEN** a keyboard user reaches a disabled control
- **THEN** the reason is available to them without hovering
