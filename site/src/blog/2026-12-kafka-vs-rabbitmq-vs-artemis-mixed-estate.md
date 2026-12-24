---
title: "Kafka vs RabbitMQ vs ActiveMQ Artemis: when to use which"
description: "How Kafka, RabbitMQ and ActiveMQ Artemis differ in data model, delivery, retention, HA and management, when to pick each, and how to operate more than one."
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - kafka
  - rabbitmq
  - artemis
  - comparison
  - operations
image: /blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/dashboard-light.webp
---

# Kafka vs RabbitMQ vs ActiveMQ Artemis: when to use which

Kafka keeps an ordered log that many readers replay. RabbitMQ routes each message through exchanges into queues, and a consumer's acknowledgement removes it. ActiveMQ Artemis puts messages on addresses, and the address's routing type decides whether one consumer or every subscriber gets a copy. Pick Kafka when you need replay and throughput on a stream, RabbitMQ or Artemis when you need work queues and flexible routing, and expect to run more than one of them as you grow. This post compares how they differ for the person who operates them, then covers what it costs to run two or three at once.

None of the three is better in the abstract. Each was built around a different question, and the differences below follow from that.

## How the data models differ

**Kafka** stores records in topics. A topic is split into partitions, and a partition is an append-only log. Every record gets an offset, and order is guaranteed within one partition only. Readers do not take records away: a consumer group tracks a committed offset per partition and moves it forward.

**RabbitMQ** separates where a producer publishes from where a consumer reads. A producer publishes to an exchange (direct, fanout, topic or headers). Bindings route the message into one or more queues, and consumers read from queues. Queues come in three kinds: classic, quorum (replicated with Raft) and stream (an append-only log you can read from an offset).

**Artemis** publishes to an address. Queues are bound to the address, and the address has a routing type. With `anycast`, the message goes to one queue and one consumer receives it: a work queue. With `multicast`, every bound queue gets a copy: publish and subscribe. One broker speaks several protocols (Core, AMQP, MQTT, STOMP and OpenWire) against the same addresses.

## Delivery, ordering and retention

The biggest day-to-day difference is what happens after a consumer is done with a message.

- **Kafka retains by policy.** Records stay until `retention.ms` or `retention.bytes` removes old segments, or until compaction keeps only the latest record per key. A new consumer group can read the topic from the start, and an operator can move a group's offset back to reprocess.
- **RabbitMQ and Artemis delete on acknowledgement.** A message leaves its queue once the consumer acks it. An unacknowledged message is redelivered, so both give at-least-once delivery by default. A message that fails too often goes to a dead-letter destination. RabbitMQ streams are the exception on the RabbitMQ side: they retain like a log.

Ordering follows from the model. Kafka orders per partition, so the producer's choice of key decides what stays in order. A queue orders per queue, but redeliveries and several competing consumers can reorder what the application sees. Artemis offers message groups to pin related messages to one consumer.

Throughput follows too. A sequential log scales by adding partitions and consumers. A queue broker spends effort on per-message state: routing, acknowledgement, redelivery, priority and selectors.

## The consumer model

Kafka consumers pull. Within a group each partition is read by one member, so parallelism is capped by the partition count, and membership changes trigger a rebalance. The signal you watch is consumer lag, which is a subtraction between two offsets (we wrote about why [consumer lag is an estimate](/blog/2026-12-kafka-consumer-lag-is-an-estimate)).

RabbitMQ and Artemis push messages to consumers up to a prefetch or window limit, and competing consumers on one queue share the work with no partition cap. The signals you watch are queue depth, unacknowledged messages and consumer count.

## High availability

| | Kafka | RabbitMQ | Artemis |
| --- | --- | --- | --- |
| Unit of replication | Partition, with a leader and follower replicas | Quorum queue or stream, with Raft members | A live and backup pair |
| Durability knob | `acks=all` with `min.insync.replicas` | Quorum queue majority, publisher confirms | Journal on disk, replicated or shared store |
| Failure to watch | Under-replicated partitions, shrinking ISR | Memory or disk alarm, network partition, lost majority | Two nodes of a pair both live (split brain) |
| Cluster coordination | KRaft controller quorum (or ZooKeeper before 4.0) | Erlang cluster of nodes | Pairs, optionally clustered |

In Kafka, a write acknowledged with `acks=all` is safe only while the in-sync replica set is at least `min.insync.replicas`. In RabbitMQ, a node under a memory or disk alarm blocks every publisher in the cluster. In Artemis, the question that matters in an incident is which node of a pair is live right now.

## The management surface

You operate each one through a different door.

| | Kafka | RabbitMQ | Artemis |
| --- | --- | --- | --- |
| Management interface | Admin API (over the Kafka protocol) | Management HTTP API | Jolokia over HTTP |
| Vocabulary | topic, partition, consumer group, offset | exchange, binding, queue, vhost | address, queue, routing type |
| Reset or replay | Move a group's offset | Re-publish from a dead-letter queue, or read a stream from an offset | Move or retry messages between queues |
| Config surface | Topic configs, ACLs | Policies, permissions per vhost | `broker.xml`, security settings |

## Which one to use

| You need | Start with |
| --- | --- |
| Replay, many independent readers, high-volume event streams | Kafka |
| Work queues, rich routing, request-reply, per-message TTL and priority | RabbitMQ or Artemis |
| Jakarta Messaging (JMS) applications and several wire protocols on one broker | Artemis |
| A log you can re-read, inside an AMQP broker | RabbitMQ streams |

This is a starting point, not a verdict. Teams that run Kafka for events routinely run a queue broker for commands and background jobs, because the two answer different questions.

## Why companies end up running two or three

It rarely starts as a decision. A data platform team adopts Kafka for event streams. A product team already has an Artemis broker behind a JMS application. A vendor integration arrives expecting RabbitMQ. Each choice is sound, and then there are three systems.

The cost shows up on call:

- **Three vocabularies.** "The queue is backing up" means a consumer group's lag in one system and a queue's depth in another.
- **Three consoles and three sets of credentials.** An incident that crosses systems starts with finding which tool, and which login, answers the question.
- **Different health signals.** An ISR shrink, a memory alarm and a split pair are all emergencies, and each is found in a different place.
- **No single backlog number.** Adding lag, queue depth and address depth gives a total only if someone says what each term means.

The people who manage this well write down the shared questions, such as which cluster is unhealthy, where the backlog is and what changed recently, and stop pretending the systems are the same.

## One estate across systems

We built [Rahdar](/guide/) for that situation. It is an open-source (Apache-2.0) operations console for Apache Kafka, RabbitMQ and Apache ActiveMQ Artemis. One instance holds many clusters of all three systems: one estate, one vocabulary, and totals that each say how exact they are.

In Rahdar's words a **destination** is a topic, an exchange or an address, and a **subscription** is a consumer group reading a topic or a queue. Every row still carries its native name, so you read "Topic" or "Quorum queue", not a neutral word.

The Dashboard is the first page. It opens with what is wrong, then lists the backlogs that need someone, and gives every cluster you may see one line with what arrives, waits and leaves. A figure that is not exact carries a mark, ≥ for at least and ≈ for an estimate, and one that cannot be read says so, never 0.

![The Dashboard: the node artemis-b2 has not answered for 7 minutes, 61,218 messages wait in ledger.postings and grow by 143 a second, and four clusters on Artemis, Kafka, RabbitMQ and ActiveMQ Classic each show what arrives, waits and leaves.](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/dashboard-light.webp)

The Dashboard is read from what Rahdar already stored, so opening it never sends a request to a broker. Reads are also batched per node and tiered by how fast a thing changes: on Artemis that is one Jolokia POST per node, never one per queue.

## Shared screens, system-only screens

Here is the design rule that makes a mixed estate honest: a shared screen exists only where every system can do the thing, and a system-only screen appears only for that system.

Subscriptions, Destinations, Consumers, Metrics and Alerts work on all three. A screen for what only one system has is shown only on clusters of that system:

- **Kafka:** consumer groups with offset reset, transactions, partitions and replication, ACLs.
- **RabbitMQ:** bindings, policies, shovels and federation links.
- **Artemis:** broker configuration with drift per node, setup review, message capture and transfer, and the live and backup roles.

Rahdar keeps a features-by-system matrix in [Supported versions and features](/guide/supported-versions). Message capture, message transfer, broker configuration and setup review are Artemis only. Offset reset and transactions are Kafka only. Browsing and the SQL Console cover Kafka topics, RabbitMQ streams and Artemis queues, and classic and quorum queues on RabbitMQ cannot be browsed because RabbitMQ only hands their messages to a consumer.

That last line is the point. Rahdar does not paper over what a cluster cannot do:

> A screen a system cannot offer is not shown for it, and the reason is listed. A permission you lack leaves the control visible and disabled with its reason. A capability that has not been established yet leaves the control enabled, with the uncertainty stated.

Rahdar gives each system its own topology on the same screen. Kafka draws racks, the controller quorum and which brokers share replicas. RabbitMQ draws the cluster's nodes, their alarms and partitions, and the shovels and federation links to other brokers. Artemis draws live and backup pairs, and polls the HA role from every node on every cycle rather than reading it from configuration.

![The Rahdar topology of a RabbitMQ cluster: its nodes with their alarms and partitions, and the shovels and federation links to other brokers](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/rabbitmq-topology-light.webp)

The Dashboard puts all three on one page, and each system's health is judged on the same scale. It is open source, and a star on [GitHub](https://github.com/sudoitir/rahdar) helps other operators who run more than one broker find it. It runs from one compose file: see the [Quickstart](/guide/quickstart).

## What it will not do

Honest limits matter more in a comparison than in a pitch:

- It manages brokers you already run. It does not install or configure them from scratch.
- It supports Kafka from 2.1, RabbitMQ from 3.13, ActiveMQ Classic from 5.18 and Artemis from 2.33.0. Older clusters are refused with the supported range named.
- It is not a message-queue client. The SQL Console is read-only.

Per-system detail is in the guides for [Kafka](/guide/kafka), [RabbitMQ](/guide/rabbitmq) and [Artemis](/guide/artemis). If the estate still has ActiveMQ Classic, see [what to watch on it](/blog/2026-12-activemq-classic-dashboard).

## FAQ

### Is Kafka a message queue?

Kafka is a distributed log that can serve queue-like workloads. Consumers in a group share partitions, so each record in a partition goes to one member of the group. Kafka does not delete a record when it is consumed, and retention decides how long it stays.

### Can Kafka replace RabbitMQ or Artemis?

Sometimes, for streaming and event workloads. Per-message acknowledgement, priorities, selectors, per-message TTL and routing by key or pattern are native to queue brokers and take extra design on a log. Many teams keep both.

### What is the difference between RabbitMQ and ActiveMQ Artemis?

Both are queue brokers that delete on acknowledgement. RabbitMQ routes through exchanges and bindings, and uses AMQP 0-9-1 natively. Artemis publishes to addresses with an anycast or multicast routing type, and one broker serves Core, AMQP, MQTT, STOMP and OpenWire.

### How do I monitor Kafka, RabbitMQ and Artemis in one place?

Use a console that covers all three, so one screen answers which cluster is unhealthy and where the backlog is. [Rahdar](/guide/) does this for Kafka, RabbitMQ and Artemis. Whatever you choose, check that each total says how exact it is.

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
