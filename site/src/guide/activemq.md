---
title: ActiveMQ Classic
seoTitle: "ActiveMQ Classic management console and migration to Artemis | Rahdar"
description: "Manage an ActiveMQ Classic broker or shared-store pair: who is live, destinations, messages, dead letters, alerts for store and memory, and moving a backlog to Artemis."
---

# ActiveMQ Classic

Register an Apache ActiveMQ Classic broker, or a shared-store pair, and it joins the estate beside your Artemis,
Kafka and RabbitMQ clusters, on the same dashboard and topology. Which Classic releases are supported is on
[Supported broker versions](/guide/supported-versions).

## Register a broker or a pair

Choose ActiveMQ Classic on **Clusters → Register cluster** (`/clusters/new?system=activemq`). Declare each node:

- a **name**;
- an **OpenWire URL**, `tcp://host:61616` or `ssl://host:61617`. Failover and discovery URLs are refused: Rahdar
  dials the nodes itself;
- a **Jolokia URL**, such as `https://host:8161/api/jolokia`. It is required on every node, because Rahdar asks every
  node which one holds the store's lock.

One account (user name and password) is used for both, with a **TLS bundle** if the certificates are not trusted
by the JVM. **Check connection** asks every node and lists which serves and which stands by, and which features
will be available, which will not with the reason, and which are not known yet. Nothing is saved until you
register. A pair where two nodes both serve is refused: that is a split brain on one store.

## What works on Classic

Destinations and durable subscriptions, browsing, sending, moving, copying and deleting messages, dead letters,
bulk work across queues, and transfers, each with a preview and an audit entry. Classic browses from the head of a
queue up to its `maxBrowsePageSize`: when a queue is longer, the page says it shows a window, names the setting,
and the total stays exact.

What Classic cannot do is not shown, and **Supported features** lists it with the reason: expiring messages by
hand, resetting counters, queue settings, taps, routing, request-reply, the SQL Console, broker configuration and
the setup review.

## Who is live

Rahdar asks every node on every scrape whether it holds the lock, never trusting the registration. After a
failover the topology shows the standby serving. Two nodes that both serve raise the critical **Split-brain**
alert.

## Alerts

Each Classic cluster gets **Store near limit**, **Memory near limit** and **Temp store near limit** (warning at 80%
of the limit for 5 minutes), **Split-brain** and **Node down**. A node that reports no limit leaves its rule
unavailable rather than quiet.

## Move a backlog to Artemis

On a Classic queue, **Transfer** to an Artemis queue on another cluster. The preview gives the exact count and the
projected bytes, and checks that the target will accept them. The run moves the messages in batches, reports
each message's outcome, can be stopped and resumed, and leaves the Classic queue empty when it moves everything.
See [Message transfer](/guide/message-transfer).

## The endpoint policy

Every address Rahdar connects to is checked first. Link-local addresses, cloud metadata among them, are refused
by default; **Settings → Installation** denies or allows ranges and denies host patterns
([Configuration](/guide/configuration)).
