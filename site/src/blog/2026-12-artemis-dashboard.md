---
title: "ActiveMQ Artemis dashboard: live, backup and split brain"
description: "A dashboard for Apache ActiveMQ Artemis clusters: live and backup roles asked of every node, corroborated split brain, batched Jolokia reads and the broker.xml fix."
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-artemis-dashboard/artemis-topology-light.webp
tags:
  - artemis
  - activemq
  - dashboard
  - monitoring
---

# ActiveMQ Artemis dashboard: live, backup and split brain {#activemq-artemis-dashboard-live-backup-and-split-brain-at-a-glance}

Apache Artemis (ActiveMQ Artemis until it became its own Apache project with 2.50) ships a management console powered by Hawtio, at `http://host:8161/console` on each broker, locked down to localhost by default ([Artemis documentation](https://activemq.apache.org/components/artemis/documentation/latest/management-console.html)). It shows the broker you opened. In a cluster of live and backup pairs, the questions after a page are about all of them at once: which nodes are live, did a backup take over, are two nodes of one pair live together, and which node is the backlog sitting on.

We build Rahdar, an open-source console for Artemis, ActiveMQ Classic, Kafka and RabbitMQ, so this post uses its Artemis screens as the example. Every behaviour described is in the [Artemis guide](/guide/artemis).

**TL;DR**

- Learn the HA role by asking every node whether it is active, on every cycle, never from configuration.
- Raise split brain only on corroborated evidence, or a planned failover will page you.
- Read each node with one batched request, so the dashboard is never the reason a broker falls over.

## One management URL finds the cluster {#one-management-url-finds-the-cluster}

Give Rahdar one broker's management URL and the management account, and it finds the rest of the cluster from the broker. Artemis advertises only its Core connectors, never where a broker's management endpoint is, so Rahdar keeps a management URL pattern for the cluster (your URL with the host left free), puts each other node's host into it, and keeps the address only when the broker that answers reports the expected NodeID. **Check connection** lists every node it found, with its role, NodeID, version and management URL, and what each account did there.

Rahdar knows a broker by its NodeID, not by the URL you typed, so the same broker reached by its IP address or another port is still one broker, and it cannot be registered into two clusters.

## Live, backup and split brain {#live-backup-and-split-brain}

A live and backup pair shares one NodeID. Rahdar never infers the HA role from configuration: it asks every node on every cycle whether it is active, and the topology shows the answer.

![The Artemis topology in Rahdar: three live and backup pairs with their replication state, one backup unreachable with the reason, and a detail panel for one node](/blog/2026-12-artemis-dashboard/artemis-topology-light.webp)

Split brain needs care. Nodes are read in separate calls, so during a planned failover two nodes can both have said active without ever being live together. Two nodes of one pair active in the same cycle is *suspected*; the same finding on a later cycle is *critical*, and only critical raises the alert. Readings from different cycles are sampling skew and clear the suspicion. Detection therefore takes about two cycles of the HA tier, 5 seconds by default. The reasoning is in [Artemis high availability: live, backup and split brain](/blog/2026-12-artemis-high-availability-live-backup-split-brain).

## A cluster Overview that admits what it could not read {#a-cluster-overview-that-admits-what-it-could-not-read}

Each Artemis cluster opens on an [Overview](/guide/cluster-overview): one health verdict, what needs attention first (firing alerts, setup review findings, stalled subscriptions), key figures, recent activity and the nodes. When some nodes do not answer, the figures say how many nodes they come from and are marked as floors.

![The Overview of an Artemis cluster with one node down: at least 79,896 messages waiting, read from 5 of 6 nodes, the backlog of each live node, the standby that gives no answer, and the three queues that need someone.](/blog/2026-12-artemis-dashboard/overview-light.webp)

## Gentle on the brokers {#gentle-on-the-brokers}

Rahdar does not use JMX. Management goes over Jolokia: reads are batched into one request per node, never one per queue, tiered by how fast a thing changes, and behind a per-node rate limiter. The Artemis Core client is a second channel for notifications and faithful message I/O.

When a capability is missing (the Core client is not reachable, or a management operation is not exposed), the screens that need it are not shown. The cluster's **Supported features** lists each one with the reason and the exact `broker.xml` snippet that enables it.

## Beyond the dashboard {#beyond-the-dashboard}

A dashboard tells you where to look. On Artemis, Rahdar also has:

- **[Flow](/guide/flow)**: producers, addresses, queues and consumers for the whole cluster in one graph, with diverts, bridges and the hops between nodes, each route labelled with its rate.
- **[Setup review](/guide/setup-review)** of HA, clustering, durability and message-safety configuration.
- **[Message transfer](/guide/message-transfer)** between queues, nodes and clusters, which never holds the only copy of a message.
- **[Broker configuration](/guide/broker-configuration)**: declare address settings, security settings, diverts, addresses and queues, apply them canary-first, and see each node's drift.

![The Flow page of an Artemis cluster: the layers to show, and the graph from producers through destinations to the subscriptions they route to, each route labelled with its rate and each subscription without a consumer in red.](/blog/2026-12-artemis-dashboard/flow-light.webp)

## Limits, honestly {#limits-honestly}

- Supported releases are Artemis 2.33.0 and later; CI tests 2.33.0 and 2.57.0, the two ends of the range ([supported versions](/guide/supported-versions)).
- Rahdar needs PostgreSQL next to it, and the brokers' Jolokia endpoint must be reachable from it.
- Detecting split brain takes about two HA cycles on purpose, so a planned failover does not raise it.

For one broker on a laptop, the console that ships with Artemis is the simpler choice. Rahdar earns its place with pairs, several nodes and several clusters, or when Artemis sits next to Kafka, RabbitMQ or ActiveMQ Classic.

## Try it {#try-it}

Start Rahdar from the [quickstart](/guide/quickstart) and register an Artemis cluster with one management URL. Rahdar is open source under Apache-2.0; the code is on [GitHub](https://github.com/sudoitir/rahdar).
