---
title: "Kafka 4.4 共享组死信队列实测：配置、丢失场景与重放"
description: "Kafka 4.4 的 broker 可以为共享组（share group）自己写死信。本文实测如何开启、写出的记录长什么样、哪四种配置错误会丢死信，以及源 topic 过期后还剩什么。"
date: 2026-12-29
author: Mahdi Amirabdollahi
tags:
  - dead-letter-queue
  - kafka
  - share-groups
  - operations
image: /blog/kafka-dead-letter-queue-share-groups/dead-letter-after-retention.webp
---

# Kafka 4.4 共享组（share group）死信队列实测 {#kafka-4-4-dead-letter-queue-for-share-groups-tested}

Kafka 4.4 的 broker 可以自己写死信了。共享组里的消费者拒绝（reject）一条记录，或者这条记录用完了投递次数，broker 就会往你指定的 topic 写一条记录。默认情况下，这条记录没有 key 也没有 value，只有几个指向原始记录的 header。如果原 topic 已经把那条消息删掉，你手里就只剩这个指针。

2026 年 12 月 24 日，我在单个 `apache/kafka:4.4.0` broker 上做了测试。下面的命令都是实际执行过的，输出只做了删减。

## 这个功能覆盖什么 {#what-the-feature-covers}

它只覆盖共享组，也就是用起来像队列的那种消费组：broker 逐条分发记录，并逐条跟踪确认。普通消费者组仍然没有 broker 层面的死信队列，失败的记录去哪里，由你的框架、connector 或代码决定。这部分见 [Kafka、RabbitMQ 和 Artemis 的死信队列](/zh/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis)。

设计文档是 [KIP-1191](https://cwiki.apache.org/confluence/display/KAFKA/KIP-1191%3A+Dead-letter+queues+for+share+groups)，相关开关见 [4.4 升级说明](https://kafka.apache.org/44/getting-started/upgrade/)。

## 如何开启 {#how-to-turn-it-on}

这个功能要求 `share.version` 为 2。新建的 4.4.0 集群已经是 2：

```bash
kafka-features.sh --bootstrap-server localhost:9092 describe | grep share.version
```

```text
Feature: share.version  SupportedMinVersion: 0  SupportedMaxVersion: 2  FinalizedVersionLevel: 2  Epoch: 33
```

从旧版本升级上来的集群可能还停在 1，因为换了新的程序包并不会自动提升 feature 级别。用下面的命令提升：

```bash
kafka-features.sh --bootstrap-server localhost:9092 upgrade --feature share.version=2
```

然后需要一个允许用作死信的 topic，并在组上指定它：

```bash
kafka-topics.sh --bootstrap-server localhost:9092 --create --topic dlq.billing \
  --config errors.deadletterqueue.group.enable=true

kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type groups --entity-name billing \
  --add-config share.auto.offset.reset=earliest,errors.deadletterqueue.topic.name=dlq.billing
```

topic 名必须以 `dlq.` 开头，除非你改了集群配置 `errors.deadletterqueue.topic.name.prefix`。`share.auto.offset.reset` 只是为了让新建的测试组从头开始读，它的默认值是 `latest`。

也可以让 broker 自动创建这个 topic：在集群上设置 `errors.deadletterqueue.auto.create.topics.enable=true`。它默认关闭，与 `auto.create.topics.enable` 互不相关。打开之后，broker 创建出来的 topic 已经带有所需的配置。

## 四种会丢死信的配置错误 {#four-mistakes-that-lose-the-dead-letter}

我试过的每一种错误配置，`kafka-configs.sh` 都照单全收，回答“Completed updating config for group billing”。直到有记录被拒绝、死信 topic 里却什么都没有，问题才会暴露。

| 错误 | 拒绝记录后的结果 |
| --- | --- |
| topic 不存在 | 没有死信，broker 日志里有一条错误 |
| topic 没有设置 `errors.deadletterqueue.group.enable=true` | 没有死信，broker 日志里有一条错误 |
| 名称不以规定前缀开头 | 没有死信，broker 日志里有一条错误 |
| `share.version` 为 1 | 没有死信，也没有相关错误 |

前三种情况，日志会写明原因：

```text
ERROR Failed to write to DLQ, proceeding to ARCHIVED regardless. (kafka.server.share.SharePartition)
org.apache.kafka.common.config.ConfigException: DLQ topic does not exist and auto create is disabled on cluster for share group: billing, topic: dlq.missing.
```

关键在 regardless 这个词：不管写没写成，组都会越过这条记录，不再投递。控制台消费者也没有显示任何错误。原始记录在过期之前还留在源 topic 里，但没有任何地方告诉你该去找哪个偏移量。

指标里同样看不出来。在 topic 不存在的情况下拒绝记录后，JMX 里没有出现这个组的任何 `DeadLetterQueue` 指标，连 `DeadLetterQueueFailedProduceRequestsPerSec` 也没有。成功写入两条之后，`DeadLetterQueueRecordCount` 为 2。所以，告警要设在这行日志上；每次改动配置后，也要拒绝一条测试记录，确认死信真的到了。

## broker 写了什么 {#what-the-broker-writes}

我先用默认配置拒绝一条记录，然后打开复制，再拒绝一条：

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

得到两条死信，依次是 header、key 和 value：

```text
__dlq.errors.topic:orders,__dlq.errors.partition:0,__dlq.errors.offset:1,__dlq.errors.group:billing,__dlq.errors.delivery.count:1,__dlq.errors.message:Offset rejected by client.	NULL	NULL
__dlq.errors.topic:orders,__dlq.errors.partition:0,__dlq.errors.offset:2,__dlq.errors.group:billing,__dlq.errors.delivery.count:1,__dlq.errors.message:Offset rejected by client.	A-3	{"order":"A-3"}
```

第一条只是指针：topic、分区、偏移量、组、投递次数和原因。原因是 broker 自己的固定说法，不包含你的异常，所以消费者仍然要自己记录为什么拒绝。

第二条有 key 和 value，但少了一样东西。两条原始记录都带有 header `source:web`，两条死信里都没有。KIP 写明复制的内容包括原始 header，而 4.4.0 把它们丢掉了。如果你把 trace ID 或 schema ID 放在 header 里，副本中就找不到。这个问题是 [KAFKA-21197](https://issues.apache.org/jira/browse/KAFKA-21197)，已在 4.4.1 中修复，但我测试时 4.4.1 还没有发布。

还有两个细节：

- 时间戳是写入死信的时间，不是原始记录的时间。
- 目标分区等于源分区号对死信 topic 分区数取模。这一点来自 4.4.0 的源码；我的测试中源 topic 有两个分区、死信 topic 有一个分区，结果与之相符。

## 拒绝、释放与消费者崩溃 {#reject-release-and-a-crashed-consumer}

拒绝就是终点。只投递一次就进了死信，header 里是 `delivery.count:1`。

释放（release）会把记录还回去，等待再次投递，默认上限是 5 次。我在组上设置 `share.delivery.count.limit=3`，然后每次都释放：

```text
Offset:6	Delivery:1	A-7	{"order":"A-7","amount":"twelve"}
Offset:6	Delivery:2	A-7	{"order":"A-7","amount":"twelve"}
Offset:6	Delivery:3	A-7	{"order":"A-7","amount":"twelve"}
```

第三次之后死信到达，带有 `delivery.count:3` 和消息 `Offset delivery count exceeded the threshold.`

消费者崩溃也算一次投递。我在消费者持有记录时把它杀掉，共三次，每次都等 15 秒的记录锁到期。第三次到期后，得到同样的死信和同样的消息。因此，仅凭 header 分不清是记录有问题，还是消费者一直在崩溃。一个反复重启的部署，也会把正常的记录推进死信 topic。

## 源 topic 过期后还剩什么 {#what-is-left-after-source-retention}

我建了一个 `retention.ms=60000` 的 topic `payments`，并让两个共享组拒绝同样的三条记录。`ledger` 用默认配置，`mailer` 打开复制。然后等 broker 删除源 topic 的日志段，大约用了五分钟，因为它每五分钟才检查一次。

![payments topic 过期后的偏移量，两个分区的 earliest 都等于 latest；下面的表格是同一条记录的两条死信：不复制时 key 和 value 为 NULL，复制时为 k1 和付款 P-1](/blog/kafka-dead-letter-queue-share-groups/dead-letter-after-retention.webp)

六条死信都还在，因为死信 topic 有自己的七天保留期。但 `ledger` 的三条指向的偏移量已经不存在，那几笔付款的内容也就没了。

读取已删除的偏移量，也不会明确报错。我往 `payments` 写入新记录后，再让控制台消费者读偏移量 0，它直到超时都没有输出，也没有提示该偏移量已被删除。

打开复制也有漏洞。broker 是在写死信的那一刻才去读原始记录的。我在消费者还持有记录时，用 `kafka-delete-records.sh` 把它删掉，然后再拒绝。虽然打开了复制，死信的 key 和 value 仍然是 `NULL`，和只有指针时一样。

## 如何重放死信 {#how-to-replay-a-dead-letter}

Kafka 没有把死信送回去的命令。只要原始记录还在，就按 header 里的分区和偏移量读出来，再生产一次：

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic orders --partition 0 --offset 1 --max-messages 1 \
  --formatter-property print.headers=true --formatter-property print.key=true \
| kafka-console-producer.sh --bootstrap-server localhost:9092 --topic orders \
  --reader-property parse.headers=true --reader-property parse.key=true
```

执行之后的 topic：

```text
Offset:1	source:web	A-2	{"order":"A-2"}
Offset:2	source:web	A-3	{"order":"A-3"}
Offset:3	source:web	A-2	{"order":"A-2"}
```

偏移量 3 就是重放的记录，header 也在。在 4.4.0 上，即使你有副本，也应优先用这个办法，因为副本丢了 header。如果原始记录已经没了，就用死信 topic 里的 key 和 value 重新生产。这种方式我也试过，重放出来的记录没有 header。

写脚本之前要知道这些限制：

- 重放的是 topic 末尾的一条新记录，原来的顺序没有了，而且所有读取 `orders` 的组都会收到它，不只是 `billing`。
- 死信仍然留在原处。重放两遍，记录就会发送两遍。
- 控制台工具把数据当作文本，用制表符和逗号分隔。Avro、Protobuf 或其他二进制数据，请写一个原样传递字节的小程序。
- KIP 允许在少数情况下为同一条记录写出多条死信。可以用 topic、分区、偏移量和组来识别重复。

## 我会怎么配置 {#what-i-would-set}

- 打开 `errors.deadletterqueue.copy.record.enable`，除非消息内容不允许存两份。打开后，死信 topic 的访问权限要和源 topic 一样严格，因为里面是同样的数据。
- 如果只保留指针，源 topic 的保留时间要长于团队发现并处理问题所需的时间。
- 为死信 topic 明确设置 `retention.ms`，否则会用 broker 的默认值，在我的测试里是七天。
- 对 broker 日志中的 `Failed to write to DLQ` 和死信 topic 的增长设置告警。
- 在消费者里记录异常，并带上 topic、分区和偏移量。

我只测试了一个 broker 和小的文本记录，没有测试写死信期间的故障切换、分层存储、大批次和吞吐量。

## Rahdar 目前的情况 {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) 是面向 Kafka、RabbitMQ、ActiveMQ Classic 和 Artemis 的开源控制台。它的 Dead letters 页面会列出共享组指定的死信 topic，你可以在那里查看记录和 header。从 2026.12.34 版本起，它会把 `__dlq.errors.topic` 当作来源读取。带有 key 和 value 的记录可以在预览后重投回原 topic，只有 header 的记录则不会发送，请用上面的命令处理。它对 topic 和消费组还能做什么，见 [Kafka 指南](/zh/guide/kafka)。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是各自所有者的商标。Rahdar 与它们没有隶属关系，也未获其认可。</small>
