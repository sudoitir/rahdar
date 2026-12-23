---
title: Supported versions and features
seoTitle: "Supported Kafka, RabbitMQ and Artemis versions | Rahdar"
description: "Which Apache ActiveMQ Classic, Apache Artemis, Apache Kafka and RabbitMQ releases Rahdar supports, which features each system has, and what happens outside that range."
---

# Supported versions and features

Rahdar manages three broker systems. Each has its own range, and a cluster is checked against the range of the
system it runs.

## Features by system

A feature is offered only where the system can do it. Where it cannot, the screen is not shown for that system,
or says why.

| Feature | Kafka | RabbitMQ | Artemis | ActiveMQ Classic |
| --- | --- | --- | --- | --- |
| Browse messages | Topics | Streams only | Queues | Queues, as a window |
| Message search | Topics | Streams, and queues with capture | Queues, with an optional message index | Queues, with an optional message index |
| Message capture | No | Yes, on queues with a binding other than the default exchange | Yes | Yes, with queue mirroring on |
| Message transfer | No | No | Yes | Yes, out of Classic |
| Broker configuration | No | No | Yes | No |
| Setup review | Yes | Yes | Yes | Yes |
| Offset reset | Yes | No | No | No |
| Transactions | Yes | No | No | No |

Classic and quorum queues on RabbitMQ cannot be browsed or queried until capture is on for them: RabbitMQ can only hand
their messages to a consumer.
## Apache Kafka

| | Kafka release |
| --- | --- |
| Minimum | **2.1** |
| Tested | 2.1, 2.8 and 3.5 (ZooKeeper mode) and 3.9 and 4.x (KRaft mode, including share groups) |

Every release from 2.1 on is supported, in **KRaft** and in **ZooKeeper** mode. Rahdar never connects to ZooKeeper: it
reaches a ZooKeeper-mode cluster through its brokers, and says which mode the cluster runs in.

A cluster shows exactly what its brokers serve, and Rahdar asks the brokers rather than going by the release. What Kafka
added after your release is not offered, and Supported features lists it with the release that brings it. For
example, changing configuration needs 2.3, moving replicas and deleting consumer groups need 2.4, client quotas need
2.6, and listing transactions needs 3.0 (KIP-664). When every broker is upgraded, the feature appears within about
ten minutes; the cluster is not registered again. A cluster older than 2.1 is refused, because current Kafka clients
cannot talk to it (KIP-896): the check names the version it found and the supported range, and nothing is stored.

Kafka brokers report their version only as far as their protocol goes, so Rahdar often cannot name the exact
release. It then shows the version as a lower bound, **at least 3.5**, together with the mode, and never as an
exact number.

What a release or a mode cannot do is shown as unavailable, with its reason, and never read as healthy:

| On | Unavailable | Why |
| --- | --- | --- |
| ZooKeeper mode | The controller quorum | The quorum is a KRaft concept. The cluster view says the quorum is unknown, and a cluster whose brokers all serve is healthy with a note. |
| Before 4.0 | Share groups | They arrived with 4.0. The groups list shows only the group types the cluster has. |
| A cluster without an authoriser | ACLs | There is nothing to list. The ACLs page says so, with the broker's reason. |
| An account that may not describe a group or topic | That group's lag, or that topic's configuration | The figure says it could not be read and why, instead of showing 0. |

Registering a cluster newer than the range Rahdar was built against is accepted, with a warning.

## RabbitMQ

| | RabbitMQ release |
| --- | --- |
| Minimum | **3.13** |
| Tested | 4.x |

Every release from 3.13 on is supported. A cluster older than 3.13 is refused: the check names the version it
found and the supported range, and nothing is stored. Rahdar reads the version of every node and shows the
lowest, so a cluster in the middle of a rolling upgrade is shown at its oldest node.

What a cluster or an account cannot do is shown as unavailable, with its reason and the remedy:

| On | Unavailable | Why |
| --- | --- | --- |
| A cluster without the shovel plugins | The shovels list | The plugin is not enabled. The page names the plugins. |
| A cluster without the federation plugins | Federation links | The plugin is not enabled. The page names the plugins. |
| A cluster without the stream plugin | Browsing streams | Reading a stream needs the stream plugin. |
| Classic and quorum queues | Browsing messages | RabbitMQ can only hand their messages to a consumer, so only streams are browsed. |
| An account without the `monitoring` tag | The whole cluster | The check says so and gives `rabbitmqctl set_user_tags <user> monitoring`. |

Registering a cluster newer than the range Rahdar was built against is accepted, with a warning.

## Apache Artemis

| | Artemis release | Image CI tests |
| --- | --- | --- |
| Minimum | **2.33.0** | `apache/activemq-artemis:2.33.0` |
| Latest tested | **2.57.0** | `apache/artemis:2.57.0` |

Every release in between is supported. CI runs the whole integration suite against both ends of the range
on every pull request, not against each release in between.

Artemis became its own Apache project with 2.50: its images moved from `apache/activemq-artemis` (which ends
at 2.44.0) to `apache/artemis`. Rahdar treats both lines as one broker and compares versions by number.

## Apache ActiveMQ Classic

| | Classic release | Image CI tests |
| --- | --- | --- |
| Minimum | **5.18** | `apache/activemq:5.18.7` |
| Latest tested | **6.4.0** | `apache/activemq:6.4.0` |

A broker or a shared-store pair is managed through its Jolokia agent and OpenWire. See
[ActiveMQ Classic](/guide/activemq).

## How the range was established

The minimum is the oldest release that has every management operation Rahdar calls. Reading the broker's
management interface at each release, then running the integration suite against the candidates, shows
that the form of `addSecuritySettings` carrying the *view* and *edit* permissions, which message capture,
plugin taps and configuration edits set, first appears in **2.33.0**. An older broker cannot hold those
permissions, so Rahdar does not register it rather than set a weaker security setting than it shows.

One operation is newer: the JSON form of `createDivert` arrived in 2.38.0. On an older broker Rahdar falls
back to the positional form, which carries the same fields, so creating diverts, capture and plugin taps
work across the whole range.

The latest tested release is the newest Artemis release when Rahdar was built, and it matches the client
library Rahdar ships.

## What Rahdar does with a broker's version

Rahdar reads each node's version when a cluster is registered, and keeps it current while it polls the
node, so an upgraded broker is picked up without re-registering.

| The broker runs | Registration | Afterwards |
| --- | --- | --- |
| Older than 2.33.0 | Refused, naming the minimum. A connection check gives the same answer. | A node found later by topology discovery stays in the cluster and is marked *unsupported release* on the topology. |
| 2.33.0 to 2.57.0 | Accepted. | Everything is available. |
| Newer than 2.57.0 | Accepted, with a warning that the release is untested. | The node is marked *newer release than Rahdar has tested*. |

A node Rahdar reaches only through the Core protocol, with no management URL, has no known version and is
never refused on that account.

## Operations that need a newer release

When an operation needs a newer release than a node runs, and Rahdar cannot fall back, the control is not shown,
and the cluster's Supported features lists it with the release it needs. In a cluster whose nodes run different
releases, as during a rolling upgrade, a change is unavailable until every node can do it, so it never runs on some
nodes and not others. A read keeps working and says which nodes do not report it.

No operation needs this today: everything works from 2.33.0.
