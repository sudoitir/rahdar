## Purpose

Defines the capability probe: how Rahdar classifies what a given broker
connection can do, the three-state status model, and the contract that an
unavailable feature is always explained and always accompanied by the exact
`broker.xml` change that would enable it.

## Requirements

### Requirement: A connection is classified into four capability classes

For every registered cluster the system SHALL determine, per connection, a
status for each of `MANAGEMENT_READ`, `MANAGEMENT_WRITE`, `NOTIFICATIONS`, and
`MESSAGE_IO`.

#### Scenario: Probe runs at registration

- **WHEN** a cluster is registered or its connection is checked
- **THEN** the response includes a status for all four capability classes

### Requirement: Capability status is three-state with a reason

Each capability status SHALL be exactly one of `AVAILABLE`, `UNAVAILABLE`, or
`UNKNOWN`, and SHALL carry a human-readable reason string. `UNKNOWN` SHALL be
used when Rahdar cannot determine the capability without taking an action it is
not permitted to take in this phase.

#### Scenario: Reason accompanies every status

- **WHEN** a capability status is returned
- **THEN** it includes a non-empty reason explaining how the status was reached

### Requirement: MANAGEMENT_READ reflects a successful read

`MANAGEMENT_READ` SHALL be `AVAILABLE` when the broker MBean is resolved and a
broker attribute read returns success, and `UNAVAILABLE` otherwise.

#### Scenario: Reads succeed

- **WHEN** the `search` resolves the broker MBean and an attribute read returns 200
- **THEN** `MANAGEMENT_READ` is `AVAILABLE`

#### Scenario: Reads rejected

- **WHEN** attribute reads return 403
- **THEN** `MANAGEMENT_READ` is `UNAVAILABLE` with a reason naming the rejection

### Requirement: NOTIFICATIONS reflects the Core subscription outcome

`NOTIFICATIONS` SHALL be a determined verdict, not a fixed `UNKNOWN`. The system
SHALL derive it from the outcome of the cluster's Core subscription rather than
by opening a connection during the capability read:

- `AVAILABLE` when Rahdar holds at least one open subscription to
  `activemq.notifications` for the cluster. The reason SHALL note that
  connection, session, delivered, and expired events additionally require
  `NotificationActiveMQServerPlugin`, and the snippet for that plugin SHALL be
  shipped, because an idle broker cannot be distinguished from one missing the
  plugin.
- `UNAVAILABLE` when a subscription was attempted and refused for lack of
  permission, with the `activemq.notifications` security-setting snippet
  (`consume` and `createNonDurableQueue`).
- `UNAVAILABLE` when no serving node has a resolvable Core URL, with the CORE
  acceptor snippet.
- `UNAVAILABLE` with the classified connection error for any other subscription
  failure.
- `UNKNOWN` only until the first scrape cycle has produced a subscription
  outcome.

The probe SHALL still report the Jolokia-visible preconditions — whether a
CORE-protocol acceptor and the `activemq.notifications` address exist — within
the reason text.

#### Scenario: Subscribed

- **WHEN** Rahdar holds an open `activemq.notifications` subscription for the cluster
- **THEN** `NOTIFICATIONS` is `AVAILABLE` and the reason ships the notification-plugin snippet with the note that an idle broker looks the same as one missing the plugin

#### Scenario: Subscription refused for permission

- **WHEN** the broker refuses the subscription because the user lacks `consume` or `createNonDurableQueue` on `activemq.notifications`
- **THEN** `NOTIFICATIONS` is `UNAVAILABLE` and the reason ships the security-setting snippet naming both permissions

#### Scenario: No Core URL

- **WHEN** no serving node of the cluster has a resolvable Core URL
- **THEN** `NOTIFICATIONS` is `UNAVAILABLE` and the reason ships the CORE acceptor snippet

#### Scenario: Not yet determined

- **WHEN** the first scrape cycle for a newly registered cluster has not completed
- **THEN** `NOTIFICATIONS` is `UNKNOWN` with a reason saying the first probe has not run, and the reason still reports the Jolokia-visible preconditions

#### Scenario: Capability read does not open a connection

- **WHEN** a capability read is served for a cluster
- **THEN** it returns the cached subscription verdict without opening a Core connection during the request

#### Scenario: Preconditions visible

- **WHEN** the broker has a CORE acceptor and the `activemq.notifications` address and Rahdar holds an open subscription
- **THEN** `NOTIFICATIONS` is `AVAILABLE` and the reason notes both preconditions are present alongside the notification-plugin snippet

#### Scenario: Precondition missing

- **WHEN** the broker exposes no CORE-protocol acceptor
- **THEN** `NOTIFICATIONS` is `UNAVAILABLE` and the reason notes the CORE acceptor is absent

### Requirement: Every not-available capability ships a broker.xml snippet

When a capability is `UNAVAILABLE`, or `UNKNOWN` for a reason the operator can
fix in configuration, the capability result SHALL include the exact `broker.xml`
snippet that would enable it. The `NOTIFICATIONS` snippets SHALL include both a
`security-setting` for `activemq.notifications` granting `consume`,
`createNonDurableQueue`, and `deleteNonDurableQueue` in one block, and a
`NotificationActiveMQServerPlugin` configuration enabling connection, session,
delivered, and expired notifications.

#### Scenario: Notifications hint is complete

- **WHEN** the `NOTIFICATIONS` capability is returned
- **THEN** it includes a `security-setting` snippet that restates every required
  permission in a single most-specific block, and a plugin snippet with the four
  `SEND_*` flags

#### Scenario: No silent gaps in the UI

- **WHEN** the frontend renders a capability that is not `AVAILABLE`
- **THEN** it shows the reason and the `broker.xml` snippet rather than hiding
  the related controls

#### Scenario: A snippet the declaration can apply links there

- **WHEN** a registered cluster's capability snippet consists, wholly or in part, of address or security settings
- **THEN** the ledger states which part the declared configuration can apply over the management API and which still needs `broker.xml`, and links into the cluster's recommended configuration, where the entry is seeded from what the node is running

### Requirement: A capability gap declares whether Rahdar can close it

Every capability gap SHALL declare whether Rahdar can close it over the management
API, and the ones it cannot SHALL be named with their `broker.xml` fragment rather
than omitted. A gap that is an address setting or a security setting is appliable;
`broker-plugins`, `acceptors`, and any change needing `artemis-roles.properties`
never are, because no management operation writes them.

An appliable gap SHALL carry the whole entry that would be written, seeded from
what the node currently resolves for that match — a runtime write replaces the
entry rather than merging into it, so an entry carrying only the recommended keys
would silently reset every other key on the match.

#### Scenario: The appliable and the manual are both listed

- **WHEN** the recommendations for a cluster are requested
- **THEN** each one states whether Rahdar can apply it, an appliable one carries the
  full entry and the keys it itself sets, and a manual one carries the `broker.xml`
  fragment and the reason no management operation can write it

#### Scenario: No node could be read

- **WHEN** no live node answers the read the recommendations are seeded from
- **THEN** the result says which node it was seeded from is unknown and the entries
  carry only their own keys, rather than presenting an unseeded entry as a full one

#### Scenario: A gap that has been closed stops being recommended

- **WHEN** an appliable recommendation has been declared and applied, and the probe runs again
- **THEN** that capability is no longer recommended, because the probe reads the
  setting back rather than reporting a fixed sentence

### Requirement: Native slow-consumer detection is reported three-state with its snippet

The system SHALL report whether the broker's own slow-consumer detection is configured,
using the same three-state grammar as every other capability: configured, not configured,
or unknown. The broker echoes `slowConsumerThreshold` once one is set and omits it
otherwise, so an absent threshold SHALL be reported as **not configured** — a fact the
operator can act on. The state is **unknown** only when the address-settings read
itself fails.

Where the state is not "configured", the result SHALL include the exact `broker.xml`
snippet that enables native slow-consumer detection, including the threshold, the check
period, and the policy.

#### Scenario: No threshold set

- **WHEN** the broker's address-settings read returns no slow-consumer threshold
- **THEN** native slow-consumer detection is reported as not configured, with the
  enabling `broker.xml` snippet

#### Scenario: The settings cannot be read

- **WHEN** the address-settings read fails
- **THEN** native slow-consumer detection is reported as unknown, because nothing
  was observed either way

#### Scenario: Detection configured

- **WHEN** the broker returns a slow-consumer threshold, check period, and policy
- **THEN** native slow-consumer detection is reported as configured, with those values

#### Scenario: Detection off

- **WHEN** the broker exposes the slow-consumer threshold and reports it disabled
- **THEN** native slow-consumer detection is reported as not configured, with the
  enabling `broker.xml` snippet

### Requirement: A node's effective configuration is readable on its own

The system SHALL report the configuration one node is effectively running with —
broker attributes, address settings, security settings and acceptors, as the broker
resolves them — addressable by that node alone, without requiring a second node to
compare it against.

This SHALL be the broker's resolved runtime configuration, never the contents of a
configuration file: the system does not read or write `broker.xml`.

A node that cannot be read SHALL be reported as unavailable with the reason. An
empty configuration SHALL NOT be returned in its place, because an absence
presented as a fact is indistinguishable from a node that is genuinely configured
with nothing.

Where the number of address-setting matches resolved is capped, the response SHALL
state how many were read of how many were known.

#### Scenario: One node's settings are readable alone

- **WHEN** an operator asks what a single node is configured with
- **THEN** its effective configuration is returned without naming a second node

#### Scenario: An unreadable node is not reported as unconfigured

- **WHEN** a node's configuration cannot be read
- **THEN** the result says so and gives the reason, rather than returning an empty
  configuration

### Requirement: Message capture is a capability, reported three-state with its snippet

The system SHALL report, per connection, whether it can install a message capture tap. The
answer SHALL be three-state — available, not available, or not yet established — on the same
terms as every other capability.

Capture requires more than management write: it requires the authority to manage diverts, to
create an address and a queue, to set an address setting, and to restrict access to the
address it creates. Where any of these is refused, the system SHALL name **which** one was
refused, because they are granted separately and an operator told only "capture is
unavailable" cannot act on it.

Each unavailable element SHALL ship the broker configuration that would grant it.

Capture SHALL NOT be blocked because the capability has not yet been established. An
unattempted capability is unknown, not unavailable, and the attempt itself is what
establishes it.

#### Scenario: A refused element is named with its remedy

- **WHEN** Rahdar's broker identity may manage diverts but may not set a security setting on the address it would create
- **THEN** the capability reports that specific refusal and ships the configuration that would grant it

#### Scenario: An unestablished capture capability does not block the operator

- **WHEN** no capture has been attempted on a connection
- **THEN** the capability is reported as not yet established and the operator is still offered the action

### Requirement: A supported Artemis version range is stated
The documentation SHALL state the minimum (2.33.0) and latest tested (2.57.0) Artemis versions, the images
they are tested with, and how the range was established. The range SHALL be defined once in the backend and
used by registration, the UI and CI.

#### Scenario: Reading the matrix
- **WHEN** a user opens the supported versions page
- **THEN** the minimum, the latest tested version and the images CI tests are listed, with how the minimum was chosen

#### Scenario: Classic
- **WHEN** a user looks for ActiveMQ Classic
- **THEN** the page states it is not supported

### Requirement: Every operation works across the supported range, or falls back
An operation whose management call is newer than the minimum SHALL fall back to an equivalent call the older
broker has, when one exists. Creating a divert SHALL use the JSON `createDivert` and, on a broker without it
(before 2.38.0), the positional form carrying the same fields.

#### Scenario: Divert on a broker older than 2.38
- **WHEN** a divert is created, directly or by message capture, a plugin tap or a configuration apply, on a broker older than 2.38.0
- **THEN** the divert is deployed with the requested name, routing name, addresses, exclusivity, filter and routing type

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

### Requirement: CI tests the minimum and the latest supported versions
The continuous integration pipeline SHALL run the integration suite against a broker at the minimum and at the
latest tested version.

#### Scenario: Range moves
- **WHEN** the supported range changes in the backend
- **THEN** the build fails until the pipeline's broker versions change with it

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

#### Scenario: A caller who may not edit the cluster

- **WHEN** a caller who may see the cluster but not edit its connection reads the ledger
- **THEN** hosts, node releases and configuration snippets are withheld, the reasons are generic, and the entry says it is redacted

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

### Requirement: A ledger entry states its cause and the cluster its mode

The system SHALL carry on each ledger entry a cause of `version`, `mode` or `configuration` when the driver gives one, and SHALL state on the features view the cluster's metadata mode as `kraft`, `zookeeper` or `unknown`. Supported features SHALL word the cause (a release to reach, a mode, a setting) and SHALL state the mode, and an unknown mode SHALL be shown as unknown.

#### Scenario: A feature needs a release

- **WHEN** a feature is unavailable because brokers lack an API
- **THEN** its entry has cause `version` and Supported features says which release to upgrade every broker to

#### Scenario: A ZooKeeper-mode cluster

- **WHEN** an operator opens Supported features of a ZooKeeper-mode cluster
- **THEN** the page says the cluster runs in ZooKeeper mode and is reached through its brokers, and the quorum entry has cause `mode`

#### Scenario: The mode is not known

- **WHEN** the cluster has not reported its mode
- **THEN** the page says the mode is unknown and does not guess

### Requirement: A successful write is evidence on every system

For a cluster registered by declared nodes, a successful management write SHALL make management write, moving,
copying, deleting and purging messages, managing subscriptions and destinations and closing connections available, as
it does for Artemis, unless a probe established them unavailable.

#### Scenario: After a Classic purge

- **WHEN** an operator purges a Classic queue successfully
- **THEN** the features of the cluster show those capabilities available, not unknown

#### Scenario: A refusal stays

- **WHEN** the probe established `management.write` unavailable
- **THEN** a later success elsewhere does not mark it available

### Requirement: A feature its mode lacks is not applicable

A capability unavailable because of the cluster's mode SHALL be not applicable: hidden from navigation and listed in
Supported features in a group named for the mode, with the reason.

#### Scenario: A ZooKeeper-mode Kafka cluster

- **WHEN** an operator opens Supported features of a ZooKeeper-mode cluster
- **THEN** controller quorum, fenced brokers, eligible leader replicas, share, streams and consumer-protocol groups are under "Not in ZooKeeper mode", each with "Only on KRaft clusters", and none is in the navigation

#### Scenario: Replication stays

- **WHEN** the same cluster is opened
- **THEN** Replication is in the navigation
