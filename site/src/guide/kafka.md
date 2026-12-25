---
title: Apache Kafka
seoTitle: "Kafka UI and console: lag, offsets, topics, ACLs | Rahdar"
description: "Manage Kafka consumer groups and lag, reset offsets safely, and inspect topic configuration, partition placement, replication, ACLs and transactions."
---

# Apache Kafka

Register a Kafka cluster as described in the [Quickstart](/guide/quickstart#register-a-cluster) and it joins the
estate beside any Artemis clusters, with health judged on the same scale. Its own screens are in the cluster's
navigation, and appear only for a Kafka cluster. The screens every system shares work on Kafka too, with
the differences below. Which Kafka releases and modes are supported is on
[Supported broker versions](/guide/supported-versions).

Rahdar's words for Kafka follow the same vocabulary as everywhere else: a **topic** is a destination, and a
**consumer group reading one topic** is a subscription. Every kind carries its native name, so a row says
"Topic" or "Group on topic" rather than a neutral word.

## Managed Kafka

These settings come from each provider's own documentation.

| Service | Security protocol | SASL mechanism | Account |
| --- | --- | --- | --- |
| Confluent Cloud | SASL over TLS | `PLAIN` | A cluster API key as the username, its secret as the password |
| Amazon MSK | SASL over TLS, port 9096 inside AWS | `SCRAM-SHA-512` | The username and password of the cluster's secret in Secrets Manager |
| Aiven | SASL over TLS, on the SASL port | `SCRAM-SHA-256` | A service user, with a [certificate](/guide/configuration#certificates) that trusts the project's CA |
| Azure Event Hubs | SASL over TLS, port 9093 | `PLAIN` | `$ConnectionString` as the username, the namespace's connection string as the password |

IAM access control on Amazon MSK is not supported. Event Hubs answers only part of Kafka's
administration API; the cluster's Supported features lists what is missing.

**An OAuth client.** For a cluster that takes `OAUTHBEARER`, give the token endpoint, a client id and its secret, and
Rahdar signs in and renews the token itself. What the brokers want beside the token goes into **Extensions**, one
`name=value` per line: for Confluent Cloud, `logicalCluster` with the cluster's id (`lkc-…`) and, unless it maps pools by
itself, `identityPoolId` with the pool's (`pool-…`). A token you paste is used until it expires, and then you have to replace it.

## Consumer groups

**Messaging → Consumer groups** lists every group with its type (classic, consumer or share), its state
(stable, empty or rebalancing), its members and its lag, read a page at a time. Filter by name, type or state.

A group's page shows, topic by topic, every partition: the offset the group committed, the end of the
partition and the lag between them, then the members with their client ids, hosts and assigned partitions.

**Lag is an estimate, and says so.** A group's lag is the sum over its partitions, and a partition the group has
not committed to, or one the account may not read, has no lag to add. The figure is then shown as
**≈ 12 400** with "estimate" in its accessible name; open it to read the reason and, where the system has a
breakdown, **Show partitions**, which lists the partitions slowest first with the age of the sample. A lag that
cannot be read at all is shown as **Unavailable**, with its reason, and never as 0. Kafka deletes a group's
committed offsets for a topic when the topic is deleted; until every broker has the change, the group's page
shows them as last committed, under a note that the topic was deleted.

### Reset offsets

**Reset offsets…** moves where a group reads next. It is offered to people with `subscription:seek`, and is
disabled, with the reason, for a group whose offsets cannot be changed (a share group has none).

1. Choose the topics (all by default) and where to move: the earliest offset, the latest, a time, or an offset.
2. What moves appears at once, and nothing has changed yet. Each partition shows where it is now, where it would move to, how many records the
   group would skip (moving forward) and how many it would read again (moving back).
3. Confirm by pressing and holding the button, which names the number of partitions.

The choice is in the page's address, so a link opens the same preview for a colleague.

Only an **empty** group can be reset. For a group that still has members, or is rebalancing, the page names the
members, checks again every 5 seconds, and offers the reset once they have left. The reset runs against the state the
page showed: if the group changed since (a member joined, an offset moved), nothing moves and the page shows what the
reset would do now. An offset out of range for a partition is refused, naming the partition. Where an approval gate is
on, the reset is held until it is approved, and re-checks the group when it runs.

Afterwards the page follows the group: whether its consumers are back and how many records they are behind.

**Put it back.** Every reset is recorded with the offsets before and after. Its page under **Operations** has **Put it
back**, which moves each partition to the offset it had, after showing what that would do now. A partition that had no
offset before stays where it is, and an offset the topic no longer holds is refused. A change to a topic's settings or
to a client quota can be put back in the same way.

## Topic configuration

From a topic's row menu, **Configuration** opens its settings with the value in force, where it comes from
(set on this topic, a broker default, the broker's file, or Kafka's default), and the default. A **sensitive**
value is never sent to the browser. A read-only setting says so.

Change as many settings as you need (**Change**, or remove a topic's override to fall back to the default),
then **Review changes**. The review shows each setting before and after, what a removed setting falls back to,
and the broker's own validation of every value; a value it rejects blocks the apply. **Apply** runs against the
state the review read and needs `destination:update`.

## ACLs

**Configuration → ACLs** lists the cluster's access control entries: principal, permission (allow or deny),
operation, resource type, name and how the name matches. A cluster without an authoriser has no ACLs entry; the
cluster's Supported features says so and names the broker setting (`authorizer.class.name`) that turns one on.

Add entries (**Add an ACL**) and remove them (**Remove**), then **Review changes**: the review shows the
effective access of each affected principal before and after, says in words what would be lost ("User:app loses
READ on topic orders"), and notes that a DENY overrides an ALLOW. The apply is confirmed by pressing and
holding, whatever it changes (an apply that only adds entries is confirmed the same way) and, where the approval gate is
on, held for approval. It needs `access-rule:write`; reading needs `access-rule:read`. A change released after
the ACLs moved on is refused as stale and nothing is called.

A script makes the same change as the operation `access-rule.change`, see [Operations](/guide/api#operations).

## Client quotas

**Configuration → Client quotas** lists the limits that throttle clients: per user, per client id, per user and
client id together, per IP address, or the default of each. A limit is shown with its unit (a byte rate as `1 MiB/s`).
Set or remove limits, then **Review changes**: the broker validates the change without applying it, and the review
says in words whose effective limit changes ("User app, client-id loader: producer byte rate goes from 1 MiB/s to
512 KiB/s") and which rule each entity now takes its limit from. A **default** also covers every client without a
quota of its own, and the cluster cannot list those, so the review says so and gives no count rather than a guess.
Lowering or removing a limit, or changing a default, is a destructive confirmation. The apply runs against the review
(a change released after the quotas moved on is refused as stale), is held where the approval gate is on, and the
audit event keeps the limits before, after and read back. Reading needs `quota:read`, changing needs
`quota:write`. A cluster whose brokers do not serve the quota APIs (before Kafka 2.6) has no such entry, and
Supported features says why.

## Kafka Connect

Register a cluster's Kafka Connect REST API in its connection settings: a `http` or `https` URL with no account in it,
and an optional credential as `user:password`, which is sealed and never shown again. Rahdar checks the URL against the
[endpoint policy](/reference/adr/0262-rahdar-connects-only-to-broker-addresses-the-endpoint-policy-allows) when you
save it and again before every request, so a name that later resolves to a refused address is refused before anything
is sent. A Connect cluster that belongs to another Kafka cluster, or has no endpoint registered, gives no Connect entry.

**Messaging → Kafka Connect** lists the connectors, failed ones first, with type, state, worker, task counts and the
first line of a failure. If the endpoint does not answer, the page says it cannot be reached, with the reason and when
it was last seen; it does not go blank. A connector's page shows its tasks and their failure traces, its settings and
the topics it reads or writes.

Create a connector, change its settings, pause, resume, restart (all, or only the failed) or delete it. Every change
is previewed first, from Connect's own validation of the settings, and the review says what it does ("Restarts the
connector's 3 tasks with the new settings. Changes 2 settings and 1 secret."). Secrets are masked everywhere:
Connect returns them in clear, so Rahdar masks them on every read and shows a secret only as set, changed or
unchanged, in the review, the approval request, the audit event and MCP answers. An update that does not name a secret
keeps it. Updating, deleting and restarting read as destructive confirmations. Reading needs `connector:read` and
changing needs `connector:write`.

## Transactions

**Activity → Transactions** lists the transactional producers with their state, timeout and the partitions a
transaction holds back. One that is past its timeout is flagged at the top: the coordinator aborts it by
itself, and until it does it blocks those partitions. **Abort…** previews what the abort does, names the
partitions it unblocks and that the producer is fenced, and is confirmed by holding. It needs `transaction:abort`.

Below that list, **Hanging transactions** looks only when you ask, and only for an open transaction the
coordinator does not know. No timeout ends that one, so it holds back every consumer that reads committed
records. The page header says which of the two a sentence is about. The cluster's account needs `Describe` on every
transactional id (`TransactionalId *`, with no rule that denies some), on the cluster and on the topic
`__transaction_state`. Without them it is not known which transactions are running, so the ones found are marked as
possibly running and cannot be aborted. The same holds while a partition of that topic has no leader,
and on a cluster whose authorizer does not list its rules as ACLs, such as Ranger: check and abort there with Kafka's
own `kafka-transactions.sh`, as a super user.

## Topology

**Observe → Topology** shows one Kafka cluster as groups of tiles and states the same facts in words; every system uses
this screen (see [Topology](/guide/index)). One tile is a broker that serves clients, grouped by rack. A controller
that serves none is a tile in the controller quorum band, which names the leader and says whether there is a majority;
a broker that also votes is a tile in both. A link joins two brokers that hold replicas of the same partition. It is
listed in words, with how many partitions they share, under the rack that holds them when it is in trouble (a shared
replica is out of sync, or a shared partition has no leader) and always under the chosen broker. The quorum leader is
named in words, not by colour alone. Above 24 brokers the tiles shrink, and above 60 they become cells; on a large
cluster the healthy racks start collapsed and the troubled ones open. Above 200 pairs the strongest 200 are kept, and
the page says how many links it left out. The table lists every broker either way. **Diagram** and **Table** live in
the address.

The health strip above the graph states the brokers reached of the brokers known, the controllers, the topics, the partitions,
the partitions that are under-replicated, the partitions with no leader, the partitions not led by their
preferred leader, and whether the controller quorum has a majority. Choose a broker to see its leaders, replicas held and replicas out of sync, its rack, its
address, whether the cluster reached it or why not, the partitions it leads, the replicas it holds and the
replicas out of sync, and a link to that broker's configuration. A partition that needs attention is listed under **Needs attention**
and links to **Observe → Replication**. Kafka reports no memory, disk or file descriptor figures for a node, so the
tile shows what the cluster itself says: leaders, replicas held, replicas out of sync and the quorum lag. Nothing on this screen writes: there is no action and no menu.

A figure the cluster does not know is **Unavailable**, with the reason, and never 0.

**ZooKeeper.** The brokers and their links are shown. The quorum section stays on the page and says the
controller is kept in ZooKeeper and cannot be read. It is not counted as healthy.

**KRaft before 4.0.** The quorum is shown with its leader and voters. The page states that a fenced broker is
not listed before Kafka 4.0, so a broker that is absent is not read as healthy.

**Dedicated controllers.** A controller that serves no clients is its own tile. It is not counted
among the brokers, and it has no co-replication link.

**More topics than one read describes.** The driver describes at most 2,000 topics at once. At 2,000 or more,
the topics and the partitions are stated as **at least** their figures, and so are the counts of the partitions
that need attention. The page says the read is incomplete and why. Names of topics that need attention are
listed up to 20, and the page says how many names were not listed.

Reading the cluster needs `cluster:read`. The counts of partitions that need attention come with that
permission. Their topic names also need `destination:read`. Without it the names are withheld, a note says so,
and the counts stay.

`GET /clusters/{id}/kafka/cluster` and the `kafka_describe_cluster` tool are gone. The same facts are
`GET /clusters/{id}/topology/graph`, and `describe_topology` for an assistant. A broker's configuration stays at
`/clusters/{id}/kafka/brokers/{broker}/config`.

## Partitions and replication

A topic's row has **Partitions**. The table keeps each partition's replicas in the broker's order. The first replica is the **preferred leader**. When another replica is leading, the row says so and does not rearrange the list. Each replica shows whether it is in sync, its bytes on that broker, and its **offset lag** as the broker reports it. Bytes are not a record count, and they do not include remote storage. A future replica, from a log-directory move that has not finished, is named as future.

**Local log start** and the **tiered offset** appear when the cluster can report them. A topic that is not tiered says so, and its local start matches the log start. A cluster that cannot answer the read says why, and the numbers are not invented. A broker that misses the log-directory read is named once. The replicas on the brokers that answered are still shown.

**Observe → Replication** lists only the partitions that are under-replicated, have an offline replica, or are not on their preferred leader. A cluster with none of those says so and shows no table. Nothing on this screen writes by itself.

Two actions, both previewed, confirmed by holding, and audited:

- **Elect preferred leaders** for the partitions you select. A partition already led by its first replica is left as it is. There is no unclean election.
- **Reassign** one partition. The form starts from the replicas it has. **Suggest placement** keeps those replicas and adds a broker for a rack that is not yet represented. The suggestion is labeled as a suggestion. Closing the form sends nothing. The preview shows both replica sets, both replication factors, the bytes to copy as an estimate, the throttle in bytes per second, and a duration estimate. A throttle is required. A replication factor below the topic's `min.insync.replicas` leaves confirm disabled and names both numbers. When the move finishes, a throttle this move added is removed, and a throttle that was already set is put back. The preview says which of those will happen.

A move that is in progress is listed, and cancelling it is its own preview and confirmation. Both actions need `destination:update`. Without it they stay visible and disabled, and they name the permission. An operation the brokers cannot do is not shown; the cluster's Supported features lists it with the reason.

## The shared screens on Kafka

### Groups on topics

**Messaging → Subscriptions** is headed **Groups on topics**. Each row is a group on one topic: its lag, how it stands and its members. The groups in trouble come first, and the one you choose opens beside the list, with its last hour. A group appears in this list only after a committed offset or a live assignment. A group with neither stays on **Messaging → Consumer groups**.

There is nothing to create here: a group appears on a topic when it reads it. Routing type, durability, pause and ring size are not on this page. Purge and an offset reset stay available on a group on a topic. Deleting an empty group stays on the group's own page. Deleting the row does not remove the group's members.

### Topics

**Resources → Destinations** is headed **Topics**, and the create control reads **New topic**. The form asks for the name, the partition count, the replication factor, and the settings the topic kind declares (`cleanup.policy`, `retention.ms`, `retention.bytes`, `max.message.bytes`, `min.insync.replicas`). Confirm by pressing and holding. It needs `destination:create`.

### Browsing messages

A topic, or a group on a topic, is read from **every partition** in one table by default, under the groups that read
the topic. A row has when the record was written, its key, its partition and offset, and a column for each field that
the JSON bodies share. The record you choose opens beside the list with its headers and its body; **Details** has the
rest. The page holds at most 200 records.
It is ordered by timestamp, then partition, then offset. A record with no timestamp says so. When a record sorts
after one the page already showed, the next page still delivers that earlier record and keeps reading after the
shown one. Offsets belong to their own partition: there is no single offset for the topic. The next page
continues each partition from its own offset, such as `0:120,1:40`. An earlier offset that is still owed is
named on that same place, as in `0:12::10`: partition 0 continues at offset 12 and still delivers offset 10.
A read that must stop before a record already shown is `0:10:11`. Latest shows the newest records on the first
page. A later page continues with older records and does not move on to a newer one.

Choose **One partition** to focus a single partition. The start is the earliest record, the latest records, an
**offset**, or a **time**. The same offset on every partition means that offset on each partition, not one
offset across the topic. The address holds the browse — every partition or the focused partition, and the start —
so it can be shared.

The page says when an offset is past the end (on one partition, where that partition ends; across every
partition, that each one ends at its own offset), and when retention removed the start, so the browse began
later than asked. Records of a transaction that is still open or was aborted are not shown. A record with a key
and no value is a **tombstone** and says so. A record's **headers** are listed in its detail and counted on its row;
the driver's own `openbroker.*` fields are left out, and a value that is not text is shown as base64. They are
governed like properties, so a masked value stays masked.

### Filtering a topic

The filter field is headed **Filter (SQL WHERE)**. It takes the condition of the [Message search](/guide/message-search)
dialect, with these columns: `key`, `partition`, `offset`, `body` (and `body->>'path'` into a JSON value),
`timestamp`, `size`, `messageId` and `props.<header>`, for example `partition = 2 AND key LIKE 'eu-%'`. Kafka
cannot select records where they are kept, so Rahdar reads them in turn from each partition and keeps the ones that
match, until the page is full or it has **scanned** 5,000 records, a limit shared by every partition
(`rahdar.messages.log-filter-scan-cap`). The page says how many it scanned and from which offset to which on each
partition, and **Next** carries on after them: when the scan stopped at its limit without a full page, more records
may match. A filter that never matches reads that many records per page, so narrow it by partition or start.
Filtering from the latest records reads forward from the end of the log less the scan limit.

A filter that is not in the dialect is refused with the keyword, operator or column that is wrong and where it is,
and at a literal only where; what you typed in a string is never repeated. A filter that names a field a content rule
masks, from a caller without `message:clear`, is refused naming the field, before any record is read, and a key
that a rule classifies is shown masked like a header.

### Following a topic

**Follow** shows records as they arrive, from the end of each partition, with no consumer group and no committed
offset. It takes the same filter, and one partition or all of them (up to 64). Rahdar polls every second, up to
200 records per partition. The follow is complete, not a sample: every record from the start is shown unless the
view says there is a **gap**, which means retention or compaction removed records before they were read. A partition
with more new records than one poll reads is marked **behind** with how many wait, and says when it has caught up.
Pausing keeps the records that arrive and says how many wait. The view keeps the newest 1,000 rows and says so.
You can follow at most five topics at once; a sixth is refused until you stop one. Following ends when you leave. It needs `message:read`.

### Producing a record

**Produce record** writes one record, with a key, a value, headers and an optional partition. Each of the key and
the value is written as **none** (no key, or a tombstone), **text**, **JSON**, **base64**, or through the schema
registry with the side's binding, as a JSON object that must fit the registered schema; a schema is never
registered here. **Preview** writes nothing: it says whether the partition is the one you chose, the key's hash or
the producer's choice, the size of each side, the schema subject, version and id, and a warning when a schema type
could not validate the record. A record that does not fit is refused naming the field and never its content. Confirm
by holding a button that names the topic. If the schema, a binding or the partition count changed since the preview,
Rahdar says so and asks for a new preview.

Producing needs `message:produce` on the topic, passes the approval gate as `message.produce` (the approver sees
sizes and the schema, never the key, value or header values), and is audited without content: the partition rule,
encodings, subject and version, header names and sizes, the partition's end offset before and the
partition and offset the record landed on after. If the broker's confirmation never came back, the outcome is **in
doubt**: look for the record before producing it again. Sending a message to a topic is refused; use **Produce
record**. The `produce_record` tool does the same through MCP: without an `etag` it previews, with the preview's
it produces.

### Exporting a page

**Export**, under **Actions**, saves the page of a browse, or the records a follow holds, as CSV or JSON, with headers and the decoded
key and value. It holds exactly what the page shows: a masked value stays masked in the file.

### Purge and truncate

Kafka keeps records by retention, not by consumption, so the two ways to remove them differ:

- **Purge** (`subscription:purge`), under **Actions** on a group on a topic, empties what that one group has not read. The preview
  names the members or the rebalance that make the system refuse it, and the confirmation stays disabled with
  that reason.
- **Truncate** (`destination:truncate`) on a topic deletes records before a cut for **every** reader: an offset
  per partition, or a time. The preview says how many records go and lists every group that would lose records
  it has not read, with the count. A compacted topic refuses it, with the broker's reason. It is confirmed by
  holding a button that names the count, is held for approval where the gate is on, and is audited with the
  log start offsets before and after.

### Per-record actions

A Kafka record is immutable and shared, so moving, copying, retrying and deleting one record cannot be done.
Those actions are not shown, Supported features lists them with the reason, and the API refuses them with the same one.
The same holds for any action the system's kind does not have.

## What the account cannot see

Kafka leaves out of its lists what the cluster's account may not describe, and does not say so. Rahdar does: such a list
carries a line with what is left out and what to grant. The line says "may", because an account that sees only what it was
granted may still see everything there is.

| List | The account needs |
| --- | --- |
| Topics, partitions and a group's lag | `Describe` on every topic |
| Groups on topics | `Describe` on every topic and every group |
| Consumer groups, and the groups named before a topic is deleted or truncated | `Describe` on every group |
| Transactions | `Describe` on every transactional id |

```bash
kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal User:<account> --operation Describe --topic '*'
kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal User:<account> --operation Describe --group '*'
kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal User:<account> --operation Describe --transactional-id '*'
```

`READ` includes `Describe`. `Describe` on the cluster alone is not enough for groups: Kafka then lists them and refuses their
details, and one refused group is enough to leave the list of groups on topics empty or out of date. Where Rahdar cannot
tell whether there are groups or transactions it is not shown, `Describe` on the topic `__consumer_offsets` or
`__transaction_state` settles it. Choose **Check again** after a grant; otherwise the line goes within ten minutes. In the API and in MCP answers the same facts are in the field `gaps`, which is absent when nothing is known to be
left out.

Rahdar finds out by asking about a random name that nobody uses, which creates nothing. If the account is refused, the
broker's authorizer log gets a line for each question, at most five each time however much is hidden: every ten minutes, after a
change and on **Check again**. The Transactions page is different: while it is open, Kafka logs a line for each transactional id that it hides. Where
the account may read the ACLs, Rahdar also asks about up to 20 names of each kind that the rules are on, those that deny
first, and stops at the first refusal. **On a cluster with `allow.everyone.if.no.acl.found=true`, do not add a
first rule for every topic**: it takes access from everybody who had it because no rule named their topic. Allow the
account on the topics whose rules leave it out.

Rahdar cannot notice a rule that hides some topics when the account may not read the ACLs, nor names that a custom
authorizer hides without a rule.

## Changes from a script {#changes-from-a-script}

These changes can be previewed and run through the API as [operations](/guide/api#operations), with the permissions,
approval and audit they have on their own pages.

| Change | Operation |
| --- | --- |
| Broker settings | `broker.update-config` |
| Leader elections and replica moves | `kafka.partition.elect`, `kafka.partition.reassign`, `kafka.partition.cancel-reassignment` |
| Open and hanging transactions | `transaction.abort`, `transaction.abort-hanging` |
| Connectors | `kafka.connector.change`, `kafka.connector.control` |
| Schemas, and how a topic is decoded | `schema.write`, `schema.binding` |

## Permissions

| Permission | Allows |
| --- | --- |
| `subscription:seek` | Reset a group's offsets. |
| `destination:update` | Change a topic's configuration, elect a preferred leader, or reassign replicas. |
| `destination:truncate` | Truncate a topic. |
| `message:produce` | Produce a record to a topic. |
| `access-rule:read` | List ACLs. |
| `access-rule:write` | Add and remove ACLs. |
| `quota:read` | List client quotas. |
| `quota:write` | Set and remove client quotas (Administrator only by default). |
| `connector:read` | List connectors, tasks, plugins and a connector's settings with secrets masked. |
| `connector:write` | Create, change, pause, resume, restart and delete connectors. |
| `transaction:read` | List transactions. |
| `transaction:abort` | Abort a transaction. |

See [Teams and permissions](/guide/teams-and-permissions) for how roles carry them.

## How large a cluster this covers

Measured on 2026-10-30 with Rahdar `2026.10.65` (`506a77d0`), one Kafka broker, 208 topics, 3,079 partitions
and 311 consumer groups (350 group-on-topic series). The machine, the method and every raw figure are in the
sizing guide.

At that size the Kafka lists, a group on 40 topics, an offset-reset preview, a topic's configuration, the ACL
list, transactions, brokers, a browse of 50 records and a backlog breakdown all answer within half a second
at the 95th percentile. A list asked for more rows than it will return stops at 500, and the body stays under
1 MiB. The scrape reads each cluster's nodes once a cycle and its subscriptions once a cycle, and reads
partitions as one batch at most every 30 seconds. A pass finishes inside its interval.

Metric history for a group on a topic is one sample a minute for each of six series, whether or not records
are being produced. An hour at 1,000 records a second stored 123,510 of those rows; a quiet hour stored
123,900. Both are under the ceiling of one row per metric per series per minute (126,000). The broker-event
store gained no Kafka rows in that hour. The live update for the subscription list is a signal about the
cluster once the names would pass 100. The steady read's longest frame was 18 bytes, and the longest frame
observed on this build was 549 bytes, both under the 8,192 byte budget.

## Related posts

- [Kafka dashboard: what to watch](/blog/2026-12-kafka-dashboard): the few numbers worth a screen, and what Kafka cannot report.
- [acks=all and min.insync.replicas](/blog/2026-12-kafka-durability-acks-min-insync-replicas): which settings protect a record.
- [Reset consumer group offsets safely](/blog/2026-12-reset-kafka-consumer-group-offsets-safely): a checklist for the runbook.
- [Delete a Kafka topic safely](/blog/2026-12-delete-kafka-topic-safely): who still reads it, and what is lost.
- [Kafka consumer lag](/blog/2026-12-kafka-consumer-lag-is-an-estimate): growing, flat or skewed, and why it is an estimate.
- [Dead letter queues](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis): how they work in Kafka, and how to move records back.
