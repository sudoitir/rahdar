---
title: "Dead letter queues in Kafka, RabbitMQ and Artemis"
description: "How a dead letter queue works in Kafka, RabbitMQ and ActiveMQ Artemis, and how to move dead letters back safely: preview first, small batches, an audit trail."
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - dead-letter-queue
  - kafka
  - rabbitmq
  - artemis
  - operations
image: /blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/dead-letters-light.webp
---

# Dead letter queues in Kafka, RabbitMQ and ActiveMQ Artemis

A dead letter queue holds the messages a consumer could not process or a broker could not deliver. RabbitMQ and ActiveMQ Artemis build it into the broker: a rule decides when a message is dead and where it goes. Kafka has no such rule, so a Kafka dead letter queue is a topic that an application or a connector writes to by convention. The rest of this post covers how each system decides, what to look at before you touch anything, and how to move dead letters back without making the incident bigger.

If you run these brokers in production, you have probably been handed a queue of 40,000 messages and the sentence "just replay them". Replay is the dangerous half. The first half, knowing why they are there, decides whether replaying works.

## Does Kafka have a dead letter queue?

No, not as a broker feature. A Kafka topic is an append-only log, and the broker never decides that a record has failed, because the broker does not know what your consumer does with it. A "dead letter topic" is therefore something your side writes:

- **Application frameworks.** Spring Kafka's `DeadLetterPublishingRecoverer` publishes a failed record to a topic, `<original>.DLT` by default, with headers that name the original topic, partition, offset and the exception.
- **Kafka Connect.** A sink connector with `errors.tolerance=all` and `errors.deadletterqueue.topic.name` set writes failed records to that topic. With `errors.deadletterqueue.context.headers.enable=true` it adds `__connect.errors.*` headers, including `__connect.errors.topic`.
- **Your own code.** A catch block that produces to `orders-dlq`.

Three consequences follow. Nobody enforces the name, so `orders.DLT`, `orders-dlq` and `dlq.orders` are all valid. The record is a normal record, so retention deletes it like any other: a dead letter topic with `retention.ms` of seven days forgets after seven days. And a record cannot be given back or deleted one at a time, so "moving it back" always means producing a copy to the original topic.

## How do dead letters work in RabbitMQ?

A queue can name a dead letter exchange, either by policy (`dead-letter-exchange`, the recommended way) or by the `x-dead-letter-exchange` queue argument, with an optional `x-dead-letter-routing-key`. A message is dead-lettered for one of these reasons:

| Reason | Happens when |
| --- | --- |
| `rejected` | A consumer calls `basic.reject` or `basic.nack` with requeue set to false |
| `expired` | The message TTL ran out before delivery |
| `maxlen` | A queue with a length limit dropped its oldest message to make room |
| `delivery_limit` | A quorum queue's delivery limit was reached |

The exchange routes the message like any other publish, so the dead letter queue is just a queue bound to that exchange. The broker records the history in the `x-death` header: one entry per queue and reason, with `count`, `reason`, `queue`, `exchange`, `routing-keys` and `time`. The headers `x-first-death-queue`, `x-first-death-reason` and `x-first-death-exchange` name the first death and stay fixed.

Two details bite. A message that dies in a cycle without ever being rejected is dropped rather than looped. And a queue with no dead letter exchange configured discards its dead messages silently, which is the default.

## How do dead letters work in ActiveMQ Artemis?

Artemis puts the rule in address settings in `broker.xml`, matched by address or wildcard:

```xml
<address-setting match="orders.#">
  <dead-letter-address>DLQ</dead-letter-address>
  <max-delivery-attempts>5</max-delivery-attempts>
  <redelivery-delay>10000</redelivery-delay>
  <expiry-address>ExpiryQueue</expiry-address>
</address-setting>
```

A message goes to the dead letter address when its delivery attempts pass `max-delivery-attempts` (the default is 10, and -1 means never). A message whose expiry passes goes to the expiry address instead, so the two failures land in different places. With `auto-create-dead-letter-resources` on, the broker creates the dead letter queue itself. The moved message keeps its body and properties and gains `_AMQ_ORIG_ADDRESS` and `_AMQ_ORIG_QUEUE`, which tell you where it came from.

If an address setting names no dead letter address, a poison message is dropped after its last attempt. Rahdar's [setup review](/guide/setup-review) lists "no dead-letter address (poison messages are dropped)" as a finding for that reason.

## What to check before you move anything

The failure that made them dead is usually still there. Replaying into a broken consumer produces the same dead letters again, now with a higher `x-death` count or a doubled load. Work through this list first:

1. **Find the cause.** Read the reason (`x-first-death-reason`, the exception headers, `_AMQ_ORIG_QUEUE`). `expired` and `rejected` need different fixes.
2. **Fix or confirm the consumer.** Deploy the fix, or know the bad input is gone.
3. **Look at real messages.** Browse a sample and read bodies and headers. Do not trust the count alone.
4. **Decide the target.** The original queue or topic, not a guess. If the origin is not in the headers, stop.
5. **Check ordering and idempotency.** A replayed message arrives after newer ones. A replay can also duplicate work, so the consumer must tolerate that.
6. **Check retention.** On Kafka, records are deleted by time, so a slow decision loses the evidence.
7. **Move a bounded batch first.** Ten messages, then a hundred, then the rest.
8. **Write down who did it.** An audit record of what moved, from where, to where.

![The messages of a Kafka topic from offset 5: the groups that read it with their lag, one row for each record with its key, partition, offset and the fields of its JSON body, and beside the list the whole body of the open record.](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/messages-light.webp)

Browsing before moving is what that screen is for. It shows records by partition and offset, with a filter over the records' keys, headers and bodies. Note that its page of records is the next window of each partition, not one global order, because a Kafka offset belongs to its own partition.

## How to reprocess dead letters safely

Each system has a native way to move messages, and each has a sharp edge.

**RabbitMQ.** Shovel or a script that consumes from the dead letter queue and publishes to the original exchange. The edge: if the consumer acknowledges before the publish is confirmed, a crash loses the message. Publish with confirms, then acknowledge.

**Artemis.** The queue management operation `moveMessages` moves the messages a filter selects to another address, and `retryMessages` sends every message in a dead letter queue back to its original address. The edge: an empty filter on `moveMessages` matches everything. Preview the count first and move in batches with `moveMessages`.

**Kafka.** Consume the dead letter topic and produce each record to its original topic, using the origin header. The edge: the source records stay, because a log cannot remove them. Run the same replay twice and the records go twice.

Whatever the tool, the same four rules hold: preview the count and the target, move a bounded batch, keep at-least-once delivery in mind and make the consumer idempotent, and keep an audit trail.

## How Rahdar shows and moves dead letters

[Rahdar](https://github.com/sudoitir/rahdar) is an open-source (Apache-2.0) console for Kafka, RabbitMQ, ActiveMQ Classic and Artemis. Its **Dead letters** screen is built on the rules above, and it is honest about the three systems differing.

**Artemis.** The screen lists the dead letter and expiry destinations the broker's address settings declare. Rahdar reads them from a cache that discovery fills, so opening the screen costs no broker read. Moving messages is [message transfer](/guide/message-transfer): a move or copy to a queue on another node or another registered cluster. Nothing touches a broker until you confirm, and the preview states what it found as refused, needs your acknowledgement, or could not be checked. A move is staged on the source broker in a durable queue, so Rahdar never holds the only copy. An interrupted run comes back as **Interrupted** with the messages still on the source broker, and offers **Resume** or **Return to source**.

**Kafka.** The screen lists the dead letter topics. A broker only knows one where a share group names it, so an operator can also map a dead letter topic to the topics it collects for. Names are never guessed: topics that match `*.dlt`, `*.DLT`, `*-dlq` or `dlq.*` are only offered as suggestions, because a wrong guess re-drives records into the wrong topic. A re-drive reads the origin of each record from, in order, the `openbroker.origin.topic` header, `kafka_dlt-original-topic`, `__connect.errors.topic`, and the mapping when it has exactly one origin. A record with no resolvable origin is counted and not sent.

![The re-drive preview for the orders.dlt topic: 9 records go to orders, 3 are not sent because their origin could not be resolved, partitions are kept, a warning to acknowledge, and a press-and-hold button](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/dead-letters-light.webp)

The preview in that capture is the dry run. It says that 9 records (3.6 KB) go back to the topics they came from, that the source topic is unchanged and nothing is removed, that 3 records stay because their origin topic could not be resolved, and that partitions are kept because both topics have 3. Part of this span was re-driven before, so you must tick that acknowledgement, then press and hold the button to confirm. The run is a copy: a cursor per partition advances only after the target acknowledged a batch, batches close at 500 records or 8 MiB, and delivery is at least once. A crash leaves at most one batch in doubt, and the run reports it as "up to N possibly duplicated". Re-driving the same span twice sends its records twice. For a topic an operator has mapped, Rahdar remembers how far each partition was re-driven, and the preview warns when a span overlaps that.

The one-line version: **a dead letter should be moved the way you would do it by hand, but only after the console has shown you the count, the target and the records it will leave behind.** Rahdar does this on one screen for Kafka and Artemis. It is open source, and a star on [GitHub](https://github.com/sudoitir/rahdar) helps other operators find it.

**RabbitMQ.** Rahdar has no Dead letters screen or Transfers for RabbitMQ yet. A view is listed only where the system declares it, and the Dashboard says so: its Dead letters tile prints "Excludes N clusters whose system keeps no default dead-letter destinations". For RabbitMQ you still use the management tools above. Rahdar says so, rather than show an empty screen that implies there is nothing to find.

Every move is audited. A cross-cluster run writes one event per cluster, and the audit record carries spans and offsets, not keys, values or header values.

To try it, [Quickstart](/guide/quickstart) runs Rahdar with one compose file. The [message transfer](/guide/message-transfer), [Kafka](/guide/kafka), [RabbitMQ](/guide/rabbitmq) and [Artemis](/guide/artemis) guides cover each system in detail.

## FAQ

### What is the difference between a dead letter queue and a retry queue?

A retry queue holds messages you intend to try again after a delay, and a dead letter queue holds messages you have given up on automatically. In Artemis, `redelivery-delay` handles the retry and the dead letter address takes over after `max-delivery-attempts`. In RabbitMQ the same shape is a TTL queue that dead-letters back to the main exchange.

### Where do Kafka dead letters go?

Into a topic by convention, written by your application framework, by Kafka Connect, or by your own code. Retention applies to it like any other topic.

### How many delivery attempts should I allow before dead-lettering?

Enough to ride out a transient failure and few enough that a poison message does not block the queue. A small number such as 3 to 5 with a delay between attempts is common. An unbounded setting (`-1` in Artemis) means a poison message never leaves.

### Can I delete a message from a dead letter queue after I move it?

On RabbitMQ and Artemis, a move removes it from the source. On Kafka you cannot remove one record, so a re-drive copies and leaves the original. For a mapped dead letter topic, Rahdar keeps a watermark per partition so it can warn you before the same span is sent twice.

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
