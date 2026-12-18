## ADDED Requirements

### Requirement: A plugin's estate entry may sit under Messaging

A plugin's estate navigation entry naming the Messaging heading SHALL be listed under Messaging; an entry naming any other heading SHALL be listed under Plugins. Either SHALL still be gated by a global permission.

#### Scenario: A plugin's estate entry under Messaging
- **WHEN** an active plugin contributes an estate navigation entry naming the Messaging heading, gated by its global permission `acme-notes:overview`
- **THEN** the entry is listed under Messaging in the estate sidebar

### Requirement: A plugin handles estate stream topics

A plugin MAY declare `estateStreamTopics`, a handler per stream topic its descriptor declares, called with the frame's cluster id, its data and an `invalidate` function on pages outside any cluster. The console SHALL open the estate stream only when an enabled plugin declares one, SHALL hold at most one estate stream per tab, and SHALL refuse a bundle that handles a topic its descriptor does not declare, naming the topic.

#### Scenario: Live updates on a plugin's estate page
- **WHEN** `acme-notes` declares `estateStreamTopics` for `acme-notes`, and a note changes on cluster A while a user who may read A has the plugin's estate page open
- **THEN** the handler runs with cluster A's id and the page refreshes without a reload

#### Scenario: An undeclared estate topic
- **WHEN** a plugin bundle handles `acme-other` in `estateStreamTopics` and its descriptor does not declare it
- **THEN** the bundle's UI is refused with a reason naming the topic, and the rest of the console works

#### Scenario: No estate topic, no stream
- **WHEN** no enabled plugin declares an estate stream topic and a user opens the Dashboard
- **THEN** the console opens no estate stream

## MODIFIED Requirements

### Requirement: Plugins contribute to the estate and to a cluster separately

A plugin MAY contribute estate navigation entries, leading into its own namespace and taking no keyboard letter, listed under the heading the Messaging rule allows. A plugin MAY contribute settings sections to the estate's Settings, which receive no cluster and SHALL NOT be scoped to a broker system, or to a cluster's Settings, which receive the cluster; both are listed under Plugins. A bundle breaking these rules SHALL be refused with the reason.

#### Scenario: A plugin's estate entry

- **WHEN** an active plugin contributes an estate navigation entry naming the Overview heading
- **THEN** the entry is listed under Plugins in the estate sidebar

#### Scenario: An entry outside the plugin's namespace

- **WHEN** a plugin bundle contributes an estate navigation entry whose path is outside its namespace
- **THEN** the bundle's UI is refused with a reason naming the entry, and the rest of the console works

#### Scenario: A system-scoped estate settings section

- **WHEN** a plugin bundle contributes an estate settings section scoped to the Artemis system
- **THEN** the bundle's UI is refused with the reason

#### Scenario: A cluster settings section

- **WHEN** an active plugin contributes a cluster settings section
- **THEN** it is listed under Plugins on every cluster's Settings and receives that cluster's id
