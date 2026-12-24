---
title: Apache Artemis
seoTitle: "ActiveMQ Artemis management console | Rahdar"
description: "Manage an Apache ActiveMQ Artemis cluster from one management URL: live and backup roles per node, capability gating with the broker.xml fix, and its own views."
---

# Apache Artemis

Register an Artemis cluster as described below and it joins the estate beside any Kafka and RabbitMQ clusters,
with health judged on the same scale. Its own screens are in the cluster's navigation, and appear only for an
Artemis cluster. The screens every system shares work on Artemis too. Which releases are supported is on
[Supported versions and features](/guide/supported-versions).

Rahdar's words for Artemis follow the same vocabulary as everywhere else: an **address** is a destination, and a
**queue** is a subscription.

![The Artemis topology in Rahdar: live and backup pairs, with each node's role asked of the node itself](/img/readme/artemis-topology-light.webp)

## Register a cluster

One broker's management URL is enough: give Rahdar that URL and the
management account (and a separate Core account, if the brokers use one), and it finds the rest of the
cluster from the broker itself. Type several URLs in the same box, separated by commas, spaces or new lines,
to give more than one seed; each is shown as Rahdar will use it.

Artemis advertises only its Core connectors, never where a broker's management endpoint is. Rahdar
therefore keeps a **management URL pattern** for the cluster (`http://{host}:8161/console/jolokia`: your
URL with the host left free, editable under *Advanced*), puts each other node's host into it, and asks
that address which broker answers. The address is kept only when the answering broker reports the node's
NodeID; otherwise the node is listed as found, with the reason, and you can give it a URL by hand. If your
host name resolves to several addresses, Rahdar tries each one as a seed.

**Check connection** lists every node it found, with its role, NodeID, version, management URL (and whether
it came from your seed, from the pattern or was set by hand), and what the management account and the Core
account each did there: accepted, rejected, unreachable or not tried. A refused Core account does not hide
an accepted management account. When the brokers' running configuration can be read, the check also offers
to **adopt** it as the cluster's first declared revision: the switch is on when the nodes agree, and off,
with the differences listed, when they do not. Nothing is written to a broker either way.

Artemis brokers are registered once. Rahdar knows a broker by the NodeID it reports, not by the URL you
typed, so the same broker reached by its IP address, another port or with a trailing slash is still the
same broker. If any broker the check reaches or discovers already belongs to a registered cluster,
**Check connection** says which cluster, links to it, and **Register cluster** stays disabled. That holds
when only some of the brokers overlap, and when two people register the same brokers at the same moment:
one cluster is created and the other registration is refused the same way. A broker cloned or restored from
another broker's data directory carries the same NodeID, so Rahdar takes it for that broker; give it a
fresh journal and it gets its own.

## Capability gating

If an Artemis capability is missing (the Core client is not reachable, or a management operation is not exposed),
the screens that need it are not shown. The cluster's Settings, under **Supported features**, lists each one with the
reason and the exact `broker.xml` snippet that enables it. A capability that has not been established yet leaves the
control enabled, with the uncertainty stated.

Artemis applies the single most specific `security-setting` to an address, so a snippet restates every permission
the feature needs. For example, notifications on `activemq.notifications` need all three of these:

```xml
<security-setting match="activemq.notifications">
  <permission type="consume" roles="amq"/>
  <permission type="createNonDurableQueue" roles="amq"/>
  <permission type="deleteNonDurableQueue" roles="amq"/>
</security-setting>
```

The connection, session, delivered and expired notifications are emitted only when the notification plugin is
configured, and the same page offers that snippet too. Where a snippet is an address or security setting, the row
offers **Declare it in Configuration**, which opens the import preview on it
([Broker configuration](/guide/broker-configuration)).

## What the account cannot see

A broker guards each divert and bridge on its own, and may refuse the account its queue list. Rahdar compares the names the
broker gives with the rows it could read, so the routes and the subscriptions carry a line that says how many routes on which
node are hidden, or which node refuses its queues, with the entry to change:

- in `etc/management.xml`, the `get*` and `is*` methods of the diverts and bridges, and `listQueues` of the broker;
- where the broker checks permissions from `etc/broker.xml` instead, `view` on `mops.divert.#`, `mops.bridges.#` and
  `mops.broker.listQueues`.

**Only the closest match counts on a broker, so list every role that needs the access**, not only the account's: a new entry
takes it from the roles it does not name. In `etc/broker.xml` it also replaces every permission type of the wider match, such as
`mops.#`: an entry with `view` alone takes `edit` from everybody, and nobody can stop or start a bridge. So the entries for
diverts and bridges carry `edit` too. Fill in the roles that have each type today, and leave out a type that no role has.

## Who is live

A live and backup pair shares one NodeID. Rahdar never infers the HA role from configuration: it asks every node
on every cycle whether it is active, and the Topology page shows the answer
([High availability](/guide/high-availability#broker-pairs-in-topology) lists every state in words).

Split brain is flagged only on corroborated evidence ([ADR-0012](/reference/adr/0012-corroborated-split-brain)).
Nodes are read in separate calls, so a planned failover can leave two nodes that both said active, though they were
never live together. Two nodes of one pair active in the same cycle is *suspected*; the same finding on a later
cycle is *critical*, and only critical raises the alert. Readings from different cycles are sampling skew and clear
the suspicion. Detection therefore takes about two cycles of the HA tier, which is 5 seconds by default.

## No JMX: Jolokia for management, Core for messages

Rahdar does not use JMX. Jolokia over HTTP is the transport for management: reads are batched, one request per
node and never one per queue, tiered by how fast a thing changes, behind a per-node rate limiter. The Artemis Core
client is a second channel used for notifications and for faithful message I/O, and the features that need it are
gated on it being reachable, visibly, with the `broker.xml` that would enable it.

## Features built for Artemis

These are Artemis features, or have an Artemis part. The matrix on
[Supported versions and features](/guide/supported-versions#features-by-system) lists them against every system.

- **[Message search](/guide/message-search)** and its optional message index, fed by sampling or by [capture](/guide/message-capture).
- **[Message capture](/guide/message-capture)** into a Rahdar-owned, ring-bounded queue.
- **[Message transfer](/guide/message-transfer)** between queues and clusters.
- **[Broker configuration](/guide/broker-configuration)**: declare the address settings, security settings, diverts,
  addresses and queues a cluster should run, apply them canary-first, and see each node's drift.
- **[Setup review](/guide/setup-review)** of HA, clustering, durability and message-safety configuration.
- **[Flow](/guide/flow)** and request-reply tracing, whose flows view is offered only on Artemis clusters.

## Related posts

- [ActiveMQ Artemis dashboard](/blog/2026-12-artemis-dashboard): live, backup and split brain at a glance.
- [Artemis high availability](/blog/2026-12-artemis-high-availability-live-backup-split-brain): how a pair ends up with two live brokers.
