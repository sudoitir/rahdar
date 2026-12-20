# system-kafka Specification

## Purpose
Defines what Rahdar offers only for Kafka clusters: consumer groups and their lag, offset resets, topic configuration, ACLs, hanging transactions and the brokers with their controller quorum, under the cluster's Kafka namespace in the UI, the API and the MCP server.

## Requirements

### Requirement: Kafka screens live in the cluster's Kafka namespace
Kafka-only screens and API routes SHALL live under `/clusters/{cluster}/kafka/`. They SHALL appear in navigation only for a Kafka cluster, and another system's cluster SHALL answer them with not found without calling a broker. Every screen SHALL state loading, empty, filtered-empty, error, unavailable and no-permission in words, and SHALL say which broker did not answer when a result is partial.

#### Scenario: An Artemis cluster has no Kafka screens
- **WHEN** an operator opens `/clusters/{cluster}/kafka/groups` for an Artemis cluster
- **THEN** the not-found page is shown and no broker call is made

### Requirement: Consumer groups show their lag per partition
The groups screen SHALL list every group with its type (classic, consumer, share, streams), state, member count and total lag as an estimate, paged by cursor and searchable by id. A group's page SHALL show each topic's partitions with committed offset, end offset and lag, slowest first, and the members with their assignments. A partition with no committed offset SHALL show its lag as unavailable with the reason, never zero.

#### Scenario: A lagging group
- **WHEN** an operator opens a group that lags on two topics
- **THEN** the page shows each partition's lag, the totals are marked as estimates, and the slowest partitions are first

#### Scenario: No groups
- **WHEN** an operator opens the groups screen of a cluster with no groups
- **THEN** it explains that groups appear when applications consume, and shows no empty table

### Requirement: A group's read-only or deleted parts are stated
A topic the group still has offsets for but that no longer exists SHALL be shown as deleted. A streams group SHALL be shown read-only with the reason.

#### Scenario: A streams group
- **WHEN** an operator opens a streams group
- **THEN** its offsets are shown, and reset is disabled with the reason that the streams application owns them

#### Scenario: A deleted topic
- **WHEN** a group has committed offsets on a topic that was deleted
- **THEN** that topic is listed as deleted, with no end offset and no lag

### Requirement: Offsets are reset only on an empty group, after a preview
An operator with the subscription seek permission SHALL reset a consumer, classic or share group's offsets on one topic or all of its topics to the earliest, the latest, a time or a given offset. The preview SHALL show each partition's current and new offset, and the records that will be skipped or re-read. If the group has active members or is rebalancing, the preview SHALL name them and the reset SHALL be refused.

#### Scenario: Reset to a time
- **WHEN** an operator previews resetting an empty group to yesterday 09:00 and confirms
- **THEN** each partition's offset becomes the first at or after that time, and the audit records the offsets before and after

#### Scenario: Resetting an empty classic group
- **WHEN** an operator resets an empty classic group to the earliest offset
- **THEN** its committed offsets move to each partition's first offset, and the audit records them before and after

#### Scenario: Resetting a share group
- **WHEN** an operator resets an empty share group to the latest offset
- **THEN** its start offsets move to the end, and the audit records them before and after

#### Scenario: A group with members
- **WHEN** an operator previews a reset of a group with two running members
- **THEN** the preview names both members and the confirm action is disabled with the reason

### Requirement: A reset target outside the log is stated
A time with no later record SHALL move the partition to its end and say so; an offset outside a partition's range SHALL be refused naming the range.

#### Scenario: An offset out of range
- **WHEN** an operator previews a reset of partition 1 to offset 5000 and the partition holds offsets 0 to 4200
- **THEN** the preview refuses that partition, naming its range

### Requirement: An offset reset is guarded and audited
An offset reset SHALL run against its preview's state key, SHALL be a held destructive confirmation, SHALL go through the approval gate when a policy holds it, and SHALL be audited with the offsets before and after. An approved reset SHALL check the state key again when it runs.

#### Scenario: Offsets moved after the preview
- **WHEN** a group commits new offsets between an operator's preview and confirmation
- **THEN** the reset is refused as stale and the operator is offered a fresh preview

#### Scenario: Approved after the group changed
- **WHEN** a held reset is approved after the group's offsets moved
- **THEN** it is refused as stale when it runs, and the requester is told to preview again

#### Scenario: Without the permission
- **WHEN** an operator without the subscription seek permission opens a group
- **THEN** reset is shown disabled naming the missing permission, and the API refuses it

### Requirement: Topic configuration is shown with its source
A topic's configuration screen SHALL list every setting with its value, its source (topic override, broker default, static default, default), its default and whether it is read-only, with sizes and durations in readable units. Sensitive values SHALL never be sent to the browser. An internal topic's configuration SHALL be read-only with the reason.

#### Scenario: A sensitive setting
- **WHEN** a topic has a sensitive setting
- **THEN** the screen says it is set and sensitive, and its value is in no answer

#### Scenario: An internal topic
- **WHEN** an operator opens the configuration of `__consumer_offsets`
- **THEN** every setting is read-only with the reason that the cluster manages internal topics

### Requirement: A topic override is changed after a validated preview
An operator with the destination update permission SHALL change or remove an override after a preview that the broker validates without applying, and removing an override SHALL show the value the setting falls back to. The change SHALL be audited with before and after.

#### Scenario: Changing retention
- **WHEN** an operator sets a topic's retention override and confirms the preview
- **THEN** the setting shows the new value with the source "topic override", and the change is audited with before and after

#### Scenario: An invalid value
- **WHEN** an operator previews a retention of "-5 days"
- **THEN** the preview shows the broker's validation message on that setting and nothing is applied

### Requirement: ACLs are listed and managed
The ACLs screen SHALL list ACLs by principal, resource and operation, filtered by principal and resource, and SHALL let an operator with the access-rule write permission add or remove one after a preview. The preview SHALL compare each affected principal's effective access before and after, SHALL say when a removal leaves a principal unable to do what it did, and SHALL note where a deny rule wins. Every apply SHALL be a held confirmation, including one that only adds ACLs, and SHALL go through the approval gate where it is on. A cluster with no authorizer SHALL show no ACLs entry, and Supported features SHALL list ACLs with the reason and the setting that turns an authorizer on; a request that reaches ACLs there anyway SHALL be answered with the acls-unavailable problem, not an empty page. An MCP tool SHALL preview ACL changes by default and apply one only with the preview's etag.

#### Scenario: Removing an ACL
- **WHEN** an operator previews removing the only read ACL of a principal on a topic
- **THEN** the preview says that the principal will lose read access to that topic

#### Scenario: An add-only change
- **WHEN** an operator applies a preview that only adds an ACL
- **THEN** the apply still needs a press-and-hold confirmation

#### Scenario: No authorizer
- **WHEN** the cluster has no authorizer configured
- **THEN** there is no ACLs entry, and Supported features says the cluster has no authorizer and names the setting that turns one on

#### Scenario: A stale ACL change after approval
- **WHEN** an approver releases an ACL change after another change to the ACLs landed
- **THEN** the release is refused as stale, no ACL is changed, and no audit event is begun

### Requirement: Hanging transactions can be aborted
The transactions screen SHALL list open transactional ids with their state, age and timeout as information, saying that the coordinator aborts a transaction past its timeout by itself, and SHALL flag in words one still open after its timeout and the coordinator's cleanup, with the partitions it blocks. It SHALL let an operator with the transaction abort permission abort such a transaction, and no other (a refusal that says why), after a preview that says the producer is fenced and the blocked partitions are released. The abort SHALL be a held confirmation, go through the approval gate, and be audited.

#### Scenario: A hanging transaction
- **WHEN** a transaction has been open longer than its timeout
- **THEN** it is marked as hanging with its age and the partitions it blocks, and an abort is offered

### Requirement: Hanging transactions are found on demand and aborted per partition
A Kafka cluster's transactions screen SHALL offer a Find action, for the cluster or one topic, that lists the transactions open on a partition but unknown to the coordinator (KIP-664), each with its partition, producer, the records it holds back and its age, and SHALL let an operator with the transaction abort permission abort one after a preview that states the records released and that the producer is fenced. Finding SHALL never run on its own, since it reads every partition in scope. The abort SHALL be a held confirmation, pinned to the previewed state, go through the approval gate, and be audited.

#### Scenario: Finding hanging transactions of a topic
- **WHEN** an operator asks to find the hanging transactions of one topic
- **THEN** each hanging transaction on its partitions is listed with the records it holds back, and none is listed for a cluster that has none

### Requirement: Broker configuration is viewed and changed safely

The system SHALL show each Kafka broker's configuration and the cluster-wide default, each value with its source,
marking the settings that take effect only after a restart. A change to a dynamic setting SHALL be previewed as a
diff, confirmed, applied with the preview's etag, held by the approval gate and audited. A restart-only setting SHALL
be refused with the reason, and a secret setting SHALL be refused.

#### Scenario: Changing the cluster default

- **WHEN** an operator previews and confirms a new value for a dynamic setting on the cluster default
- **THEN** the setting is applied, audited, and read back with the cluster as its source

#### Scenario: A restart-only setting

- **WHEN** an operator tries to change a setting that only changes on a restart
- **THEN** the change is refused with a 409 that says the broker must be restarted with the new value

### Requirement: A Kafka subscriptions page uses the group-on-topic label

On a Kafka cluster the subscriptions page SHALL be headed "Groups on topics". Its columns SHALL be the group, the topic, the lag and the members. It SHALL NOT offer a routing type, durability, a paused state, a ring size, or a working create. The create control SHALL stay visible and disabled, because a group on a topic cannot be created by hand. An empty page SHALL say that a group appears only after a committed offset or a live assignment, and that a group with neither stays on Consumer groups.

`POST /subscriptions` for a Kafka kind, and delete, pause, resume, update and reset-counters of a Kafka kind, SHALL NOT run the Artemis queue lifecycle. A Kafka kind the driver cannot create SHALL be refused `unsupported-on-kind`. Delete of a group on a topic SHALL NOT delete an Artemis queue and SHALL NOT remove the group's members. Purge, offset reset, and delete of an empty group on the group page SHALL stay.

#### Scenario: The subscriptions page of a Kafka cluster

- **WHEN** an operator opens the subscriptions page of a Kafka cluster that has no group on a topic
- **THEN** the heading is "Groups on topics", the columns are group, topic, lag and members, create is visible and disabled, and the page says a group appears only after a committed offset or a live assignment

#### Scenario: Creating a subscription is refused

- **WHEN** a caller posts a Kafka kind to the shared subscription create route
- **THEN** the request is refused as unsupported on that kind and no queue is created

#### Scenario: Deleting a group on a topic does not remove members

- **WHEN** an operator deletes a group-on-topic row
- **THEN** no queue is deleted and the group's members stay; an empty group is still deleted from the group's own page

### Requirement: A Kafka destinations page uses the topic label

When a cluster has one destination kind, the destinations page and its create control SHALL use that kind's label. On a Kafka cluster that heading is "Topics" and the control reads "New topic". The Kafka create form SHALL remain the topic form. Artemis and RabbitMQ SHALL keep the labels they already show.

#### Scenario: New topic

- **WHEN** an operator opens the destinations page of a Kafka cluster
- **THEN** the heading is "Topics" and the create control reads "New topic" and opens the topic form

### Requirement: An operator can create a topic from the destinations screen

On a Kafka cluster, an operator with `destination:create` SHALL create a topic from the shared destinations screen. The form SHALL ask for the name, the partition count, the replication factor, and the settings the topic kind declares (`cleanup.policy`, `retention.ms`, `retention.bytes`, `max.message.bytes`, `min.insync.replicas`). The preview SHALL state the topic that will be created. Confirm SHALL be a held confirmation, SHALL go through the approval gate when a policy holds it, and SHALL be audited with the topic that was created. An operator without the permission SHALL see the action disabled, naming the permission, and the API SHALL refuse it. Creating a topic SHALL be offered only on a Kafka cluster.

#### Scenario: Creating orders

- **WHEN** an operator previews a topic `orders` with 6 partitions and replication factor 3 and confirms
- **THEN** the topic exists with those values, and the audit records the create

#### Scenario: Without the permission

- **WHEN** an operator without `destination:create` opens the destinations screen of a Kafka cluster
- **THEN** create is disabled and names the missing permission

### Requirement: An operator can delete a topic after a preview

An operator with `destination:delete` SHALL delete a topic after a preview that names every group still holding offsets on it and the record estimate. Confirm SHALL be a held confirmation, SHALL go through the approval gate when a policy holds it, SHALL send the preview's etag, and SHALL be audited with the groups and the estimate. A stale etag SHALL be refused and the operator SHALL be offered a fresh preview. An approved delete SHALL check the etag again when it runs. An internal topic SHALL keep the configuration screen's read-only treatment: delete is disabled with the reason that the cluster manages internal topics.

#### Scenario: Deleting a topic two groups read

- **WHEN** an operator previews deletion of a topic that `billing` and `search` still have offsets on, and confirms
- **THEN** the preview names both groups and the record estimate, the topic is deleted, and the audit records both groups and the estimate

#### Scenario: A group the preview did not name appears

- **WHEN** a group that the preview did not name commits offsets on the topic, or the record estimate changes, between the preview and the confirmation
- **THEN** the delete is refused as stale and the operator is offered a fresh preview

### Requirement: An operator can add partitions after a preview

An operator with `destination:update` SHALL raise a topic's partition count after the broker-validated preview. The preview SHALL show the current count and the new count, and SHALL say that records already written stay on their partitions and that a key can land on a new partition afterwards. Confirm SHALL be a held confirmation, SHALL go through the approval gate when a policy holds it, SHALL send the preview's etag, and SHALL be audited with both counts. A lower count SHALL leave confirm disabled with the reason. The form SHALL NOT ask for a replica assignment.

#### Scenario: Adding partitions

- **WHEN** an operator previews raising a topic from 6 partitions to 12 and confirms
- **THEN** the topic has 12 partitions and the audit records 6 and 12

#### Scenario: A lower count

- **WHEN** an operator enters a partition count below the topic's current count
- **THEN** confirm is disabled and the reason names both counts

### Requirement: A topic shows its partitions

A Kafka topic SHALL have a partition table. Each row SHALL show the partition, the leader, the replicas in order, the in-sync replicas, the offline replicas, the log start, the log end, and the size in bytes. The preferred leader is the first replica. A leader that is not the preferred leader SHALL be stated as a condition, not reordered. Eligible leader replicas SHALL be shown where the cluster keeps them, and absent with the existing reason where it does not. Local log start and the tiered offset SHALL follow the driver's capability: unavailable with the reason, or "not tiered" when the topic is not tiered. Size SHALL be labeled as bytes on the broker, not as a record count. A broker that did not answer SHALL be named, and the rest of the table SHALL still show.

#### Scenario: A partition whose leader is not preferred

- **WHEN** an operator opens a topic whose partition 0 is led by its second replica
- **THEN** the row shows the replicas in their real order and states that the preferred leader is not leading

#### Scenario: A topic that is not tiered

- **WHEN** an operator opens the partitions of a topic that is not tiered, on a cluster that can report the tiered offset
- **THEN** the tiered offset says the topic is not tiered, and the local log start matches the log start

### Requirement: The replication screen lists partitions that need attention

The Kafka namespace SHALL include a replication screen that lists partitions which are under-replicated, have an offline replica, or are not led by their preferred leader. The screen SHALL state loading, empty, filtered-empty, error and no-permission in words. An empty cluster SHALL explain that every partition is in sync and on its preferred leader, and SHALL NOT show an empty table. A broker that did not answer the log-directory read SHALL be named on the screen.

#### Scenario: One under-replicated partition

- **WHEN** an operator opens the replication screen and one partition has a replica out of sync
- **THEN** that partition is listed with its leader, replicas and in-sync set, and partitions that are healthy are not listed

#### Scenario: Nothing is wrong

- **WHEN** an operator opens the replication screen of a cluster whose every partition is in sync and on its preferred leader
- **THEN** the screen says so, and shows no table

### Requirement: Election and reassignment are previewed, held and audited

An operator with `destination:update` SHALL elect preferred leaders for a chosen set of partitions, and SHALL reassign a partition's replicas, after a preview. The operator MAY accept a rack-aware suggestion. The suggestion SHALL be labeled a suggestion, SHALL be fully visible in the preview, and SHALL NOT be applied except by confirming that preview. The form the operator confirms is the replica set that is sent. Confirm SHALL be a held confirmation, SHALL go through the approval gate when a policy holds it, SHALL send the preview's etag, and SHALL be audited with the replicas or leaders before and after. A stale etag SHALL be refused and the operator SHALL be offered a fresh preview. An approved operation SHALL check the etag again when it runs.

An operator without `destination:update` SHALL see both actions disabled, naming the permission. Where the broker does not support the operation, the action SHALL stay visible and disabled with the broker's reason. Unclean election SHALL NOT appear as an action.

Reassignments in progress SHALL be listed, and cancelling one SHALL be its own preview with the same confirmation, gate and audit. The preview SHALL state whether the throttle will be cleared or restored when the move finishes.

#### Scenario: Electing the preferred leader

- **WHEN** an operator previews a preferred election for the partitions that are not on their preferred leader, and confirms
- **THEN** those partitions are led by their first replica, and the audit records the leaders before and after

#### Scenario: A suggestion is not applied by itself

- **WHEN** an operator asks for a rack-aware suggestion and does not confirm the preview
- **THEN** no replica moves, and the suggestion remains only on the preview

#### Scenario: Below min.insync.replicas

- **WHEN** an operator previews a replica set whose replication factor is below the topic's `min.insync.replicas`
- **THEN** confirm is disabled and the reason names both numbers

#### Scenario: Without the permission

- **WHEN** an operator without `destination:update` opens the replication screen
- **THEN** election and reassignment are disabled and name the missing permission

### Requirement: An operator can delete an empty group after a preview

An operator with `subscription:delete` SHALL delete a group that has no members, after a preview of its state. A group with members, or a group that is rebalancing, SHALL name those members and SHALL leave confirm disabled. A streams group SHALL leave delete disabled with the reason the streams application owns it. The caller SHALL NOT remove members in order to delete the group. Confirm SHALL be a held confirmation, SHALL go through the approval gate when a policy holds it, SHALL send the preview's etag, and SHALL be audited. Where share groups are not available, delete of a share group SHALL stay disabled with that capability's reason.

#### Scenario: Deleting an empty group

- **WHEN** an operator previews deletion of an empty group and confirms
- **THEN** the group is gone and the audit records its id and state

#### Scenario: Members are running

- **WHEN** an operator previews deletion of a group with two members
- **THEN** the preview names both members and confirm is disabled

### Requirement: The registry screen stays visible when no registry is registered

The Kafka namespace SHALL include a registry screen. An operator with `schema:read` SHALL see subjects, versions, schema type and compatibility. Avro, Protobuf and JSON Schema SHALL be shown as those types. A custom serde SHALL be a named binding on a topic's key or value. A cluster with no registry SHALL keep the screen visible and SHALL keep registration, compatibility and delete disabled, with the system's reason. An operation the registry does not offer SHALL stay visible and disabled with that registry's reason. The screen SHALL state loading, empty, filtered-empty, error and no-permission in words.

#### Scenario: No registry

- **WHEN** an operator opens the registry screen of a cluster with no registry
- **THEN** the screen is visible, registration, compatibility and delete are disabled, and the reason says the cluster has no registry

#### Scenario: An operation the registry does not offer

- **WHEN** an operator opens a registry that does not offer one operation the screen shows
- **THEN** that operation is disabled with the registry's reason, and the subjects it does return are listed

### Requirement: A schema change is previewed, held and audited

An operator with `schema:write` SHALL register a schema, change compatibility and delete a subject only after a preview. The preview SHALL change nothing, SHALL show before and after, and SHALL say that nothing has been written. Confirm SHALL be a press-and-hold confirmation, SHALL go through the approval gate when a policy holds it, SHALL send the preview's etag, and SHALL be audited with before and after. A stale etag SHALL be refused and the operator SHALL be offered a fresh preview. An approved operation SHALL check the etag again when it runs. A permanent delete, where the registry distinguishes one, SHALL be its own preview and SHALL say the schemas cannot be restored.

An operator without `schema:write` SHALL see the actions disabled, naming the permission. Registry credentials SHALL NOT appear on the screen, in the audit or in an API response.

#### Scenario: Registering a schema

- **WHEN** an operator previews a schema registration and does not confirm
- **THEN** the subject is unchanged

#### Scenario: The registration form says what is missing

- **WHEN** an operator submits a registration with no schema text, while the schema text is closed behind its disclosure
- **THEN** the disclosure opens, the message appears on the schema field, and focus moves to it

#### Scenario: Confirming a compatibility change

- **WHEN** an operator previews a compatibility change, confirms with press-and-hold, and a policy does not hold it
- **THEN** the subject's compatibility is the new level, and the audit records the level before and after

#### Scenario: The preview went stale

- **WHEN** a new version is registered between the preview and the confirmation
- **THEN** the apply is refused as stale and the operator is offered a fresh preview

#### Scenario: Without the permission

- **WHEN** an operator without `schema:write` opens the registry screen
- **THEN** registration, compatibility and delete are disabled and name the missing permission

#### Scenario: A class-name serde is refused

- **WHEN** an operator saves a binding whose serde is a class name
- **THEN** the binding is refused, nothing is stored, and the reason says a serde is a name this installation runs

#### Scenario: The credential is absent from the problem and the audit

- **WHEN** the registry refuses a call and the refusal text contains the registry credential
- **THEN** the problem body and the audit do not contain the credential

#### Scenario: A permanent delete preview writes nothing

- **WHEN** an operator previews a permanent delete and does not confirm
- **THEN** the subject is unchanged, and the preview says it soft-deletes the subject and then deletes the schema, that the schemas cannot be restored, and that nothing has been written

#### Scenario: A click on the hold does not apply

- **WHEN** an operator presses the confirm control and releases it before the hold completes
- **THEN** nothing is written

#### Scenario: A stale etag after approval writes nothing

- **WHEN** an approved apply runs and the registry has moved since the preview
- **THEN** the apply is refused and nothing is written

### Requirement: Browse and SQL show the record

Browse and a SQL result for a Kafka topic SHALL show a decoded key or value as the record when the registry can decode it. A key or value that cannot be decoded SHALL stay visible with the reason. Producing a record SHALL encode a side bound to a registry serde against the subject's registered schema, its latest version or one the operator names, without registering a schema, and the record SHALL read back on browse as the record that was produced.

#### Scenario: Browse shows the record

- **WHEN** an operator browses a value whose schema id the registry has
- **THEN** the page shows the decoded record, not the wire bytes

#### Scenario: SQL shows the same record

- **WHEN** an operator queries that value in the SQL console
- **THEN** the result shows the decoded record

#### Scenario: Nothing matches

- **WHEN** an operator browses a value the registry cannot decode
- **THEN** the value is shown undecoded with the reason

#### Scenario: A tombstone is no-schema-id

- **WHEN** an operator browses a tombstone
- **THEN** the decoded field is `no-schema-id` and is not an empty record

#### Scenario: A produced record reads back

- **WHEN** an operator produces a value through the topic's Avro binding against version 4 of its subject
- **THEN** browsing the landed offset shows the same record decoded with version 4's schema id, and the subject still has the versions it had

### Requirement: The topology shows a Kafka cluster's brokers

The Topology view of a Kafka cluster SHALL show each broker with its rack, advertised address, whether Rahdar reaches it, the partitions it leads, the replicas it holds and those out of sync or offline. An unreachable broker SHALL be stated in words, with the rest still shown. Each broker's panel SHALL link to its own configuration.

#### Scenario: A broker is down

- **WHEN** one broker of three is unreachable
- **THEN** it is shown as unreachable with the cluster's reason, and the partitions whose replicas it holds are counted as under-replicated or offline

#### Scenario: A broker's own settings

- **WHEN** an operator follows a broker from its panel to its configuration
- **THEN** that broker's settings open, and the way back returns to the topology

### Requirement: The topology shows the controller quorum honestly

The Topology view of a Kafka cluster SHALL show the controller quorum with its mode, its leader, its voters, their lag and whether it has a majority. On a ZooKeeper-mode cluster it SHALL show the quorum as unavailable with the reason and SHALL NOT count it as healthy. On a KRaft cluster older than 4.0 it SHALL state that a fenced broker is not listed.

#### Scenario: A ZooKeeper-mode cluster

- **WHEN** an operator opens the topology of a ZooKeeper-mode cluster
- **THEN** the brokers are shown with their edges, and the quorum says the controller is kept in ZooKeeper and cannot be read

#### Scenario: The quorum loses its majority

- **WHEN** fewer than a majority of the quorum's voters are caught up
- **THEN** the quorum says it has no majority, and the strip says so

### Requirement: Kafka declares its views and the copy verb

The Kafka system SHALL declare the views `dead-letters` and `transfers` (from its dead-letter extension and its copy verb), copy on topics and partitions, and share-group dead-letter topics where the broker version reports them. Copy SHALL reproduce each record exactly, including duplicate and binary headers, null values and tombstones.

#### Scenario: Views are declared

- **WHEN** a Kafka cluster payload is read
- **THEN** `views` lists `dead-letters` and `transfers`

#### Scenario: Older broker

- **WHEN** the broker version does not report the share-group dead-letter topic
- **THEN** no broker-declared topic is listed and mappings still work

#### Scenario: Exact copy

- **WHEN** a record with duplicate and non-UTF-8 headers is copied
- **THEN** the target record has the same headers in order, key, value and tombstone-ness

### Requirement: Every Kafka change is a reviewed change
Each change to an access rule, a client quota or a connector (or one of its tasks) SHALL have a preview that changes nothing and states its blast radius in words, SHALL be refused when the state changed since the preview, SHALL need a press-and-hold confirmation, SHALL be held by the approval gate where it is on, and SHALL write an audit event with the state before and after. An MCP tool SHALL use the same permission, preview and audit trail. A change released after approval SHALL check the preview's etag again and SHALL call nothing when it is stale.

#### Scenario: A stale preview
- **WHEN** an operator applies a change whose preview was taken before another change landed
- **THEN** the apply is refused as stale, nothing is written, and the screen asks to review again

#### Scenario: A read-only role
- **WHEN** a user without the write permission requests a preview
- **THEN** the preview is refused before any broker call, and the console shows the change controls visible and disabled with the reason

### Requirement: A cluster shows only the Kafka features it can do
A cluster with no authorizer SHALL show no ACLs entry, a cluster whose brokers do not serve the client-quota APIs SHALL show no quotas entry, and a cluster with no Connect endpoint registered or one that belongs to another cluster SHALL show no Connect entry. Each SHALL be listed under Supported features with its reason and remedy. A Connect endpoint that is registered but cannot be reached SHALL keep its entry and say so.

#### Scenario: Connect unreachable
- **WHEN** a Connect endpoint is registered and does not answer
- **THEN** the connector list answers reachable false with the reason and when the endpoint was last seen, and is not an error

### Requirement: Client quotas are listed and changed through a preview
Quotas SHALL be listed by entity (user, client id, IP, or a default, or a user with a client id) with their limits under quota:read, and SHALL be changed under quota:write. The preview SHALL ask the broker to validate the change without applying it, and SHALL say in words which entities' effective limits change under Kafka's precedence. Where the change touches a default, the preview SHALL say that the entities it covers cannot be listed and SHALL NOT give a count. Lowering or removing a limit, or touching a default, SHALL be a destructive confirmation. The audit event SHALL carry the limits before, after and read back.

#### Scenario: Lowering a default
- **WHEN** an operator previews lowering the default producer rate for users
- **THEN** the preview says it also covers every user without its own quota, which the cluster cannot list, and gives no count

#### Scenario: A preview writes nothing
- **WHEN** an operator previews a quota change
- **THEN** the broker validates it and no quota is altered

### Requirement: A Connect endpoint is registered under the endpoint policy
A Connect endpoint SHALL be a per-cluster http or https URL with no user information and an optional sealed credential. The URL SHALL be checked against the endpoint policy at registration and again before every call, and a refused address SHALL be reported with the rule. The credential SHALL never be returned, audited or logged.

#### Scenario: A metadata address
- **WHEN** an operator registers a Connect URL that points at a link-local metadata address
- **THEN** registration is refused naming the rule, and nothing is stored

#### Scenario: A name that changes its address
- **WHEN** a registered name later resolves to a denied address
- **THEN** the call is refused before any request is sent

### Requirement: Connectors and tasks are visible and controllable
Connectors SHALL be listed with type, state, worker and task counts, failed ones first, with the first line of an error, under connector:read. A connector SHALL be created, changed, paused, resumed, restarted (all, or only the failed) and deleted under connector:write, through the reviewed change above, with a preview built from Connect's own validation. An update that does not name a secret SHALL keep it. Secret settings SHALL be masked everywhere: in the preview, the approval request, the audit event, MCP output and logs, and shown only as set, changed or unchanged.

#### Scenario: A failed task
- **WHEN** a connector has a failed task
- **THEN** the list shows the connector first with the error and the detail shows the task with its trace

#### Scenario: A secret setting
- **WHEN** an operator changes a connector setting the plugin types as a password
- **THEN** the preview, the approval request and the audit event show it as changed and never show its value

#### Scenario: Deleting a connector
- **WHEN** an operator previews deleting a connector
- **THEN** the preview says it stops the connector and its tasks and removes its settings, and the apply needs a held confirmation

### Requirement: A Kafka cluster shows exactly the features its brokers serve

The system SHALL take every Kafka feature from the OpenBroker driver's assessment of the cluster, which holds a feature available only when every answering broker serves it, and SHALL NOT hold a Kafka release number in its own code. A menu item, row action, control, route or MCP tool for a feature the cluster lacks SHALL be absent, and the cluster's Supported features SHALL list it with the release, mode or setting that would provide it.

#### Scenario: A Kafka 2.1 cluster

- **WHEN** an operator opens a Kafka 2.1 cluster
- **THEN** Client quotas, Transactions, preferred election, replica moves, topic and broker configuration changes and consumer group deletion are not offered, and Supported features lists each with the Kafka release it needs

#### Scenario: A mixed cluster

- **WHEN** a cluster has brokers on 2.3 and 2.4
- **THEN** a write that needs 2.4 is unavailable until every broker is upgraded, and the entry names the release

#### Scenario: A feature the cluster lacks is called directly

- **WHEN** a client calls the endpoint or MCP tool of a feature the cluster lacks
- **THEN** the call is refused with 409 `feature-unavailable`, and a caller without `cluster:read` gets no reason

#### Scenario: A permission is missing on a cluster that has the feature

- **WHEN** a user without `quota:write` opens client quotas on a cluster that serves them
- **THEN** the control is visible and disabled with its reason

### Requirement: Changing configuration and deleting a consumer group are features of their own

The system SHALL declare Change topic and broker configuration and Delete consumer groups as write features that rest on the driver's assessment, and SHALL gate the controls, routes and MCP tools that use them.

#### Scenario: A 2.2 cluster

- **WHEN** a cluster serves incremental configuration changes from 2.3 and its brokers are 2.2
- **THEN** a broker or topic configuration change is not offered and is listed under Supported features with release 2.3

### Requirement: A background reader calls no API the cluster lacks

The system SHALL NOT, in a scrape, health check or sampler, call a Kafka API the ledger says the cluster lacks.

#### Scenario: A 2.1 cluster stays healthy

- **WHEN** Rahdar scrapes a Kafka 2.1 cluster
- **THEN** its health is not degraded by an unsupported call and its ledger is not stale

### Requirement: An upgraded cluster lights up without being registered again

The system SHALL have every replica read again what a cluster's brokers serve while a feature is missing for a release, at most once every ten minutes per cluster, and SHALL apply an upgrade to the ledger at once.

#### Scenario: Brokers upgraded in place

- **WHEN** every broker of a 2.3 cluster is upgraded to 2.4
- **THEN** within one refresh the replica moves and consumer group deletion appear, with no registration

#### Scenario: Nothing to light up

- **WHEN** no feature is missing for a release
- **THEN** the cluster's connection is not rebuilt for this purpose

### Requirement: Rahdar holds no ZooKeeper connection

The system SHALL hold no ZooKeeper client, dependency, endpoint or registration field, and a ZooKeeper-mode cluster SHALL register through its bootstrap brokers and state its mode.

#### Scenario: A ZooKeeper-mode cluster

- **WHEN** an operator registers a ZooKeeper-mode cluster by its bootstrap brokers
- **THEN** it registers, its mode reads ZooKeeper, and the quorum is stated as unavailable for that reason

#### Scenario: A dependency appears

- **WHEN** a ZooKeeper client or a registration field for one is added
- **THEN** `ZooKeeperModeTest` fails

### Requirement: A missing Kafka ACL is a permission state

When Kafka refuses the account an ACL, ACLs, Replication and Partitions SHALL show which ACL is needed and the command
that grants it, not an error. Partitions and Replication SHALL still list partitions and mark what could not be read.

#### Scenario: ACLs without Describe on the cluster

- **WHEN** an account without Describe on the cluster opens Configuration, ACLs
- **THEN** the page says "Kafka does not let this account list ACLs" and names Describe on the cluster resource

#### Scenario: Partitions without log dirs

- **WHEN** the same account opens a topic's Partitions
- **THEN** partitions are listed, Size and Lag read "Not readable", and a notice names the ACL

#### Scenario: Replication without reassignments

- **WHEN** the same account opens Replication
- **THEN** under-replicated partitions are listed and a notice says moves in progress cannot be read, naming the ACL

#### Scenario: Another failure

- **WHEN** the cluster does not answer
- **THEN** the page shows the unreachable error, not the permission state
