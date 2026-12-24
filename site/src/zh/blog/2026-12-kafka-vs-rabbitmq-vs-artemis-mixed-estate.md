---
title: "Kafka、RabbitMQ 与 ActiveMQ Artemis 对比：该选哪一个"
description: "对比 Kafka、RabbitMQ 和 ActiveMQ Artemis 的数据模型、投递语义、消息保留、高可用与管理方式，说明各自适用场景，以及同时运维多个消息系统要付出什么代价。"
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

# Kafka、RabbitMQ 与 ActiveMQ Artemis 对比：该选哪一个 {#kafka-vs-rabbitmq-vs-activemq-artemis-when-to-use-which}

Kafka 保存一份有序日志，多个读者都可以回放。RabbitMQ 让消息经过 exchange 路由进队列，消费者一确认（ack），消息就被删除。ActiveMQ Artemis 把消息发到地址（address）上，由地址的路由类型决定是一个消费者收到，还是每个订阅者都收到一份。需要回放和高吞吐的数据流，选 Kafka；需要工作队列和灵活路由，选 RabbitMQ 或 Artemis；业务做大之后，同时运维其中几个也很常见。本文从运维者的角度比较三者的差异，再讲同时跑两三个系统要付出什么代价。

脱离具体场景，三者谈不上谁更好。它们围绕不同的问题设计，下面所有差异都由此而来。

## 数据模型有什么不同 {#how-the-data-models-differ}

**Kafka** 把记录存在 topic 里。一个 topic 分成多个分区（partition），每个分区是一份只追加的日志。每条记录有一个偏移量（offset），顺序只在单个分区内保证。读取不会取走记录：消费者组为每个分区记录一个已提交的偏移量，并不断向前推进。

**RabbitMQ** 把生产者发布的位置和消费者读取的位置分开。生产者发布到 exchange（direct、fanout、topic 或 headers），binding 把消息路由到一个或多个队列，消费者从队列读取。队列有三种：classic、quorum（基于 Raft 复制）和 stream（只追加的日志，可以从某个偏移量开始读）。

**Artemis** 发布到地址。队列绑定在地址上，地址有路由类型。`anycast` 下，消息进入一个队列，只有一个消费者收到，也就是工作队列。`multicast` 下，每个绑定的队列都会得到一份副本，也就是发布订阅。一个 broker 可以在同一批地址上同时支持多种协议：Core、AMQP、MQTT、STOMP 和 OpenWire。

## 投递、顺序与消息保留 {#delivery-ordering-and-retention}

日常使用中最大的差别，是消费者处理完消息之后会发生什么。

- **Kafka 按策略保留。** 记录会一直保留，直到 `retention.ms` 或 `retention.bytes` 清理旧的 segment，或者 compaction 只保留每个 key 的最新记录。新的消费者组可以从头读取 topic，运维人员也可以把消费者组的偏移量往回拨，重新处理。
- **RabbitMQ 和 Artemis 在确认后删除。** 消费者 ack 之后，消息就离开队列。没有 ack 的消息会重新投递，所以两者默认都是至少一次（at-least-once）投递。失败次数过多的消息会进入死信目的地。RabbitMQ 一侧的例外是 stream，它像日志一样保留消息。

顺序由模型决定。Kafka 按分区排序，所以生产者选什么 key，就决定哪些消息保持有序。队列在单个队列内保证顺序，但重新投递和多个竞争消费者可能打乱应用看到的顺序。Artemis 提供消息组（message group），可以把相关消息固定给同一个消费者。

吞吐也是同样的道理。顺序日志靠增加分区和消费者来扩展；队列 broker 则要为每条消息花力气维护状态：路由、确认、重新投递、优先级和 selector。

## 消费模型 {#the-consumer-model}

Kafka 消费者主动拉取。组内每个分区只由一个成员读取，所以并行度受分区数限制，成员变化会触发 rebalance。你要盯的信号是 consumer lag（消费滞后），它是两个偏移量相减的结果（我们另写过一篇，说明为什么 [consumer lag 只是估算值](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)）。

RabbitMQ 和 Artemis 把消息推给消费者，直到达到 prefetch 或窗口上限。同一个队列上的竞争消费者分摊工作，没有分区数上限。你要盯的信号是队列深度、未确认消息数和消费者数量。

## 高可用 {#high-availability}

| | Kafka | RabbitMQ | Artemis |
| --- | --- | --- | --- |
| 复制单位 | 分区，一个 leader 加若干 follower 副本 | Quorum 队列或 stream，由 Raft 成员组成 | 一对 live 和 backup |
| 持久性参数 | `acks=all` 加 `min.insync.replicas` | Quorum 队列的多数派，发布确认（publisher confirm） | 磁盘上的 journal，复制或共享存储 |
| 要盯的故障 | 副本不足的分区，ISR 收缩 | 内存或磁盘告警，网络分区，丢失多数派 | 一对节点同时 live（脑裂） |
| 集群协调 | KRaft controller quorum（4.0 之前是 ZooKeeper） | 由多个节点组成的 Erlang 集群 | 成对部署，可选再组成集群 |

在 Kafka 里，用 `acks=all` 确认的写入，只有在同步副本集合不少于 `min.insync.replicas` 时才是安全的。在 RabbitMQ 里，一个节点触发内存或磁盘告警，就会阻塞整个集群所有的发布者。在 Artemis 里，故障时最关键的问题是：这一对节点里现在谁是 live。

## 管理方式 {#the-management-surface}

三者的管理入口各不相同。

| | Kafka | RabbitMQ | Artemis |
| --- | --- | --- | --- |
| 管理接口 | Admin API（走 Kafka 协议） | Management HTTP API | 基于 HTTP 的 Jolokia |
| 术语 | topic、partition、consumer group、偏移量| exchange、binding、queue、vhost | address、queue、routing type |
| 重置或回放 | 移动消费者组的偏移量| 从死信队列重新发布，或从某个偏移量读取 stream | 在队列之间移动或重试消息 |
| 配置面 | Topic 配置、ACL | 策略（policy）、按 vhost 的权限 | `broker.xml`、安全设置 |

## 该选哪一个 {#which-one-to-use}

| 你需要 | 优先考虑 |
| --- | --- |
| 回放、多个相互独立的读者、大流量事件流 | Kafka |
| 工作队列、丰富的路由、请求应答、单条消息 TTL 和优先级 | RabbitMQ 或 Artemis |
| Jakarta Messaging（JMS）应用，以及一个 broker 上的多种协议 | Artemis |
| 在 AMQP broker 里使用可重复读取的日志 | RabbitMQ stream |

这只是一个起点，不是结论。用 Kafka 处理事件的团队，通常也会用队列 broker 处理命令和后台任务，因为两者回答的是不同的问题。

## 为什么公司最后会同时运行两三个 {#why-companies-end-up-running-two-or-three}

这很少是一次性的决定。数据平台团队为事件流引入 Kafka；产品团队的 JMS 应用背后本来就有一个 Artemis broker；某个供应商的集成要求使用 RabbitMQ。每个选择都合理，合起来就是三套系统。

代价在值班时显现：

- **三套术语。**“队列在积压”，在一个系统里指消费者组的 lag，在另一个系统里指队列深度。
- **三个控制台，三套凭据。** 跨系统的故障，要先找出该用哪个工具、哪个账号才能回答问题。
- **健康信号各不相同。** ISR 收缩、内存告警和一对节点脑裂都是紧急情况，却分别要到不同的地方去看。
- **没有统一的积压数字。** 把 lag、队列深度和地址深度加起来，只有在说清每一项含义的前提下才有意义。

处理得好的团队，会把共同的问题写下来：哪个集群不健康，积压在哪里，最近改了什么。他们不再假装这些系统是一回事。

## 跨系统的统一视图 {#one-estate-across-systems}

我们为这种场景做了 [Rahdar](/zh/guide/)。它是开源（Apache-2.0）的运维控制台，支持 Apache Kafka、RabbitMQ 和 Apache ActiveMQ Artemis。一个实例可以管理三种系统的多个集群：统一视图，统一术语，每个汇总数字都会注明自己有多精确。

在 Rahdar 里，**destination**（目的地）指 topic、exchange 或 address，**subscription**（订阅）指读取 topic 或队列的消费者组。每一行仍然带着各系统自己的名称，所以你看到的是“Topic”或“Quorum queue”，而不是一个中性的词。

Dashboard 是第一个页面。它先说明哪里出了问题，再列出需要处理的积压，并为你有权查看的每个集群给出一行：流入、等待与流出多少。不精确的数字带有标记，≥ 表示至少，≈ 表示估算；读不到的数字会直接说明，绝不显示 0。

![仪表盘：节点 artemis-b2 已有 7 分钟没有应答，ledger.postings 中有 61,218 条消息在等待，每秒增加 143 条；Artemis、Kafka、RabbitMQ 与 ActiveMQ Classic 上的四个集群各自显示流入、等待与流出的消息。](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/dashboard-light.webp)

Dashboard 读取的是 Rahdar 已经存下来的数据，所以打开它不会向任何 broker 发请求。读取还按节点批量进行，并按变化快慢分层：在 Artemis 上，每个节点只发一次 Jolokia POST，而不是每个队列发一次。

## 共用页面与系统专属页面 {#shared-screens-system-only-screens}

让混合环境保持诚实的设计规则是：只有每个系统都能做的事，才有共用页面；只有某个系统才有的功能，页面只在该系统的集群上出现。

Subscriptions、Destinations、Consumers、Metrics 和 Alerts 三种系统通用。只有一种系统具备的功能，其页面只在该系统的集群上显示：

- **Kafka：** 带偏移量重置的消费者组、事务、分区与复制、ACL。
- **RabbitMQ：** binding、policy、shovel 和 federation link。
- **Artemis：** 按节点显示配置漂移的 broker 配置、配置审查、消息捕获与转移，以及 live 和 backup 角色。

Rahdar 在[支持的版本与功能](/zh/guide/supported-versions)中维护了一张按系统划分的功能矩阵。消息捕获、消息转移、broker 配置和配置审查只支持 Artemis。Offset 重置和事务只支持 Kafka。浏览和 SQL Console 覆盖 Kafka topic、RabbitMQ stream 和 Artemis 队列；RabbitMQ 的 classic 和 quorum 队列无法浏览，因为 RabbitMQ 只会把这些消息交给消费者。

最后这一点正是关键。Rahdar 不会掩盖集群做不到的事：

> 某个系统提供不了的页面，不会为它显示，并且会列出原因。你缺少某项权限时，控件仍然可见，但处于禁用状态并说明原因。某项能力尚未确定时，控件保持可用，并说明这种不确定性。

Rahdar 在同一个页面上为每种系统提供各自的拓扑。Kafka 画出机架、controller quorum，以及哪些 broker 共享副本。RabbitMQ 画出集群节点、它们的告警和分区，以及通向其他 broker 的 shovel 和 federation link。Artemis 画出 live 和 backup 对，并且每个周期都轮询每个节点的 HA 角色，而不是读配置。

![Rahdar 中 RabbitMQ 集群的拓扑：各节点及其告警和分区，以及通向其他 broker 的 shovel 和 federation link](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate/rabbitmq-topology-light.webp)

Dashboard 把三种系统放在同一页，各系统的健康状况用同一把尺子衡量。Rahdar 是开源的，如果你同时运维多种 broker，觉得它有用，欢迎在 [GitHub](https://github.com/sudoitir/rahdar) 上点个 Star，让更多同行找到它。它用一个 compose 文件就能启动，见[快速开始](/zh/guide/quickstart)。

## 它做不到什么 {#what-it-will-not-do}

比起宣传，对比文章更需要坦白局限：

- 它管理你已经在运行的 broker，不负责从零安装或配置。
- 它支持 Kafka 2.1 及以上、RabbitMQ 3.13 及以上、ActiveMQ Classic 5.18 及以上、Artemis 2.33.0 及以上。更旧的集群会被拒绝，并提示支持的版本范围。
- 它不是消息队列客户端。SQL Console 是只读的。

各系统的细节见 [Kafka](/zh/guide/kafka)、[RabbitMQ](/zh/guide/rabbitmq) 和 [Artemis](/zh/guide/artemis) 指南。如果环境里还有 ActiveMQ Classic，见 [ActiveMQ Classic 仪表盘](/zh/blog/2026-12-activemq-classic-dashboard)。

## 常见问题 {#faq}

### Kafka 是消息队列吗？ {#is-kafka-a-message-queue}

Kafka 是分布式日志，也能承担类似队列的工作负载。同一个组内的消费者分摊分区，所以分区里的每条记录只会交给组内一个成员。Kafka 不会在消费后删除记录，记录保留多久由 retention 决定。

### Kafka 能取代 RabbitMQ 或 Artemis 吗？ {#can-kafka-replace-rabbitmq-or-artemis}

在流处理和事件类场景里，有时可以。逐条确认、优先级、selector、单条消息 TTL，以及按 key 或模式路由，这些是队列 broker 的原生能力，放到日志上则需要额外设计。很多团队两者都保留。

### RabbitMQ 和 ActiveMQ Artemis 有什么区别？ {#what-is-the-difference-between-rabbitmq-and-activemq-artemis}

两者都是确认后删除的队列 broker。RabbitMQ 通过 exchange 和 binding 路由，原生使用 AMQP 0-9-1。Artemis 发布到地址，路由类型为 anycast 或 multicast，一个 broker 同时支持 Core、AMQP、MQTT、STOMP 和 OpenWire。

### 如何在一个地方监控 Kafka、RabbitMQ 和 Artemis？ {#how-do-i-monitor-kafka-rabbitmq-and-artemis-in-one-place}

用一个同时覆盖三者的控制台，这样一个页面就能回答哪个集群不健康、积压在哪里。[Rahdar](/zh/guide/) 就是为 Kafka、RabbitMQ 和 Artemis 做的。无论选哪个工具，都要确认每个汇总数字是否注明了自己有多精确。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是其各自所有者的商标。Rahdar 与它们没有关联，也未获其认可。</small>
