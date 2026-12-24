---
title: "Kafka、RabbitMQ、ActiveMQ 对比：什么时候用哪一个"
description: "先看选型表，再看 Kafka 与 RabbitMQ、ActiveMQ 与 Kafka 的区别，Classic 与 Artemis 有何不同，share group 改变了什么，以及同时运行几个系统的代价。"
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

# Kafka、RabbitMQ、ActiveMQ 对比：什么时候用哪一个 {#kafka-vs-rabbitmq-vs-activemq-which-to-use-and-when}

多个应用要读同一批事件，或者以后还要重读，用 Kafka。每条消息是交给一个 worker 的任务，或者需要路由，用 RabbitMQ。应用使用 JMS，或者一个 broker 要同时支持几种协议，用 ActiveMQ Artemis。

| 你需要 | 先考虑 |
| --- | --- |
| 重放、多个互不影响的读者、大流量事件流 | Kafka |
| 工作队列、按 key 或模式路由、单条消息的 TTL 或优先级 | RabbitMQ 或 Artemis |
| Jakarta Messaging（JMS）应用 | Artemis |
| AMQP 1.0、MQTT、STOMP 和 OpenWire 客户端使用同一批地址 | Artemis |
| 在队列 broker 里保存可以重读的日志 | RabbitMQ stream |
| 数据在 Kafka topic 里，但 worker 要逐条确认 | Kafka share group（4.2 及以上） |
| 继续运行现有的 ActiveMQ Classic | 使用仍受支持的 Classic 版本；大改之前先与 Artemis 比较 |

如果有两行都符合你的情况，同时运行两个 broker 很正常。本文最后一部分就讲这种情况。

## Kafka 与 RabbitMQ {#kafka-vs-rabbitmq}

多数情况下，决定选择的是：消息被读取之后会怎样。

| | Kafka | RabbitMQ |
| --- | --- | --- |
| 消息存放在 | topic，分成多个分区 | 队列，由交换器送入 |
| 读取之后 | 记录一直保留，直到保留策略或压缩将其删除 | 确认后消息即被删除 |
| 再来一个应用 | 用自己的消费组读同一个 topic | 需要自己的队列，并且要在消息到达之前绑定好 |
| 重新读取 | 把消费组的 offset 往回移 | 只有 stream 可以 |
| 顺序 | 分区内有序 | 队列内有序，但重新投递或第二个消费者会打乱 |
| 路由 | 生产者选择 topic 和 key | 绑定：direct、topic、fanout、headers |
| 提高并行度 | 增加分区，或使用 share group | 给队列增加消费者 |

**Kafka** 在只追加的日志里给每条记录一个 offset。消费组记住自己读到了哪里，所以十个消费组可以读同一个 topic 而互不影响。

**RabbitMQ** 把发布的位置和读取的位置分开。生产者发给交换器，由绑定决定哪些队列收到消息。队列有经典队列、仲裁队列（用 Raft 复制）和 stream，其中 stream 像日志一样保留消息。

要盯的指标也不同。Kafka 看[消费者 lag](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)，RabbitMQ 看队列深度、未确认消息数和消费者数量。

## 有了 share group，Kafka 就是队列了吗？ {#does-a-kafka-share-group-make-kafka-a-queue}

就分发任务来说，差不多。在消费组里，每个分区只有一个读者，六个分区最多让六个成员有活干。在 share group 里，多个消费者可以读同一个分区，并逐条确认。share group [从 Kafka 4.2 起](https://kafka.apache.org/blog/2026/02/17/apache-kafka-4.2.0-release-announcement/)可用于生产环境，4.4 又增加了[由 broker 写入的死信](/zh/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis#share-groups)。

不变的是：记录不保证严格有序，确认之后也不会被删除，并且没有针对单条消息的路由、优先级或 TTL。

## ActiveMQ 与 Kafka {#activemq-vs-kafka}

先要说清是哪个 ActiveMQ。这个名字下面有两个 broker，代码和配置都是分开的。

| | ActiveMQ Classic | ActiveMQ Artemis | Kafka |
| --- | --- | --- | --- |
| 模型 | JMS 队列和 topic | 地址，下挂 anycast 或 multicast 队列 | 分区日志 |
| 读取之后 | 删除 | 删除 | 保留 |
| JMS | 1.1，以及部分 Jakarta Messaging 3.1 | JMS 2.0 和 Jakarta Messaging | 不支持 |
| 协议 | OpenWire、AMQP 1.0、MQTT、STOMP | Core、OpenWire、AMQP 1.0、MQTT、STOMP | Kafka 自己的协议 |
| 高可用 | 两个 broker 共用一个存储，谁持有锁谁提供服务 | 一主一备，共享存储或复制 | 每个分区有多个副本 |

应用已经在用 JMS，需要 selector 或跨队列事务，而且没人需要把同一条消息读两遍，就选 ActiveMQ。需要重读，就选 Kafka。

在两个 ActiveMQ 之间，新环境通常从 Artemis 开始。Classic 仍在发布新版本；Artemis 接受 OpenWire 客户端，所以可以一个应用一个应用地迁移。

## 高可用 {#high-availability}

| | Kafka | RabbitMQ | Artemis |
| --- | --- | --- | --- |
| 复制的对象 | 分区：一个 leader 和若干 follower | 仲裁队列或 stream：Raft 成员 | journal：复制，或放在共享存储上 |
| 保护写入的设置 | `acks=all` 加 [`min.insync.replicas`](/zh/blog/2026-12-kafka-durability-acks-min-insync-replicas) | 仲裁队列加发布确认 | 持久消息，阻塞发送 |
| 要盯的故障 | 同步副本变少 | 内存或磁盘告警，失去多数派 | [一对 broker 同时 live](/zh/blog/2026-12-artemis-high-availability-live-backup-split-brain) |

其中有一点常让人意外：RabbitMQ 只要有一个节点触发内存或磁盘告警，整个集群的发布者都会被阻塞。

## 如何管理它们 {#how-you-manage-each-one}

| | Kafka | RabbitMQ | Artemis 和 Classic |
| --- | --- | --- | --- |
| 接口 | Admin API，走 Kafka 协议 | Management HTTP API | 基于 HTTP 的 Jolokia |
| 术语 | topic、分区、消费组、offset | 交换器、绑定、队列、虚拟主机 | 地址和队列；队列、topic 和订阅 |
| 重新处理 | 移动消费组的 offset | 从死信队列移回 | 重试或移动消息 |
| 配置 | topic 配置、ACL | 策略，每个虚拟主机的权限 | `broker.xml`；`activemq.xml` |

## 同时运行两三个 {#running-two-or-three-of-them}

这很少是一次决定的结果。数据团队引入了 Kafka，某个产品的 JMS 应用背后早就有一个 broker，供应商又要求用 RabbitMQ。代价在值班时才显出来：

- “队列积压了”，在一个系统里指 lag，在另一个系统里指队列深度。
- 跨系统的故障，第一步是找对控制台和账号。
- ISR 收缩、内存告警、一对 broker 脑裂，同样紧急，却要到不同的地方去看。

有个办法很管用：写下三个对所有系统都适用的问题，以及各自去哪里找答案。哪个集群不健康？积压在哪里？最近改了什么？

## 用一个控制台管理它们 {#one-console-for-all-of-them}

我们为这种情况开发了 [Rahdar](/zh/guide/)，一个支持 Kafka、RabbitMQ、ActiveMQ Classic 和 Artemis 的开源控制台。它的 Dashboard 给每个集群一行：流入多少，等待多少，流出多少。

![仪表盘：节点 artemis-b2 已有 7 分钟没有应答，ledger.postings 中有 61,218 条消息在等待，每秒增加 143 条；Artemis、Kafka、RabbitMQ 与 ActiveMQ Classic 上的四个集群各自显示流入、等待与流出的消息。](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/dashboard-light.webp)

不精确的数字都有标记：≥ 表示至少，≈ 表示估算。读不到的数字会直接说明，绝不显示为 0。

订阅、目的地、指标、告警和[配置检查](/zh/guide/setup-review)对四种系统都可用。其余功能取决于 broker 本身的能力：

| | Kafka | RabbitMQ | Artemis | Classic |
| --- | --- | --- | --- | --- |
| 浏览消息 | topic | stream | 队列 | 队列，显示一个窗口 |
| [消息搜索](/zh/guide/message-search) | topic | stream，以及开启捕获的队列 | 队列 | 队列 |
| 消息捕获 | 否 | 是 | 是 | 是，需开启队列镜像 |
| [消息转移](/zh/guide/message-transfer) | 否 | 否 | 是 | 是，从 Classic 转出 |
| 重置 offset、事务 | 是 | 否 | 否 | 否 |
| broker 配置 | 否 | 否 | 是 | 否 |

具体条件见[支持的版本](/zh/guide/supported-versions)。RabbitMQ 的经典队列和仲裁队列无法浏览，因为 RabbitMQ 只会把其中的消息交给消费者。

![Rahdar 中 RabbitMQ 集群的拓扑：各节点及其告警和分区，以及通向其他 broker 的 shovel 和 federation link](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/rabbitmq-topology-light.webp)

Rahdar 管理你已经在运行的 broker，不负责安装。它需要 PostgreSQL，支持 Kafka 2.1、RabbitMQ 3.13、Classic 5.18 和 Artemis 2.33.0 及以上版本。如果你只运行一种系统，[别的控制台可能更合适](/zh/guide/compare)。想用示例 broker 试一试，见[快速开始](/zh/guide/quickstart)。

## 常见问题 {#faq}

### Kafka 是消息队列吗？ {#is-kafka-a-message-queue}

不是，它是日志。消费组分摊分区，share group 分摊记录，两者都能完成队列的工作，但记录会留在 topic 里，直到保留策略将其删除。

### Kafka 能取代 RabbitMQ 或 Artemis 吗？ {#can-kafka-replace-rabbitmq-or-artemis}

用于事件和简单的任务分发，往往可以。如果你依赖路由、优先级、selector 或单条消息的 TTL，就得自己实现。

### RabbitMQ 和 ActiveMQ Artemis 有什么区别？ {#what-is-the-difference-between-rabbitmq-and-activemq-artemis}

两者都在确认后删除消息。RabbitMQ 通过交换器和绑定来路由。Artemis 从地址投递：anycast 只给一个消费者，multicast 给每个订阅者；它还实现了 JMS。

### ActiveMQ 和 Artemis 是同一个东西吗？ {#is-activemq-the-same-as-artemis}

不是。单说“ActiveMQ”，通常指较早的 Classic。Artemis 是另一套代码，有自己的配置文件，Classic 的 `activemq.xml` 不能直接用在它上面。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是各自所有者的商标。Rahdar 与它们没有隶属关系，也未获其认可。</small>
