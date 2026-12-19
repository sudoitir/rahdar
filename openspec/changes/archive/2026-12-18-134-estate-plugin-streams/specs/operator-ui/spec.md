## ADDED Requirements

### Requirement: Estate pages report the estate stream's state

An estate page SHALL report the estate stream's state (connecting, live, reconnecting, offline) in the same freshness indicator a cluster page uses, whenever the estate stream is open, and SHALL show no state when no estate stream is open. Inside a cluster, the estate stream SHALL be closed.

#### Scenario: The freshness bar on an estate page
- **WHEN** an operator opens a plugin's estate page that declares estate stream topics and the stream connects
- **THEN** the freshness indicator says the view is live

#### Scenario: The stream drops
- **WHEN** the estate stream cannot reconnect after its retries
- **THEN** the freshness indicator says the view is offline, in words

#### Scenario: Entering a cluster closes it
- **WHEN** the operator moves from that estate page into a cluster
- **THEN** the estate stream is closed and the cluster's stream reports the state

### Requirement: Plugin entries may join the Messaging heading

The estate's Messaging heading SHALL list Subscriptions first, then the plugin entries that name Messaging, each disabled and naming its permission for a viewer who lacks it.

#### Scenario: A plugin entry under Messaging
- **WHEN** an active plugin contributes an estate entry naming Messaging and an operator holds its global permission
- **THEN** the entry is listed under Messaging after Subscriptions, and it is disabled, naming the permission, for an operator who lacks it
