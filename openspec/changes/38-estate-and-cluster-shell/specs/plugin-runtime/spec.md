## ADDED Requirements

### Requirement: Plugins contribute to the estate and to a cluster separately

A plugin MAY contribute estate navigation entries, listed under the estate's Plugins heading whatever heading they name, leading into the plugin's own namespace and taking no keyboard letter. A plugin MAY contribute settings sections to the estate's Settings, which receive no cluster and SHALL NOT be scoped to a broker system, or to a cluster's Settings, which receive the cluster; both are listed under Plugins. A bundle breaking these rules SHALL be refused with the reason.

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
