---
title: "Dead letter queue: how Kafka, RabbitMQ and Artemis differ"
description: "What a dead letter queue is, who decides a message is dead in Kafka, RabbitMQ and Artemis, what happens when none is set, and how to replay one safely."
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

# Dead letter queue: how Kafka, RabbitMQ and Artemis differ

A dead letter queue (DLQ) holds messages that could not be processed or delivered, so that they stop blocking the ones behind them and somebody can look at them. The idea is the same everywhere. What differs is who decides that a message is dead, and what happens when nobody configured a place for it.

| | Kafka consumer group | Kafka share group (4.4) | RabbitMQ | ActiveMQ Artemis |
| --- | --- | --- | --- | --- |
| Who decides | Your application or framework | The broker | The broker | The broker |
| Attempts by default | Whatever your code does | 5 | Quorum queue: 20 redeliveries since 4.0. Classic queue: no limit | 10 |
| With no DLQ set | Your code skips the record or stops | The record is archived and not delivered again | The message is dropped | The message is dropped |
| Where the origin is written | Headers of the framework that wrote it | `__dlq.errors.*` headers | `x-death` and `x-first-death-*` headers | `_AMQ_ORIG_ADDRESS`, `_AMQ_ORIG_QUEUE` |
| Replay | Produce a copy to the original topic | Produce a copy to the original topic | Shovel, or consume and publish | `retryMessages`, `moveMessages` |

In three of the four columns a missing setting loses messages without an error in the application. Check that before you need it.

ActiveMQ Classic is a separate broker with its own rule: after six redeliveries a persistent message goes to one shared queue, `ActiveMQ.DLQ`, without any configuration. That has [a cost of its own](/blog/2026-12-activemq-classic-dashboard).

## Does Kafka have a dead letter queue?

For consumer groups, no. For share groups, yes, since Kafka 4.4. Connect and Streams have their own.

### Consumer groups

The broker stores a log and an offset for each group. It never learns that your code failed on a record, so a dead letter topic is something your side writes. Spring Kafka's `DeadLetterPublishingRecoverer` sends a failed record to `<topic>-dlt` by default (older releases used `<topic>.DLT`), with headers for the original topic, partition, offset and exception. Without a framework it is a catch block that produces to `orders-dlq`.

No name is enforced, so `orders.DLT`, `orders-dlq` and `dlq.orders` can all exist on one cluster.

### Connect and Streams

A Kafka Connect sink with `errors.tolerance=all` and `errors.deadletterqueue.topic.name` writes the records it cannot handle to that topic. Set `errors.deadletterqueue.context.headers.enable=true` as well, or the records arrive without `__connect.errors.topic` and the other headers that say where they came from.

Kafka Streams has had [dead letter support in its exception handlers](https://kafka.apache.org/blog/2026/02/17/apache-kafka-4.2.0-release-announcement/) since 4.2, through `errors.dead.letter.queue.topic.name`.

### Share groups

A share group acknowledges records one by one, so the broker knows how often each was delivered. From [Kafka 4.4](https://kafka.apache.org/blog/2026/10/22/apache-kafka-4.4.0-release-announcement/), a record that a consumer rejects, or that passes `share.delivery.count.limit` (5 by default), can be written to a dead letter topic by the broker itself:

~~~bash
kafka-features.sh --bootstrap-server localhost:9092 upgrade --feature share.version=2

kafka-topics.sh --bootstrap-server localhost:9092 --create \
  --topic dlq.shipping --partitions 1 \
  --config errors.deadletterqueue.group.enable=true

kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type groups --entity-name shipping \
  --add-config errors.deadletterqueue.topic.name=dlq.shipping
~~~

The topic must allow it, and its name must start with `dlq.` unless the cluster setting `errors.deadletterqueue.topic.name.prefix` says otherwise.

We rejected five records on `apache/kafka:4.4.0` with exactly this setup. The console consumer printed the headers, then the key and the value:

~~~text
__dlq.errors.topic:orders,__dlq.errors.partition:0,__dlq.errors.offset:0,__dlq.errors.group:shipping,__dlq.errors.delivery.count:1,__dlq.errors.message:Offset rejected by client.  null  null
~~~

The key and value are `null`. By default the broker writes only where the record was, not the record. If retention removes the original first, the content is gone. Set `errors.deadletterqueue.copy.record.enable=true` on the group to copy the record too, and give the topic the same protection as the original, because it now holds the same data.

One limit from [KIP-1191](https://cwiki.apache.org/confluence/display/KAFKA/KIP-1191%3A+Dead-letter+queues+for+share+groups): if the broker cannot write to the dead letter topic for a reason that a retry does not fix, it logs an error and archives the record anyway.

Whoever writes it, a dead letter topic is an ordinary topic. Retention deletes its records like any others, so with `retention.ms` at seven days you have seven days to decide.

## How do dead letters work in RabbitMQ?

A queue names a dead letter exchange, by policy (`dead-letter-exchange`, which RabbitMQ recommends) or by the `x-dead-letter-exchange` argument. A message goes there for one of four reasons:

| Reason | Happens when |
| --- | --- |
| `rejected` | A consumer calls `basic.reject` or `basic.nack` with requeue set to false |
| `expired` | The message's TTL ran out |
| `maxlen` | The queue reached its length limit |
| `delivery_limit` | A quorum queue delivered it too often |

The exchange routes it like any other publish, so the dead letter queue is simply a queue bound to that exchange. If the exchange does not exist, or no binding matches, the message is lost. The history is in `x-death`, one entry for each queue and reason, newest first. `x-first-death-queue` and `x-first-death-reason` keep the first one.

**The delivery limit applies even if you never set it.** Since RabbitMQ 4.0 a [quorum queue's limit is 20](https://www.rabbitmq.com/docs/quorum-queues). On 4.4.0 we put one message into a quorum queue with no dead letter exchange and rejected it with requeue again and again. It came back 21 times, then the queue was empty and nothing had been written anywhere.

**`basic.nack` no longer counts.** Since 4.3, a message requeued with `basic.nack` does not move towards the limit, and one requeued with `basic.reject` does. A consumer that nacks a poison message can now receive it forever.

**Dead lettering can lose messages.** By default the broker republishes without confirms, so a dead letter queue that is unavailable at that moment misses the message. Quorum queues have an [at-least-once strategy](https://www.rabbitmq.com/docs/quorum-queues#dead-lettering) for this.

## How do dead letters work in ActiveMQ Artemis?

The rule is in the address settings of `broker.xml`, matched by address or wildcard:

```xml
<address-setting match="orders.#">
  <dead-letter-address>DLQ</dead-letter-address>
  <max-delivery-attempts>5</max-delivery-attempts>
  <redelivery-delay>10000</redelivery-delay>
  <expiry-address>ExpiryQueue</expiry-address>
</address-setting>
```

After `max-delivery-attempts` failed deliveries (10 by default, `-1` for no limit) the message moves to the dead letter address. An expired message goes to the expiry address instead, so the two kinds of failure do not mix. The message keeps its body and properties and gains `_AMQ_ORIG_ADDRESS` and `_AMQ_ORIG_QUEUE`.

An address with no `dead-letter-address` drops the message after the last attempt. An address that has one, but no queue bound to it, has nowhere to keep it either. `auto-create-dead-letter-resources` lets the broker create that queue; it is off by default.

## What to check before you move anything

Whatever killed the messages is usually still there. Replay into a broken consumer and the same messages come back, with a higher count.

1. **Find the cause.** `expired` and `rejected` have different fixes.
2. **Fix the consumer first**, or confirm that the bad input has stopped.
3. **Read real messages**, bodies and headers. The count alone tells you nothing about the cause.
4. **Take the target from the headers.** If the origin is not there, stop and find out.
5. **Expect disorder and duplicates.** A replayed message arrives after newer ones, and a crash during the replay can send some of them twice. The consumer has to tolerate both.
6. **On Kafka, check retention.** It may delete the evidence while you decide.
7. **Move ten, look, then move the rest.**
8. **Write down who moved what, from where, to where.**

![The messages of a Kafka topic from offset 5: the groups that read it with their lag, one row for each record with its key, partition, offset and the fields of its JSON body, and beside the list the whole body of the open record.](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/messages-light.webp)

## How to reprocess dead letters safely

### RabbitMQ: shovel a bounded batch

The shovel plugin moves messages from one queue to another. With `ack-mode` `on-confirm` it acknowledges a message only after the target confirmed it, so a crash can duplicate messages but not lose them. `src-delete-after` stops it after a number of messages:

~~~bash
rabbitmq-plugins enable rabbitmq_shovel

rabbitmqctl set_parameter shovel replay-orders '{
  "src-protocol": "amqp091", "src-uri": "amqp://",
  "src-queue": "orders.dlq", "src-predeclared": true,
  "src-delete-after": 10,
  "dest-protocol": "amqp091", "dest-uri": "amqp://",
  "dest-queue": "orders", "dest-predeclared": true,
  "ack-mode": "on-confirm"
}'
~~~

We ran this on RabbitMQ 4.4.0 with 25 messages in `orders.dlq`. Ten moved, 15 stayed, and the shovel removed itself. For the rest, use `"src-delete-after": "queue-length"`, which moves what is in the queue when the shovel starts. Without `src-delete-after` the shovel keeps running and returns every new dead letter to the consumer that rejected it.

### Artemis: retry or move

`retryMessages` on the dead letter queue sends every message back to where it came from. `moveMessages` takes a filter and a target. An empty filter matches everything, so count first.

### Kafka: produce a copy

Read the dead letter topic and produce each record to the topic its headers name. The dead letter stays where it is, because a log cannot remove one record. Run the same replay twice and the records are sent twice, so note the offsets you have done.

## How Rahdar shows and moves dead letters

We build [Rahdar](https://github.com/sudoitir/rahdar), an open-source console for Kafka, RabbitMQ, ActiveMQ Classic and Artemis.

**Kafka.** Dead letters lists the topics a share group names, the ones you mapped, and the ones whose name follows a common rule, such as `orders.dlq` or `orders-dlt`. A topic found by its name says **Matched by name** until the headers of its records confirm it. The preview of a re-drive says how many records go to which topic and how many stay because their origin is unknown. An origin taken only from the topic's name must be acknowledged before anything is sent.

![The re-drive preview for the orders.dlt topic: 9 records go to orders, 3 are not sent because their origin could not be resolved, partitions are kept, a warning to acknowledge, and a press-and-hold button](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/dead-letters-light.webp)

Here 9 records return to `orders` and 3 stay. Part of the range was sent before, so that warning has to be ticked too. The re-drive is a copy with at-least-once delivery: after a crash at most one batch (500 records or 8 MiB) is in doubt, and the run says how many records that is.

It reads the headers written by Spring Kafka and Kafka Connect, and since release 2026.12.34 also `__dlq.errors.topic` of share groups. A record that holds only headers, which is what a share group writes unless it copies the record, is counted in the preview and never sent.

**Artemis and ActiveMQ Classic.** Dead letters lists the broker's own dead letter queues. Messages can go to another queue, or [to another cluster](/guide/message-transfer), after a preview.

**RabbitMQ.** There is no Dead letters screen, because RabbitMQ configures an exchange and not a queue. Use the shovel above. [Capture](/guide/message-search#capture-per-system) can record what arrives in a queue without consuming from it.

Every move is audited with ranges and counts, never with message content. The [quickstart](/guide/quickstart) runs Rahdar with sample brokers.

## FAQ

### What is the difference between a dead letter queue and a retry queue?

A retry queue holds messages that will be tried again after a delay. A dead letter queue holds the ones that nobody tries again until a person decides. Artemis does both with `redelivery-delay` and the dead letter address. In RabbitMQ, quorum queues have a built-in delayed retry; the older pattern is a queue with a TTL that dead-letters back to the first exchange.

### Where do Kafka dead letters go?

To an ordinary topic. For a consumer group your application or framework writes it, for Connect and Streams the configured topic, and for a share group on Kafka 4.4 the broker writes it to the topic named in the group's configuration.

### How many delivery attempts should I allow before dead-lettering?

Enough to survive a short outage of whatever the consumer depends on. Attempts without a delay are used up in milliseconds, so the delay matters more than the number: 3 to 5 attempts some seconds apart is a common start.

### Can I delete a message from a dead letter queue after I move it?

On RabbitMQ and Artemis a move already removes it. On Kafka you cannot delete one record. It stays until retention removes it, or until you delete everything before an offset.

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
