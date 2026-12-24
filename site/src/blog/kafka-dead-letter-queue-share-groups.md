---
title: "Kafka 4.4 dead letter queue for share groups, tested"
description: "Kafka 4.4 can write dead letters itself, for share groups. The setup, the record it writes, four ways it loses one, and what is left after retention."
date: 2026-12-29
author: Mahdi Amirabdollahi
tags:
  - dead-letter-queue
  - kafka
  - share-groups
  - operations
image: /blog/kafka-dead-letter-queue-share-groups/dead-letter-after-retention.webp
---

# Kafka 4.4 dead letter queue for share groups, tested

Kafka 4.4 can write dead letters on its own. When a consumer in a share group rejects a record, or the record runs out of delivery attempts, the broker writes a record to a topic you chose. By default that record holds no key and no value, only headers that point at the original. If the original topic has already deleted the message, the pointer is all you have.

I ran it on a single `apache/kafka:4.4.0` broker on 24 December 2026. The commands below are the ones I ran, with the output trimmed.

## What the feature covers

It covers share groups, the queue-like groups where the broker hands out records one by one and tracks an acknowledgement for each. An ordinary consumer group still has no broker dead letter queue: its failed records go wherever your framework, connector or code sends them. The [dead letter guide for Kafka, RabbitMQ and Artemis](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis) covers that side.

The design is [KIP-1191](https://cwiki.apache.org/confluence/display/KAFKA/KIP-1191%3A+Dead-letter+queues+for+share+groups), and the [4.4 upgrade notes](https://kafka.apache.org/44/getting-started/upgrade/) describe the switches.

## How to turn it on

The feature needs `share.version` 2. My new 4.4.0 cluster already had it:

```bash
kafka-features.sh --bootstrap-server localhost:9092 describe | grep share.version
```

```text
Feature: share.version  SupportedMinVersion: 0  SupportedMaxVersion: 2  FinalizedVersionLevel: 2  Epoch: 33
```

A cluster upgraded from an older release can still be on level 1, because new binaries do not raise a feature level by themselves. This raises it:

```bash
kafka-features.sh --bootstrap-server localhost:9092 upgrade --feature share.version=2
```

Then you need a topic that allows being a dead letter topic, and a group that names it:

```bash
kafka-topics.sh --bootstrap-server localhost:9092 --create --topic dlq.billing \
  --config errors.deadletterqueue.group.enable=true

kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type groups --entity-name billing \
  --add-config share.auto.offset.reset=earliest,errors.deadletterqueue.topic.name=dlq.billing
```

The topic name must start with `dlq.`, unless you change the cluster setting `errors.deadletterqueue.topic.name.prefix`. The `share.auto.offset.reset` part only makes a new test group read from the start; the default is `latest`.

The broker can also create the topic, with `errors.deadletterqueue.auto.create.topics.enable=true` on the cluster. It is off by default and separate from `auto.create.topics.enable`. When I turned it on, the broker created the topic with the right flag already set.

## Four mistakes that lose the dead letter

`kafka-configs.sh` answered "Completed updating config for group billing" to every wrong setup I tried. The mistake shows up later, when a record is rejected and nothing arrives.

| Mistake | What happened on reject |
| --- | --- |
| The topic does not exist | No dead letter, an error in the broker log |
| The topic lacks `errors.deadletterqueue.group.enable=true` | No dead letter, an error in the broker log |
| The name does not start with the prefix | No dead letter, an error in the broker log |
| `share.version` is 1 | No dead letter, and no error about it |

For the first three, the log says what was wrong:

```text
ERROR Failed to write to DLQ, proceeding to ARCHIVED regardless. (kafka.server.share.SharePartition)
org.apache.kafka.common.config.ConfigException: DLQ topic does not exist and auto create is disabled on cluster for share group: billing, topic: dlq.missing.
```

"Regardless" is the important word. The group moves past the record and does not deliver it again. The console consumer showed no error. The original stays in the source topic until retention takes it, but nothing tells you which offset to look for.

The metrics did not show it either. After a reject with a missing topic, no `DeadLetterQueue` metric existed over JMX for the group, not even `DeadLetterQueueFailedProduceRequestsPerSec`. After two good writes, `DeadLetterQueueRecordCount` was 2. So alert on the log line, and reject one test record after every change to the setup.

## What the broker writes

I rejected one record with the default settings, turned copying on, and rejected another:

```bash
kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type groups --entity-name billing \
  --add-config errors.deadletterqueue.copy.record.enable=true
```

```bash
kafka-console-share-consumer.sh --bootstrap-server localhost:9092 \
  --topic orders --group billing --reject --timeout-ms 8000

kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic dlq.billing \
  --from-beginning --timeout-ms 5000 --formatter-property print.headers=true \
  --formatter-property print.key=true --formatter-property null.literal=NULL
```

The two dead letters, headers first, then key and value:

```text
__dlq.errors.topic:orders,__dlq.errors.partition:0,__dlq.errors.offset:1,__dlq.errors.group:billing,__dlq.errors.delivery.count:1,__dlq.errors.message:Offset rejected by client.	NULL	NULL
__dlq.errors.topic:orders,__dlq.errors.partition:0,__dlq.errors.offset:2,__dlq.errors.group:billing,__dlq.errors.delivery.count:1,__dlq.errors.message:Offset rejected by client.	A-3	{"order":"A-3"}
```

The first is a pointer: topic, partition, offset, group, delivery count and reason. The reason is the broker's own sentence. Your exception is not in it, so the consumer still has to log why it rejected the record.

The second has the key and the value, but something is missing. Both originals carried a header, `source:web`, and neither dead letter has it. The KIP says the copy includes the original headers. Version 4.4.0 drops them, so a trace ID or a schema ID kept in a header is gone from the copy. This is [KAFKA-21197](https://issues.apache.org/jira/browse/KAFKA-21197), fixed for 4.4.1, which was not released when I ran this.

Two smaller details:

- The timestamp is the time of the dead letter write, not of the original record.
- The dead letter goes to the source partition number modulo the partition count of the dead letter topic. That is from the 4.4.0 source, and my two-partition source with a one-partition dead letter topic fits it.

## Reject, release and a crashed consumer

A reject is final. One delivery was enough, and the header said `delivery.count:1`.

A release gives the record back for another attempt. The limit is 5 by default. I set `share.delivery.count.limit=3` on the group and released everything:

```text
Offset:6	Delivery:1	A-7	{"order":"A-7","amount":"twelve"}
Offset:6	Delivery:2	A-7	{"order":"A-7","amount":"twelve"}
Offset:6	Delivery:3	A-7	{"order":"A-7","amount":"twelve"}
```

After the third, the dead letter arrived with `delivery.count:3` and the message `Offset delivery count exceeded the threshold.`

A consumer that dies counts too. I killed a consumer three times while it held a record, and each time let the 15 second record lock run out. The third expiry produced the same dead letter with the same message. The header therefore cannot tell you whether the record is bad or the consumer kept crashing. A deployment that restarts in a loop can push healthy records into this topic.

## What is left after source retention

I made a `payments` topic with `retention.ms=60000` and two share groups that rejected the same three records. The group `ledger` kept the default. The group `mailer` copied the record. Then I waited for the broker to delete the source segments, which took about five minutes because that is how often it checks.

![Offsets of the payments topic after retention, earliest equal to latest on both partitions, above a table of two dead letters for the same record: with copying off the key and value are NULL, with copying on they are k1 and the payment P-1](/blog/kafka-dead-letter-queue-share-groups/dead-letter-after-retention.webp)

All six dead letters survived, because the dead letter topics had their own retention of seven days. The three from `ledger` point at offsets that no longer exist. The payment is gone.

Asking for a deleted offset does not fail loudly. I wrote new records to `payments` and asked the console consumer for offset 0 again. It printed nothing until its timeout, with no message that the offset had been deleted.

Copying has a gap as well. The broker reads the original at the moment it writes the dead letter. I deleted a record with `kafka-delete-records.sh` while a consumer was still holding it and then rejected it, with copying on. The dead letter had a `NULL` key and value, the same as a pointer.

## How to replay a dead letter

Kafka has no command that sends a dead letter back. While the original still exists, read it by the partition and offset in the headers and produce it again:

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic orders --partition 0 --offset 1 --max-messages 1 \
  --formatter-property print.headers=true --formatter-property print.key=true \
| kafka-console-producer.sh --bootstrap-server localhost:9092 --topic orders \
  --reader-property parse.headers=true --reader-property parse.key=true
```

The topic afterwards:

```text
Offset:1	source:web	A-2	{"order":"A-2"}
Offset:2	source:web	A-3	{"order":"A-3"}
Offset:3	source:web	A-2	{"order":"A-2"}
```

Offset 3 is the replay, with its header. This is also the better route on 4.4.0 when you do have a copy, because the copy lost its headers. If the original is gone, produce the key and value from the dead letter topic. I did that too, and the replayed record had no headers.

Limits to know before you script this:

- It is a new record at the end of the topic, so order is lost, and every group that reads `orders` gets it, not only `billing`.
- The dead letter stays where it is. Run the replay twice and the record goes twice.
- The console tools treat data as text split by tabs and commas. For Avro, Protobuf or anything binary, write a small consumer and producer that pass bytes through.
- The KIP allows more than one dead letter for the same record in rare cases. Use topic, partition, offset and group to spot a duplicate.

## What I would set

- Turn on `errors.deadletterqueue.copy.record.enable`, unless the payload must not be stored twice. Then give the dead letter topic the same access rules as the source, since it now holds the same data.
- If you keep pointers only, make the source retention longer than the time your team needs to notice and act.
- Set `retention.ms` on the dead letter topic on purpose. The broker default applies otherwise, and mine was seven days.
- Alert on `Failed to write to DLQ` in the broker logs, and on growth of the dead letter topic.
- Log the exception in the consumer together with topic, partition and offset.

I tested one broker with small text records. I did not test failover during a dead letter write, tiered storage, large batches or throughput.

## Where Rahdar stands

[Rahdar](https://github.com/sudoitir/rahdar) is an open-source console for Kafka, RabbitMQ, ActiveMQ Classic and Artemis. Its Dead letters screen lists the topic a share group names, and you can read the records with their headers there. Since release 2026.12.34 it reads `__dlq.errors.topic` as the origin. A re-drive sends the records that carry their key and value back there after a preview, and it never sends the ones that hold only headers. For those, use the commands above. The [Kafka guide](/guide/kafka) says what else it does with topics and groups.

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
