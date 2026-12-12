## ADDED Requirements

### Requirement: A cluster's features are assessed into one ledger

Rahdar SHALL assess every cluster into one ledger of features. Each entry SHALL carry an id, a label, a group, whether it reads or writes, a state (AVAILABLE, UNAVAILABLE, UNKNOWN or NOT_APPLICABLE), a reason, and, where something can be done, a remedy of one kind: a broker version, a configuration change, a broker plugin, the connection account's rights, or a Rahdar plugin. The replica that owns the cluster SHALL assess it and store the result; every replica SHALL read the stored ledger, and no page view SHALL call a broker to answer for it.

A feature whose system or resource class the cluster lacks, or that the driver reports as not applicable, SHALL be NOT_APPLICABLE. A feature with a requirement that is known unavailable SHALL be UNAVAILABLE with that requirement's reason and remedy. Otherwise a feature with an unknown requirement SHALL be UNKNOWN, and any other SHALL be AVAILABLE.

#### Scenario: A capability the cluster lacks

- **WHEN** a Kafka cluster has no schema registry
- **THEN** the feature `kafka.schemas` is UNAVAILABLE with the driver's reason and its remedy

#### Scenario: A feature that cannot exist on the system

- **WHEN** the ledger of a Kafka cluster is read
- **THEN** `routing` is NOT_APPLICABLE with the reason, and never UNAVAILABLE

#### Scenario: A capability not yet established

- **WHEN** no management write has been attempted on an Artemis cluster
- **THEN** every write feature is UNKNOWN, and the screens still offer it

#### Scenario: A write waits for every node

- **WHEN** a write feature needs release R and one of the nodes that take commands runs an older release
- **THEN** the feature is UNAVAILABLE, its reason names the nodes still behind and R, and its entry lists each node's release

#### Scenario: A read needs one node

- **WHEN** a read feature needs release R and some nodes run an older release
- **THEN** the feature is AVAILABLE and its entry lists the nodes that do not report it

#### Scenario: A node whose release is unknown

- **WHEN** a node has not reported its release
- **THEN** it counts as unknown for the requirement, never as unsupported

#### Scenario: A feature lights up after an upgrade

- **WHEN** the last node is upgraded to a release that has the feature
- **THEN** the feature is AVAILABLE in the next assessment, within a minute of the topology reading the new release, without registering the cluster again

#### Scenario: The broker is down

- **WHEN** an assessment cannot reach the cluster
- **THEN** the ledger keeps its last entries, is marked stale with the time of the last assessment, and no known state becomes unknown

#### Scenario: A periodic assessment does not flicker

- **WHEN** a periodic assessment finds a feature less capable than the stored ledger says
- **THEN** the stored ledger changes only when the next assessment finds the same, while a refusal, a release change or a connection edit applies at once

#### Scenario: Replicas agree

- **WHEN** two replicas serve the same cluster
- **THEN** both return the same ledger revision, and only the replica that owns the cluster assesses it

#### Scenario: Before the first assessment

- **WHEN** a cluster has not been assessed yet
- **THEN** the ledger is marked pending, features that need only the system, kinds or extensions are decided, and features that need the broker are unknown

#### Scenario: A plugin's check fails

- **WHEN** a plugin's feature check times out or throws
- **THEN** only that feature is unknown, with the reason that the check did not answer

#### Scenario: A caller without the connection permission

- **WHEN** a caller who may see the cluster but not edit its connection reads the ledger
- **THEN** hosts, node releases and configuration snippets are withheld, the reasons are generic, and the entry says it is redacted

#### Scenario: A plugin claims an id it does not own

- **WHEN** a plugin declares a cluster feature outside its own namespace, or one a built-in feature uses
- **THEN** the plugin is refused

#### Scenario: A request for an unavailable feature

- **WHEN** a request changes something through a feature that is UNAVAILABLE for the cluster
- **THEN** it is refused with 409 and the feature's reason, and a request for a NOT_APPLICABLE feature is answered as not found

### Requirement: A refused write can be tried again

A write refused for the connection account's authority SHALL record the feature as unavailable. Editing the cluster's credentials or a node SHALL reset that evidence to unknown. A user who may update the cluster SHALL be able to reset it from the remedy, the reset SHALL be audited, and the next write SHALL settle the state.

#### Scenario: The account is fixed on the broker

- **WHEN** the operator grants the account the right and chooses to allow a new attempt
- **THEN** write features are UNKNOWN, the controls return, and the first successful write makes them AVAILABLE

#### Scenario: Credentials are edited

- **WHEN** the connection's credentials are edited
- **THEN** the write evidence is reset to unknown

## MODIFIED Requirements

### Requirement: Capabilities requiring a newer broker are gated and explained
An operation with no fallback that needs a broker version above a node's version SHALL be unavailable until every node that takes commands runs a release that has it. It SHALL be reported in the cluster's ledger with its reason, the release it needs and each node's release, and the console SHALL state the release where the feature is listed.

#### Scenario: Older broker
- **WHEN** an operation needs a newer version than every node of the cluster runs
- **THEN** its state is unavailable, and the feature is not offered, with the required version in its remedy

#### Scenario: Mixed versions in one cluster
- **WHEN** the nodes of one cluster run different versions, as during a rolling broker upgrade
- **THEN** a write is unavailable until every node supports it, and a read is available and names the nodes that do not report it

#### Scenario: Version not known
- **WHEN** no node has reported its version
- **THEN** the operation's state is unknown, and the feature stays offered with the uncertainty stated

### Requirement: A capability may be not applicable

Each ledger entry SHALL carry whether the feature can exist on the cluster's system. A feature that cannot exist on a system SHALL be NOT_APPLICABLE with its reason, and SHALL never be unavailable. A feature the system could offer but this connection cannot SHALL stay unavailable, or unknown until tried. On Kafka, Routing (diverts and bridges) SHALL be the not-applicable entry; Move and Delete SHALL be unavailable with the append-only reason; Copy SHALL be unknown until tried.

#### Scenario: Routing on Kafka

- **WHEN** the ledger of a Kafka cluster is read
- **THEN** Routing (diverts and bridges) is not applicable with a reason

#### Scenario: Move and delete on Kafka

- **WHEN** the ledger of a Kafka cluster is read
- **THEN** Move and Delete are unavailable with the append-only reason

#### Scenario: Artemis is unchanged

- **WHEN** the ledger of an Artemis cluster is read
- **THEN** no entry is not applicable
