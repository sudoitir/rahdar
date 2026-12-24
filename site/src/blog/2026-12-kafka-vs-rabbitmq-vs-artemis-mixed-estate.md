---
title: "Kafka vs RabbitMQ vs ActiveMQ: which to use, and when"
description: "Which broker fits which job: a choice table, then Kafka vs RabbitMQ, ActiveMQ vs Kafka, Classic vs Artemis, share groups, and what running several costs."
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

# Kafka vs RabbitMQ vs ActiveMQ: which to use, and when

Use Kafka when several applications read the same events, or read them again later. Use RabbitMQ when each message is a job for one worker, or needs routing. Use ActiveMQ Artemis when your applications speak JMS, or when one broker has to serve several protocols.

| You need | Start with |
| --- | --- |
| Replay, many independent readers, high-volume event streams | Kafka |
| Work queues, routing by key or pattern, a TTL or priority for each message | RabbitMQ, or Artemis |
| Jakarta Messaging (JMS) applications | Artemis |
| AMQP 1.0, MQTT, STOMP and OpenWire clients on the same addresses | Artemis |
| A log you can read again inside a queue broker | RabbitMQ streams |
| Kafka topics, but workers that acknowledge record by record | Kafka share groups (4.2 and later) |
| To keep an existing ActiveMQ Classic running | Classic on a supported release; compare Artemis before a large change |

If two rows apply to you, running two brokers is a normal answer. The last part of this post is about that.

## Kafka vs RabbitMQ

The difference that decides most cases is what happens after a message is read.

| | Kafka | RabbitMQ |
| --- | --- | --- |
| Stores messages in | Topics, split into partitions | Queues, fed by exchanges |
| After a read | The record stays until retention or compaction removes it | The acknowledgement removes the message |
| A second application | Reads the same topic with its own group | Needs its own queue, bound before the messages arrive |
| Read again | Move the group's offset back | Only from a stream |
| Order | Within a partition | Within a queue, until a redelivery or a second consumer |
| Routing | The producer picks the topic and the key | Bindings: direct, topic, fanout, headers |
| More parallel work | More partitions, or a share group | More consumers on the queue |

**Kafka** gives every record an offset in an append-only log. A consumer group stores how far it has read, so ten groups can read one topic without affecting each other.

**RabbitMQ** separates where you publish from where you read. The producer sends to an exchange, and bindings decide which queues get the message. A queue is classic, quorum (replicated with Raft) or a stream, which keeps messages like a log.

The numbers to watch differ too. On Kafka it is [consumer lag](/blog/2026-12-kafka-consumer-lag-is-an-estimate). On RabbitMQ it is queue depth, unacknowledged messages and the number of consumers.

## Does a Kafka share group make Kafka a queue?

For work distribution, nearly. In a consumer group each partition has one reader, so six partitions mean at most six busy members. In a share group several consumers read the same partition and acknowledge records one by one. Share groups are ready for production [since Kafka 4.2](https://kafka.apache.org/blog/2026/02/17/apache-kafka-4.2.0-release-announcement/), and 4.4 adds [dead letters written by the broker](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis#share-groups).

What does not change: records are not delivered in strict order, a record is not removed when it is acknowledged, and there is no routing, priority or TTL for a single message.

## ActiveMQ vs Kafka

First say which ActiveMQ. The name covers two brokers with separate code and separate configuration.

| | ActiveMQ Classic | ActiveMQ Artemis | Kafka |
| --- | --- | --- | --- |
| Model | JMS queues and topics | Addresses with anycast or multicast queues | Partitioned log |
| After a read | Removed | Removed | Kept |
| JMS | 1.1, and part of Jakarta Messaging 3.1 | JMS 2.0 and Jakarta Messaging | No |
| Protocols | OpenWire, AMQP 1.0, MQTT, STOMP | Core, OpenWire, AMQP 1.0, MQTT, STOMP | Kafka's own |
| High availability | Two brokers on one shared store; the lock decides who serves | A primary and a backup, with a shared store or replication | Replicas for each partition |

Choose ActiveMQ when the applications already use JMS, need selectors or transactions across queues, and nobody needs to read a message twice. Choose Kafka when they do.

Between the two, new installations usually start with Artemis. Classic is still released, and Artemis accepts OpenWire clients, so you can move applications one at a time.

## High availability

| | Kafka | RabbitMQ | Artemis |
| --- | --- | --- | --- |
| What is replicated | The partition: a leader and followers | The quorum queue or stream: Raft members | The journal: replicated or on a shared store |
| Setting that protects a write | `acks=all` with [`min.insync.replicas`](/blog/2026-12-kafka-durability-acks-min-insync-replicas) | Quorum queue and publisher confirms | Durable message, sent blocking |
| Failure to watch | In-sync replicas shrinking | Memory or disk alarm, lost majority | [Both brokers of a pair live](/blog/2026-12-artemis-high-availability-live-backup-split-brain) |

One of these surprises people: a single RabbitMQ node with a memory or disk alarm blocks publishers across the whole cluster.

## How you manage each one

| | Kafka | RabbitMQ | Artemis and Classic |
| --- | --- | --- | --- |
| Interface | Admin API over the Kafka protocol | Management HTTP API | Jolokia over HTTP |
| Words | Topic, partition, consumer group, offset | Exchange, binding, queue, virtual host | Address and queue; queue, topic and subscription |
| Process again | Move the group's offset | Move from a dead letter queue | Retry or move messages |
| Configuration | Topic configuration, ACLs | Policies, permissions for each virtual host | `broker.xml`; `activemq.xml` |

## Running two or three of them

It is seldom one decision. The data team brings Kafka, a product already has a broker behind JMS, and a supplier needs RabbitMQ. The cost shows up on call:

- "The queue is backing up" means lag in one system and depth in another.
- An incident across systems starts with finding the right console and the right login.
- A shrinking ISR, a memory alarm and a split pair are equally urgent, and each shows in a different place.

It helps to write down three questions that apply to all of them, and where each is answered: which cluster is unhealthy, where is the backlog, and what changed last.

## One console for all of them

We build [Rahdar](/guide/), an open-source console for Kafka, RabbitMQ, ActiveMQ Classic and Artemis, for that situation. Its Dashboard gives each cluster one line: what arrives, what waits, what leaves.

![The Dashboard: the node artemis-b2 has not answered for 7 minutes, 61,218 messages wait in ledger.postings and grow by 143 a second, and four clusters on Artemis, Kafka, RabbitMQ and ActiveMQ Classic each show what arrives, waits and leaves.](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/dashboard-light.webp)

A figure that is not exact is marked, ≥ for at least and ≈ for an estimate. One that cannot be read says so and is never shown as 0.

Subscriptions, destinations, metrics, alerts and the [setup review](/guide/setup-review) work on all four. The rest depends on what the broker can do:

| | Kafka | RabbitMQ | Artemis | Classic |
| --- | --- | --- | --- | --- |
| Browse messages | Topics | Streams | Queues | Queues, as a window |
| [Message search](/guide/message-search) | Topics | Streams, and queues with capture | Queues | Queues |
| Message capture | No | Yes | Yes | Yes, with queue mirroring on |
| [Message transfer](/guide/message-transfer) | No | No | Yes | Yes, out of Classic |
| Offset reset, transactions | Yes | No | No | No |
| Broker configuration | No | No | Yes | No |

The [supported versions](/guide/supported-versions) page has the conditions. A classic or quorum queue in RabbitMQ cannot be browsed, because RabbitMQ only hands its messages to a consumer.

![The Rahdar topology of a RabbitMQ cluster: its nodes with their alarms and partitions, and the shovels and federation links to other brokers](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/rabbitmq-topology-light.webp)

Rahdar manages brokers you already run and does not install them. It needs PostgreSQL. It supports Kafka from 2.1, RabbitMQ from 3.13, Classic from 5.18 and Artemis from 2.33.0. If you run a single system, [another console may fit better](/guide/compare). To try it with sample brokers, use the [quickstart](/guide/quickstart).

## FAQ

### Is Kafka a message queue?

No, it is a log. A consumer group shares out partitions and a share group shares out records, so both can do the work of a queue, but the record stays in the topic until retention removes it.

### Can Kafka replace RabbitMQ or Artemis?

For events and for simple job distribution, often. If you rely on routing, priorities, selectors or a TTL for each message, you would have to build those yourself.

### What is the difference between RabbitMQ and ActiveMQ Artemis?

Both delete a message once it is acknowledged. RabbitMQ routes through exchanges and bindings. Artemis delivers from an address, where anycast means one consumer and multicast means every subscriber, and it implements JMS.

### Is ActiveMQ the same as Artemis?

No. "ActiveMQ" on its own usually means Classic, the older broker. Artemis is a different code base with its own configuration file, and Classic's `activemq.xml` does not work in it.

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
