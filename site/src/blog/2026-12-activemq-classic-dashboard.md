---
title: "ActiveMQ Classic dashboard for brokers and shared-store pairs"
description: "A dashboard for ActiveMQ Classic: who holds the store lock, split brain, store and memory alerts, destinations, dead letters and search, next to your other brokers."
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-activemq-classic-dashboard/overview-light.webp
tags:
  - activemq
  - dashboard
  - monitoring
  - operations
---

# ActiveMQ Classic dashboard for brokers and shared-store pairs {#activemq-classic-dashboard-for-brokers-and-shared-store-pairs}

ActiveMQ Classic ships a web console on every broker, at `http://host:8161/admin` ([Apache ActiveMQ documentation](https://activemq.apache.org/components/classic/documentation/web-console)). It is enough to look inside one broker. It stops being enough when you run a shared-store pair and the first question after a page is which of the two holds the lock, or when Classic sits next to Artemis, Kafka or RabbitMQ and you want one place to see all of them.

We build Rahdar, an open-source console for ActiveMQ Classic, Artemis, Kafka and RabbitMQ, so this post uses its Classic support as the example. Every behaviour described is in the [ActiveMQ Classic guide](/guide/activemq).

**TL;DR**

- A Classic dashboard should say which node serves, which stands by, and whether two serve at once, by asking every node, not by trusting the configuration.
- Alert on the store, memory and temp store limits before producers block, and say so when a node reports no limit.
- Show what Classic cannot do as absent, with the reason, not as a broken button.

## Who holds the lock {#who-holds-the-lock}

In a shared-store pair, the node that holds the store's lock serves and the other waits. Configuration says which one you meant to be live; only the brokers know which one is. Rahdar asks every node on every scrape whether it holds the lock, so after a failover the topology shows the standby serving. Two nodes that both serve raise the critical **Split-brain** alert, and registering a pair where both serve is refused, because that is a split brain on one store.

That is why registration asks for a Jolokia URL on every node, not only one: each node is asked about the lock. Each node also gets an OpenWire URL (`tcp://host:61616` or `ssl://host:61617`). Failover and discovery URLs are refused, because Rahdar dials the nodes itself. **Check connection** lists which node serves and which stands by, and which features will be available, which will not with the reason, and which are not known yet. Nothing is saved until you register.

## The alerts that matter on Classic {#the-alerts-that-matter-on-classic}

Each Classic cluster gets these rules:

- **Store near limit**, **Memory near limit** and **Temp store near limit**: a warning at 80% of the limit for 5 minutes.
- **Split-brain**: two nodes serving at once.
- **Node down**.

A node that reports no limit leaves its rule unavailable rather than quiet, so a missing limit is never mistaken for a healthy one.

## The same Overview as every other broker {#the-same-overview-as-every-other-broker}

A Classic cluster opens on the same [Overview](/guide/cluster-overview) as Artemis, Kafka and RabbitMQ: one health verdict, what needs attention first, key figures, recent activity and the nodes. Every figure says whether it is exact, an estimate, not reported, withheld or unavailable, and never reads 0 because it could not be read.

![The Overview of an Artemis cluster with one node down: at least 79,896 messages waiting, read from 5 of 6 nodes, the backlog of each live node, the standby that gives no answer, and the three queues that need someone.](/blog/2026-12-activemq-classic-dashboard/overview-light.webp)

On the estate [Dashboard](/guide/dashboard), the Classic cluster is one line beside the others, with what arrives, waits and leaves drawn on the same scale. The Dashboard is read from what Rahdar already stored, so opening it sends no request to a broker.

## Messages, dead letters and search {#messages-dead-letters-and-search}

Destinations and durable subscriptions, browsing, sending, moving, copying and deleting messages, dead letters, bulk work across queues and transfers all work on Classic, each with a preview and an audit entry.

Classic browses from the head of a queue up to its `maxBrowsePageSize`. When a queue is longer, the page says it shows a window and names the setting, and the total stays exact.

Classic queues are searched with the rest of the estate in [Message search](/guide/message-search). Classic filters by selector (priority, time, headers, application properties) and cannot see the body, so a condition on the body is a scan of what a browse returns. A queue longer than that says so and suggests capture. [Capture](/guide/message-capture) on Classic needs the broker to mirror queues to topics (`useMirroredQueues="true"`); when the mirror topic is missing, Rahdar refuses and shows the exact `activemq.xml` to add.

![Message search across every cluster: one query over everything named orders, what each cluster answered, the matches over time in a colour for each cluster, and the messages of Artemis and Kafka in one list with their text.](/blog/2026-12-activemq-classic-dashboard/message-search-light.webp)

## Moving a backlog to Artemis {#moving-a-backlog-to-artemis}

If you are migrating, a Classic queue can be transferred to an Artemis queue on another cluster. The preview gives the exact count and the projected bytes and checks that the target will accept them. The run moves the messages in batches, reports each message's outcome, can be stopped and resumed, and leaves the Classic queue empty when it moves everything. See [Message transfer](/guide/message-transfer).

## Limits, honestly {#limits-honestly}

- Supported releases are ActiveMQ Classic 5.18 and later; CI tests 5.18.7 and 6.4.0 ([supported versions](/guide/supported-versions)).
- Jolokia must be reachable on every node.
- What Classic cannot do is not shown, and the cluster's **Supported features** lists it with the reason: expiring messages by hand, resetting counters, queue settings, taps, routing, request-reply, broker configuration and the setup review.
- Rahdar needs PostgreSQL next to it. The built-in console needs nothing.

If you only ever look at one broker, the console that ships with it is fine. Rahdar earns its place with a pair, with several clusters, or with several brokers of different kinds.

## Try it {#try-it}

Start Rahdar from the [quickstart](/guide/quickstart) and choose ActiveMQ Classic under **Clusters → Register cluster**. Rahdar is open source under Apache-2.0; the code is on [GitHub](https://github.com/sudoitir/rahdar).
