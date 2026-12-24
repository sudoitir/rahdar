---
title: "死信队列：Kafka、RabbitMQ、Artemis 有什么不同"
description: "什么是死信队列，Kafka、RabbitMQ 和 Artemis 各由谁判定死信，没有配置时会发生什么，以及怎样安全地重放。附对比表和在真实 broker 上测试过的命令。"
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

# 死信队列：Kafka、RabbitMQ、Artemis 有什么不同 {#dead-letter-queue-how-kafka-rabbitmq-and-artemis-differ}

死信队列（DLQ）存放无法处理或无法投递的消息，让它们不再堵住后面的消息，也让人有机会去查看。这个概念到处都一样，不同的是由谁判定一条消息已经“死了”，以及没人配置去处时会发生什么。

| | Kafka 消费组 | Kafka share group（4.4） | RabbitMQ | ActiveMQ Artemis |
| --- | --- | --- | --- | --- |
| 由谁判定 | 你的应用或框架 | broker | broker | broker |
| 默认投递次数 | 取决于你的代码 | 5 | 仲裁队列：4.0 起最多重投 20 次。经典队列：不限 | 10 |
| 没有配置 DLQ | 你的代码跳过记录，或者停下 | 记录被归档，不再投递 | 消息被丢弃 | 消息被丢弃 |
| 来源写在哪里 | 由写入它的框架放进 header | `__dlq.errors.*` header | `x-death` 和 `x-first-death-*` header | `_AMQ_ORIG_ADDRESS`、`_AMQ_ORIG_QUEUE` |
| 如何重放 | 往原 topic 生产一份副本 | 往原 topic 生产一份副本 | Shovel，或者消费后再发布 | `retryMessages`、`moveMessages` |

四列里有三列，漏掉一项配置就会丢消息，而应用不会看到任何错误。最好在出事之前就检查。

ActiveMQ Classic 是另一个 broker，规则也不同：重投六次之后，持久消息会进入一个共享队列 `ActiveMQ.DLQ`，不需要任何配置。这样做[也有代价](/zh/blog/2026-12-activemq-classic-dashboard)。

## Kafka 有死信队列吗？ {#does-kafka-have-a-dead-letter-queue}

消费组没有。share group 从 Kafka 4.4 起有。Connect 和 Streams 各有自己的机制。

### 消费组 {#consumer-groups}

broker 只保存日志和每个消费组的 offset，并不知道你的代码处理某条记录时失败了。所以死信 topic 要由你这一侧来写。Spring Kafka 的 `DeadLetterPublishingRecoverer` 默认把失败的记录发到 `<topic>-dlt`（旧版本是 `<topic>.DLT`），header 里带着原 topic、分区、offset 和异常。不用框架的话，就是在 catch 块里往 `orders-dlq` 生产一条记录。

名称没有统一规定，同一个集群里可能同时有 `orders.DLT`、`orders-dlq` 和 `dlq.orders`。

### Connect 和 Streams {#connect-and-streams}

Kafka Connect 的 sink connector 设置 `errors.tolerance=all` 和 `errors.deadletterqueue.topic.name` 后，会把处理不了的记录写进这个 topic。记得同时设置 `errors.deadletterqueue.context.headers.enable=true`，否则记录里没有 `__connect.errors.topic` 等说明来源的 header。

Kafka Streams 从 4.2 起，[异常处理器支持死信](https://kafka.apache.org/blog/2026/02/17/apache-kafka-4.2.0-release-announcement/)，配置项是 `errors.dead.letter.queue.topic.name`。

### share group {#share-groups}

share group 逐条确认记录，所以 broker 知道每条记录投递过几次。从 [Kafka 4.4](https://kafka.apache.org/blog/2026/10/22/apache-kafka-4.4.0-release-announcement/) 起，被消费者 reject 的记录，或者投递次数超过 `share.delivery.count.limit`（默认 5）的记录，可以由 broker 自己写入死信 topic：

~~~bash
kafka-features.sh --bootstrap-server localhost:9092 upgrade --feature share.version=2

kafka-topics.sh --bootstrap-server localhost:9092 --create \
  --topic dlq.shipping --partitions 1 \
  --config errors.deadletterqueue.group.enable=true

kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type groups --entity-name shipping \
  --add-config errors.deadletterqueue.topic.name=dlq.shipping
~~~

topic 必须明确允许这样使用，名称也必须以 `dlq.` 开头，除非集群配置 `errors.deadletterqueue.topic.name.prefix` 另有规定。

我们用这套配置在 `apache/kafka:4.4.0` 上 reject 了五条记录。控制台消费者依次打印出 header、key 和 value：

~~~text
__dlq.errors.topic:orders,__dlq.errors.partition:0,__dlq.errors.offset:0,__dlq.errors.group:shipping,__dlq.errors.delivery.count:1,__dlq.errors.message:Offset rejected by client.  null  null
~~~

key 和 value 都是 `null`。默认情况下，broker 只写下记录原来的位置，不写记录本身。如果保留策略先删掉了原记录，内容就没了。要连记录一起复制，就在 group 上设置 `errors.deadletterqueue.copy.record.enable=true`，并给这个 topic 与原 topic 同样的保护，因为它现在存着同样的数据。

[KIP-1191](https://cwiki.apache.org/confluence/display/KAFKA/KIP-1191%3A+Dead-letter+queues+for+share+groups) 还写明了一个限制：如果 broker 写不进死信 topic，而且重试也解决不了，它会记一条错误日志，然后照样归档这条记录。

不管由谁写入，死信 topic 都是普通 topic，保留策略照样会删除其中的记录。`retention.ms` 设为七天，你就只有七天时间做决定。

## RabbitMQ 的死信是怎么工作的？ {#how-do-dead-letters-work-in-rabbitmq}

队列通过策略（`dead-letter-exchange`，RabbitMQ 推荐的方式）或参数 `x-dead-letter-exchange` 指定一个死信交换器。消息因为以下四种原因之一被送过去：

| 原因 | 什么时候发生 |
| --- | --- |
| `rejected` | 消费者调用 `basic.reject` 或 `basic.nack`，requeue 为 false |
| `expired` | 消息的 TTL 到期 |
| `maxlen` | 队列达到长度上限 |
| `delivery_limit` | 仲裁队列投递它的次数过多 |

交换器像处理普通发布一样路由这条消息，所以死信队列就是绑定在这个交换器上的一个队列。如果交换器不存在，或者没有匹配的绑定，消息就丢了。历史记录在 `x-death` 里，每个队列加原因占一项，最新的在前。`x-first-death-queue` 和 `x-first-death-reason` 保留第一次的信息。

**你没设投递上限，它也照样生效。** 从 RabbitMQ 4.0 起，[仲裁队列的上限是 20](https://www.rabbitmq.com/docs/quorum-queues)。我们在 4.4.0 上往一个没有死信交换器的仲裁队列里放了一条消息，反复 reject 并让它重新入队。它一共来了 21 次，之后队列就空了，哪里都没有留下记录。

**`basic.nack` 不再计数。** 从 4.3 起，用 `basic.nack` 重新入队不计入上限，用 `basic.reject` 才计入。消费者如果对毒消息一直 nack，就可能永远收到它。

**死信转发本身也可能丢消息。** 默认情况下，broker 重新发布时不等确认，死信队列那一刻不可用，消息就到不了。仲裁队列为此提供了[至少一次的策略](https://www.rabbitmq.com/docs/quorum-queues#dead-lettering)。

## ActiveMQ Artemis 的死信是怎么工作的？ {#how-do-dead-letters-work-in-activemq-artemis}

规则写在 `broker.xml` 的 address settings 里，按地址或通配符匹配：

```xml
<address-setting match="orders.#">
  <dead-letter-address>DLQ</dead-letter-address>
  <max-delivery-attempts>5</max-delivery-attempts>
  <redelivery-delay>10000</redelivery-delay>
  <expiry-address>ExpiryQueue</expiry-address>
</address-setting>
```

投递失败 `max-delivery-attempts` 次之后（默认 10，`-1` 表示不限），消息进入死信地址。过期的消息进入过期地址，两类失败不会混在一起。消息保留正文和属性，并多出 `_AMQ_ORIG_ADDRESS` 和 `_AMQ_ORIG_QUEUE`。

没有配置 `dead-letter-address` 的地址，会在最后一次尝试后丢弃消息。配置了死信地址、但上面没有绑定队列，消息同样无处可存。`auto-create-dead-letter-resources` 可以让 broker 自动创建这个队列，默认关闭。

## 移动之前要检查什么 {#what-to-check-before-you-move-anything}

让消息变成死信的那个问题，多半还在。把消息重放给有问题的消费者，同一批消息还会回来，只是次数更高。

1. **找到原因。** `expired` 和 `rejected` 的解决办法不一样。
2. **先修好消费者**，或者确认坏数据已经不再进来。
3. **读几条真实的消息**，正文和 header 都看。光看数量看不出原因。
4. **从 header 里确定目标。** 如果没有来源信息，先停下来查清楚。
5. **做好乱序和重复的准备。** 重放的消息会排在更新的消息之后；重放中途崩溃，有些消息可能发送两次。消费者必须两种情况都能承受。
6. **Kafka 要看保留时间。** 你还在考虑的时候，证据可能已经被删了。
7. **先移动十条，看看结果，再移动其余的。**
8. **记下谁把什么从哪里移到了哪里。**

![从 offset 5 开始的一个 Kafka topic 的消息：读取它的消费组及各自的 lag，每条记录一行，包含键、分区、offset 和 JSON 正文的字段，列表旁边是所打开记录的完整正文。](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/messages-light.webp)

## 如何安全地重新处理死信 {#how-to-reprocess-dead-letters-safely}

### RabbitMQ：用 Shovel 移动限定的一批 {#rabbitmq-shovel-a-bounded-batch}

Shovel 插件把消息从一个队列移到另一个队列。`ack-mode` 设为 `on-confirm` 时，它等目标确认之后才 ack 源消息，所以崩溃可能造成重复，但不会丢失。`src-delete-after` 让它在移动指定条数之后停下：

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

我们在 RabbitMQ 4.4.0 上执行了这条命令，`orders.dlq` 里有 25 条消息。移走了 10 条，留下 15 条，Shovel 随后自动删除。剩下的可以用 `"src-delete-after": "queue-length"`，它会移动 Shovel 启动时队列里已有的消息。不设 `src-delete-after`，Shovel 会一直运行，把每条新死信都送回刚刚拒绝它的消费者。

### Artemis：重试或移动 {#artemis-retry-or-move}

在死信队列上调用 `retryMessages`，会把所有消息送回原来的地方。`moveMessages` 接受一个过滤条件和一个目标。过滤条件为空时会匹配全部消息，所以先数一下。

### Kafka：生产一份副本 {#kafka-produce-a-copy}

读取死信 topic，按 header 里的来源把每条记录生产回原 topic。死信本身留在原处，因为日志无法删除单条记录。同一次重放执行两遍，记录就会发送两遍，所以要记下处理到了哪个 offset。

## Rahdar 如何显示和移动死信 {#how-rahdar-shows-and-moves-dead-letters}

[Rahdar](https://github.com/sudoitir/rahdar) 是我们开发的开源控制台，支持 Kafka、RabbitMQ、ActiveMQ Classic 和 Artemis。

**Kafka。** Dead letters 页面列出 share group 指定的 topic、你映射过的 topic，以及名称符合常见规则的 topic，例如 `orders.dlq` 或 `orders-dlt`。只凭名称找到的 topic 会标为 **Matched by name**，直到记录的 header 证实为止。重投预览会说明多少条记录发往哪个 topic，多少条因为来源不明而留下。如果来源只是从 topic 名称推断的，必须先确认才能发送。

![orders.dlt topic 的重投预览：9 条记录发往 orders，3 条因无法确定来源而不发送，保留分区，一条需要确认的警告，以及一个按住确认的按钮](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/dead-letters-light.webp)

图中有 9 条记录回到 `orders`，3 条留下。这个范围有一部分以前发送过，所以还要勾选那条警告。重投是复制，投递语义为至少一次：崩溃之后最多有一批（500 条记录或 8 MiB）状态不明，运行结果会说明是多少条。

它读取 Spring Kafka 和 Kafka Connect 写入的 header，从 2026.12.34 版本起也读取 share group 的 `__dlq.errors.topic`。如果 group 没有复制记录内容，死信就只有 header，这样的记录会在预览中计数，但不会发送。

**Artemis 和 ActiveMQ Classic。** Dead letters 列出 broker 自己的死信队列。预览之后，可以把消息移到另一个队列，或者[移到另一个集群](/zh/guide/message-transfer)。

**RabbitMQ。** 没有 Dead letters 页面，因为 RabbitMQ 配置的是交换器，不是队列。请用上面的 Shovel。[捕获](/zh/guide/message-search#capture-per-system)可以记录到达队列的消息，而不从队列里消费。

每次移动都有审计记录，只写范围和数量，不写消息内容。[快速开始](/zh/guide/quickstart)会连同示例 broker 一起启动 Rahdar。

## 常见问题 {#faq}

### 死信队列和重试队列有什么区别？ {#what-is-the-difference-between-a-dead-letter-queue-and-a-retry-queue}

重试队列里的消息过一段时间会再试。死信队列里的消息，在有人做出决定之前不会再试。Artemis 用 `redelivery-delay` 和死信地址分别实现这两件事。RabbitMQ 的仲裁队列内置了延迟重试；更早的做法是用一个带 TTL 的队列，到期后把消息作为死信送回最初的交换器。

### Kafka 的死信去了哪里？ {#where-do-kafka-dead-letters-go}

去了一个普通 topic。消费组的死信由应用或框架写入，Connect 和 Streams 写入配置的 topic，Kafka 4.4 的 share group 则由 broker 写入 group 配置里指定的 topic。

### 进入死信之前应该允许几次投递？ {#how-many-delivery-attempts-should-i-allow-before-dead-lettering}

要足够撑过消费者所依赖服务的短暂故障。没有延迟的重试几毫秒就用完了，所以延迟比次数更重要。通常可以从 3 到 5 次、每次间隔几秒开始。

### 移动之后，可以从死信队列里删除消息吗？ {#can-i-delete-a-message-from-a-dead-letter-queue-after-i-move-it}

在 RabbitMQ 和 Artemis 上，移动本身就把消息移走了。Kafka 不能删除单条记录，它会留到保留策略删除它，或者你删除某个 offset 之前的全部记录。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是各自所有者的商标。Rahdar 与它们没有隶属关系，也未获其认可。</small>
