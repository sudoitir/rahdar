---
title: "死信队列：Kafka、RabbitMQ、Artemis 的区别与安全重投"
description: "Kafka、RabbitMQ 和 ActiveMQ Artemis 的死信队列各自怎么工作，以及如何安全地把死信移回去：先预览，小批量，留审计记录。"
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

# Kafka、RabbitMQ 和 ActiveMQ Artemis 的死信队列 {#dead-letter-queues-in-kafka-rabbitmq-and-activemq-artemis}

死信队列保存的是消费者处理不了、或 broker 投递不出去的消息。RabbitMQ 和 ActiveMQ Artemis 把它做进了 broker：由一条规则判定消息何时算“死”，以及它去哪里。Kafka 没有这样的规则，所以 Kafka 的死信队列只是一个 topic，按约定由应用或 connector 往里写。本文接下来讲三个系统各自怎么判定死信，动手之前该查什么，以及怎样把死信移回去而不让事故变得更糟。

如果你在生产环境运行这些 broker，大概遇到过这样的场景：有人交给你一个积压了 40,000 条消息的队列，加一句“重放一下就行”。重放才是危险的那一半，而前一半，也就是弄清消息为什么会在这里，决定了重放能不能成功。

## Kafka 有死信队列吗？ {#does-kafka-have-a-dead-letter-queue}

没有，至少 broker 本身不提供。Kafka 的 topic 是只追加的日志，broker 不会判定某条记录失败，因为它不知道你的消费者拿这条记录做了什么。所以“死信 topic”是由你这一侧写出来的：

- **应用框架。** Spring Kafka 的 `DeadLetterPublishingRecoverer` 会把失败的记录发布到一个 topic，默认名为 `<original>.DLT`，并带上标明原 topic、分区、偏移量和异常的 header。
- **Kafka Connect。** sink connector 设置了 `errors.tolerance=all` 和 `errors.deadletterqueue.topic.name` 后，会把失败的记录写入该 topic。再设置 `errors.deadletterqueue.context.headers.enable=true`，会加上 `__connect.errors.*` header，其中包括 `__connect.errors.topic`。
- **你自己的代码。** 在 catch 块里往 `orders-dlq` 生产一条记录。

由此得到三个结论。名称没有人强制，`orders.DLT`、`orders-dlq` 和 `dlq.orders` 都合法。死信记录就是普通记录，保留策略会像对待其他记录一样删掉它：`retention.ms` 设为七天的死信 topic，七天后这些记录就被删掉了。另外，记录不能单条归还或删除，所以“移回去”永远意味着往原 topic 生产一份副本。

## RabbitMQ 的死信是怎么工作的？ {#how-do-dead-letters-work-in-rabbitmq}

队列可以指定一个死信交换器（dead letter exchange），方式是策略 `dead-letter-exchange`（推荐），或者队列参数 `x-dead-letter-exchange`，还可以再配一个 `x-dead-letter-routing-key`。消息变成死信，有下面几种原因：

| 原因 | 发生的情况 |
| --- | --- |
| `rejected` | 消费者调用 `basic.reject` 或 `basic.nack`，且 requeue 设为 false |
| `expired` | 消息的 TTL 在投递前就用完了 |
| `maxlen` | 设了长度上限的队列，为腾出空间丢弃了最旧的消息 |
| `delivery_limit` | 仲裁队列（quorum queue）达到了投递次数上限 |

交换器会像处理普通发布一样路由这条消息，所以死信队列只是绑定在该交换器上的一个队列。broker 把历史记在 `x-death` header 里：每个队列和原因各占一项，包含 `count`、`reason`、`queue`、`exchange`、`routing-keys` 和 `time`。`x-first-death-queue`、`x-first-death-reason` 和 `x-first-death-exchange` 这几个 header 记录第一次死亡的信息，并且不会再变。

有两个细节容易踩坑。一条消息如果在循环中不断变成死信，却从未被 reject，会被直接丢弃，而不是继续循环。另外，没有配置死信交换器的队列会悄悄丢掉它的死信，这是默认行为。

## ActiveMQ Artemis 的死信是怎么工作的？ {#how-do-dead-letters-work-in-activemq-artemis}

Artemis 把规则放在 `broker.xml` 的 address settings 里，按地址或通配符匹配：

```xml
<address-setting match="orders.#">
  <dead-letter-address>DLQ</dead-letter-address>
  <max-delivery-attempts>5</max-delivery-attempts>
  <redelivery-delay>10000</redelivery-delay>
  <expiry-address>ExpiryQueue</expiry-address>
</address-setting>
```

消息的投递尝试次数超过 `max-delivery-attempts`（默认 10，-1 表示永不放弃）后，会进入死信地址。消息过期则进入过期地址，所以这两类失败落在不同的地方。开启 `auto-create-dead-letter-resources` 后，broker 会自己创建死信队列。被移走的消息保留正文和属性，并多出 `_AMQ_ORIG_ADDRESS` 和 `_AMQ_ORIG_QUEUE`，告诉你它来自哪里。

如果某个 address setting 没有指定死信地址，毒消息（poison message）在最后一次尝试后就会被丢弃。Rahdar 的[配置检查](/zh/guide/setup-review)正是因此把“no dead-letter address (poison messages are dropped)”列为一项发现。

## 移动之前要检查什么 {#what-to-check-before-you-move-anything}

让消息变成死信的故障，通常还在。把消息重放给一个有问题的消费者，只会再产生同样的死信，`x-death` 的计数更高，或者负载翻倍。先过一遍这份清单：

1. **找出原因。** 读取原因（`x-first-death-reason`、异常 header、`_AMQ_ORIG_QUEUE`）。`expired` 和 `rejected` 的修法不同。
2. **修复或确认消费者。** 部署修复，或者确认那条坏输入已经不会再出现。
3. **看真实的消息。** 浏览一些样本，读正文和 header，不要只相信数量。
4. **确定目标。** 是原队列或原 topic，不是猜的。如果 header 里没有来源，就停手。
5. **检查顺序和幂等性。** 重放的消息会排在更新的消息之后到达。重放还可能让工作重复执行，所以消费者必须能容忍。
6. **检查保留策略。** Kafka 的记录按时间删除，拖得太久，证据就没了。
7. **先移动一小批。** 先 10 条，再 100 条，最后是剩下的全部。
8. **记下是谁做的。** 留一条审计记录：什么被移动，从哪里，到哪里。

![从 offset 5 开始的一个 Kafka topic 的消息：读取它的消费组及各自的 lag，每条记录一行，包含键、分区、offset 和 JSON 正文的字段，列表旁边是所打开记录的完整正文。](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/messages-light.webp)

这个页面就是用来在移动之前先浏览的。它按分区和偏移量显示记录，过滤条件作用于记录的 key、header 和正文。注意，它翻的一页是每个分区各自的下一个窗口，不是全局顺序，因为 Kafka 的偏移量只属于自己的分区。

## 如何安全地重新处理死信 {#how-to-reprocess-dead-letters-safely}

每个系统都有原生的移动消息的办法，每种办法也都有一个要小心的地方。

**RabbitMQ。** 用 Shovel，或者写脚本：从死信队列消费，再发布到原交换器。要小心的是：如果在发布被确认之前就先 ack，一次崩溃就会丢消息。应该先用 confirm 发布，再 ack。

**Artemis。** 队列的管理操作 `moveMessages` 会把过滤条件选中的消息移到另一个地址，`retryMessages` 会把死信队列里的所有消息送回原地址。要小心的是：`moveMessages` 的过滤条件为空时会匹配所有消息。先预览数量，再用 `moveMessages` 分批移动。

**Kafka。** 消费死信 topic，按 header 里的来源把每条记录生产回原 topic。要小心的是：源记录仍然留在那里，因为日志无法删除它们。同一次重放跑两遍，记录就会发送两遍。

不管用什么工具，这四条规则都成立：先预览数量和目标，移动一小批，记住是至少一次（at-least-once）投递并让消费者幂等，保留审计记录。

## Rahdar 如何显示和移动死信 {#how-rahdar-shows-and-moves-dead-letters}

[Rahdar](https://github.com/sudoitir/rahdar) 是面向 Kafka、RabbitMQ、ActiveMQ Classic 和 Artemis 的开源（Apache-2.0）控制台。它的 **Dead letters** 页面建立在上面这些规则之上，并且如实说明三个系统之间的差异。

**Artemis。** 页面列出 broker 的 address settings 声明的死信和过期目标。Rahdar 从发现（discovery）填充的缓存里读取它们，所以打开页面不需要读 broker。移动消息走的是[消息转移](/zh/guide/message-transfer)：把消息移动或复制到另一个节点、或另一个已注册集群的队列。你确认之前不会碰任何 broker，预览会说明检查结果：被拒绝、需要你确认，还是无法检查。移动时消息先暂存在源 broker 的一个持久队列里，所以 Rahdar 手里永远不是唯一的副本。中断的运行会显示为 **Interrupted**，消息仍在源 broker 上，并提供 **Resume** 或 **Return to source**。

**Kafka。** 页面列出死信 topic。broker 只有在某个 share group 指明它时才知道哪个是死信 topic，所以运维人员也可以把一个死信 topic 映射到它收集的那些 topic。名称从不靠猜：匹配 `*.dlt`、`*.DLT`、`*-dlq` 或 `dlq.*` 的 topic 只作为建议给出，因为猜错会把记录重投到错误的 topic。重投时，每条记录的来源按顺序取自 `openbroker.origin.topic` header、`kafka_dlt-original-topic`、`__connect.errors.topic`，以及只有一个来源时的映射。找不到来源的记录只会被计数，不会发送。

![orders.dlt topic 的重投预览：9 条记录发往 orders，3 条因无法确定来源而不发送，保留分区，一条需要确认的警告，以及一个按住确认的按钮](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis/dead-letters-light.webp)

这张截图里的预览就是演练（dry run）。它说明：9 条记录（3.6 KB）会回到各自的来源 topic，源 topic 不变、什么都不会删除；3 条记录因为无法确定来源 topic 而留下；两个 topic 都是 3 个分区，所以保留分区。这段范围有一部分以前重投过，所以你必须勾选确认，再按住按钮才能执行。这次运行是复制：每个分区一个游标，只有在目标确认收到一批之后才前进，每批在 500 条记录或 8 MiB 时结束，投递语义是至少一次。崩溃最多留下一批悬而未决，运行结果会报告“up to N possibly duplicated”。对同一段范围重投两次，记录就会发送两次。对于运维人员已建立映射的 topic，Rahdar 会记住每个分区重投到了哪里，范围与之重叠时预览会给出警告。

一句话总结：**移动死信，应该像你手动做那样，但前提是控制台已经把数量、目标，以及它会留下的记录都摆在你面前。** Rahdar 在一个页面上对 Kafka 和 Artemis 做到了这一点。它是开源的，如果它对你有用，欢迎在 [GitHub](https://github.com/sudoitir/rahdar) 上点个 Star，让更多运维人员找到它。

**RabbitMQ。** Rahdar 目前没有针对 RabbitMQ 的 Dead letters 页面，也没有 Transfers。只有系统声明了对应能力，才会列出相应视图，Dashboard 也会这样说明：它的 Dead letters 磁贴会显示“Excludes N clusters whose system keeps no default dead-letter destinations”。对 RabbitMQ，你仍需使用上面提到的管理工具。Rahdar 把这一点明说出来，而不是显示一个空页面，让人误以为没有可找的东西。

每次移动都会写审计记录。跨集群的运行会为每个集群各写一个事件，审计记录里是范围和偏移量，不含 key、value 或 header 的值。

想试一试，[快速开始](/zh/guide/quickstart)用一个 compose 文件就能运行 Rahdar。[消息转移](/zh/guide/message-transfer)、[Kafka](/zh/guide/kafka)、[RabbitMQ](/zh/guide/rabbitmq) 和 [Artemis](/zh/guide/artemis) 指南分别详细介绍了各个系统。

## 常见问题 {#faq}

### 死信队列和重试队列有什么区别？ {#what-is-the-difference-between-a-dead-letter-queue-and-a-retry-queue}

重试队列放的是你打算延迟后再试的消息，死信队列放的是系统自动放弃的消息。在 Artemis 里，`redelivery-delay` 负责重试，超过 `max-delivery-attempts` 之后由死信地址接手。在 RabbitMQ 里，同样的结构是一个带 TTL 的队列，它的死信再回到主交换器。

### Kafka 的死信去了哪里？ {#where-do-kafka-dead-letters-go}

按约定进入一个 topic，由你的应用框架、Kafka Connect 或你自己的代码写入。保留策略对它和对其他 topic 一样生效。

### 进入死信之前应该允许几次投递尝试？ {#how-many-delivery-attempts-should-i-allow-before-dead-lettering}

次数要足够扛过暂时性故障，又要少到毒消息不会堵住队列。常见的做法是 3 到 5 次，每次之间留有延迟。不设上限（Artemis 里是 `-1`）意味着毒消息永远不会离开。

### 移动之后，可以从死信队列里删除消息吗？ {#can-i-delete-a-message-from-a-dead-letter-queue-after-i-move-it}

在 RabbitMQ 和 Artemis 上，移动会把消息从源队列中移除。在 Kafka 上无法删除单条记录，所以重投是复制，原记录还在。对于已建立映射的死信 topic，Rahdar 为每个分区维护一个水位线，以便在同一段范围被重复发送之前提醒你。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是各自所有者的商标。Rahdar 与它们没有隶属关系，也未获其认可。</small>
