---
title: "Kafka acks=all 与 min.insync.replicas：怎样不丢数据"
description: "只设 acks=all 并不能保证 Kafka 数据不丢。本文讲清从 replication.factor 到幂等生产者的完整配置链，并给出一份可直接对照的取值清单。"
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - kafka
  - durability
  - replication
  - operations
image: /blog/2026-12-kafka-durability-acks-min-insync-replicas/transactions-light.webp
---

# Kafka acks=all 与 min.insync.replicas：怎样不丢数据 {#kafka-acks-all-and-min-insync-replicas-what-protects-data}

光靠 `acks=all` 保护不了数据。它的意思是 leader 等待当前所有处于同步状态的副本确认，而这个集合可以缩到只剩 leader 自己。真正保护“已确认写入”的是一条配置链：`replication.factor=3`、`min.insync.replicas=2`、`acks=all`、`unclean.leader.election.enable=false`，再加上幂等生产者。任何一环断了，其余几环的含义就都变了。本文逐环讲解，说明每种故障在日志和指标里长什么样，最后给出一份取值清单。

## 这条链：五个必须一起生效的配置 {#the-chain-five-settings-that-work-as-one}

| 配置 | 所在位置 | 控制什么 |
| --- | --- | --- |
| `replication.factor` | topic | 每个分区有多少个 broker 持有副本 |
| `min.insync.replicas` | topic 或 broker | `acks=all` 的生产者写入时，最少需要多少个同步副本（含 leader）才允许接受 |
| `acks` | 生产者 | 生产者等待多少个确认：`0`、`1` 或 `all` |
| `unclean.leader.election.enable` | topic 或 broker | 不同步的副本能否当选 leader |
| `enable.idempotence` | 生产者 | 重试是否会产生重复或乱序的记录 |

复制提供副本。`min.insync.replicas` 规定写入要算数，至少得有几份副本。`acks` 让生产者等到这个条件满足。选举规则决定落后的副本能不能接任。幂等性则保证由此产生的重试不会写出重复数据。

## acks=all 到底在等什么 {#what-acks-all-really-waits-for}

设置 `acks=all` 后，leader 要等同步副本集（ISR）里的每个副本都拿到记录，才会确认。关键词是“同步”。follower 只要跟得上就留在 ISR 里，判断标准是 `replica.lag.time.max.ms`（默认 30 秒）。落后的 follower，或者所在 broker 宕机的 follower，会被移出 ISR，之后 leader 等待的副本就变少了。

所以在副本数为 3、两个 follower 都宕机时，ISR 只剩 leader。这时 `acks=all` 只等一个副本，也就是它自己。写入被确认，数据却只在一块磁盘上。这和 `acks=1` 的保证一样，名字听起来却强得多。

其他取值更简单。`acks=0` 完全不等待，发送失败也看不出来。`acks=1` 只等 leader 自己追加成功，如果 leader 在 follower 拉取记录之前宕机，这条记录就丢了。另外，Kafka 默认不会对每次写入都执行 fsync，所以持久性靠的是多个副本都持有记录，而不是某一次磁盘刷写。

## min.insync.replicas 才是真正的防线 {#min-insync-replicas-is-the-actual-guard}

`min.insync.replicas` 补上了上面的漏洞。如果 ISR 小于这个值，leader 会拒绝 `acks=all` 生产者的写入，而不是在副本太少的情况下照收不误。

副本数为 3 时，通常设为 2。一个 broker 因重启或故障下线，写入仍能继续，因为还有两个副本保持同步。再坏一个，写入就会停下，这是有意为之的设计：你用可用性换来一个承诺，已确认的写入至少存在于两个 broker 上。

设副本数为 `N`，`min.insync.replicas=M`，则写入可以扛住 `N - M` 个 broker 故障，已确认的写入可以扛住 `M - 1` 个故障（前提是关闭了 unclean 选举）。对 3 和 2 来说，两种情况都是一个故障。在 `acks=all` 下把 `min.insync.replicas` 设为 1，等于放弃了后一条保证。把它设成等于副本数，则只要一个 broker 重启，它所负责分区的写入就全部被挡住。

有两个细节容易踩坑。这个配置只对使用 `acks=all` 的生产者生效，`acks=1` 的生产者会忽略它。而且它既可以在 broker 上设默认值，也可以按 topic 覆盖，所以要检查 topic 本身，不能只看 `server.properties`。

## 各种故障长什么样 {#what-each-failure-looks-like}

你很少会直接看到“持久性被破坏了”，看到的往往是下面几种情况之一。

**`NotEnoughReplicasException`。** ISR 低于 `min.insync.replicas`，leader 在追加之前就拒绝了这次写入。生产者收到错误后重试。这是系统在正常工作：它选择拒绝，而不是拿记录冒险。如果持续出现，说明有 broker 宕机，或有 follower 跟不上。

**`NotEnoughReplicasAfterAppendException`。** leader 已经追加了记录，但在 follower 确认之前 ISR 就缩小了。这条记录可能保住，也可能丢。生产者把它当作可重试的错误，这正是需要幂等性的原因（见下文）：重试可能会为一条其实已经保住的记录再写一份。

**副本不足的分区（under-replicated partitions）。** 指 ISR 比副本列表小的分区。broker 通过 `UnderReplicatedPartitions` 指标暴露它，topic 的 describe 输出里也能看到 ISR 列比 Replicas 列短。这是早期预警。滚动重启期间出现几秒是正常的；如果数值一直大于 0，说明冗余已经没有了，再出一个故障就要拒绝写入。

**ISR=1 的 leader。** 分区对 `acks=1` 的生产者照常可用，`min.insync.replicas=1` 时对 `acks=all` 的生产者也一样。没有任何报错，但每一条已确认的写入都只在一块磁盘上。如果你只对错误告警，根本看不到这种状态。

**没有 leader。** ISR 里的副本全部丢失时，分区就下线了。接下来会怎样，取决于选举配置。

## unclean leader 选举：在丢数据和停服之间选一个 {#unclean-leader-election-choosing-between-loss-and-downtime}

整个 ISR 都没了、但还有不同步的副本存活时，controller 有两个选择：等 ISR 成员回来，或者提升落后的副本。

`unclean.leader.election.enable=false`（这些年的默认值）选择等待。分区不可用，但已确认的数据不会丢。设为 `true` 则会提升落后的副本。分区立刻恢复，但旧 leader 已确认、而落后副本还没拉到的记录就全部丢失，而生产者当时收到的是成功。

对重要的数据，保持 `false`。只有在可用性比完整性更重要的场景才打开它。

## 幂等性与事务：你刚刚放大的那些重试 {#idempotence-and-transactions-the-retries-you-just-enabled}

上面这些配置会让写入在压力下更频繁地失败和重试。重试带来两个问题：一条记录可能写两次，或者两个批次乱序落盘。

**幂等生产者**能同时解决这两个问题。broker 为每个分区记录生产者 id 和序列号，收到见过的批次就丢弃。它要求 `acks=all`、`retries` 大于 0，且每个连接上的在途请求不超过 5 个。从 Kafka 3.0 起，Java 客户端默认开启它，但更老版本的客户端和部分非 Java 客户端没有，所以请显式设置 `enable.idempotence=true`。

**事务**更进一步：跨多个分区的原子写入，并且消费者位移也在同一个事务里提交。生产者设置 `transactional.id`，消费者设置 `isolation.level=read_committed`，以跳过已中止或仍未结束的事务里的记录。

这里要说准“exactly-once”的含义。它只在 Kafka 内部成立：从 topic 读取、处理、写入 topic 并提交位移，这些在一个事务里完成。Kafka 之外的副作用，比如写数据库或调用 HTTP 接口，仍然可能发生两次。事务状态存放在它自己的内部 topic 里，其持久性取决于 `transaction.state.log.replication.factor` 和 `transaction.state.log.min.isr`。broker 默认把它们设为 3 和 2，只有一个 broker 的开发集群需要调低。

还有一个运维上的代价要知道：未结束的事务会把 `read_committed` 消费者挡在最后稳定位移（last stable offset）处。生产者在事务中途卡死，会一直阻塞这些分区的读取，直到协调者在 `transaction.timeout.ms` 之后将其中止。

## 取值清单 {#the-checklist}

对不能丢失已确认数据的 topic，集群至少有三个 broker 时：

| 位置 | 配置 | 取值 |
| --- | --- | --- |
| Topic | `replication.factor` | `3` |
| Topic 或 broker | `min.insync.replicas` | `2` |
| Topic 或 broker | `unclean.leader.election.enable` | `false` |
| Broker | `broker.rack` | 已设置，让副本分散到不同机架或可用区 |
| Broker | `offsets.topic.replication.factor` | `3` |
| Broker | `transaction.state.log.replication.factor` 和 `transaction.state.log.min.isr` | `3` 和 `2` |
| 生产者 | `acks` | `all` |
| 生产者 | `enable.idempotence` | `true` |
| 生产者 | `delivery.timeout.ms` | 足够长，能撑过一次 leader 选举（默认 120000） |
| 事务数据的消费者 | `isolation.level` | `read_committed` |
| 告警 | 副本不足的分区 | 超过一次重启所需时间仍大于 0 时报警 |

`min.insync.replicas` 必须严格小于 `replication.factor`，否则一次重启就会让写入停摆。逐个检查 topic：在你修改 broker 默认值之前创建的 topic 仍保留旧值。

## 持久性是一个必须盯着的数字 {#durability-is-a-number-you-must-watch}

再看一遍这条链。每一环都是配置，而每一环都可能被一个运行时的事实悄悄架空：ISR 的大小。`acks=all` 加 `min.insync.replicas=1`，ISR 又只剩一个，就等于 `acks=1`。生产者的日志里不会有任何提示。

Rahdar 在一个界面里按分区显示这些信息：按 broker 顺序列出副本，哪些在同步，哪些分区副本不足。它是开源的，在 [GitHub](https://github.com/sudoitir/rahdar) 上点个 Star，能帮更多运维同行找到它。

## Rahdar 在 Kafka 集群上怎么显示这些 {#what-rahdar-shows-for-this-on-a-kafka-cluster}

Rahdar 是面向 Kafka、RabbitMQ、ActiveMQ Classic 和 ActiveMQ Artemis 的开源运维控制台。对 Kafka，它只通过 Admin API 读取集群。按 [Kafka 指南](/zh/guide/kafka)，与上面这条链对应的是下面几个界面。

**分区分布与复制。** topic 的那一行有 **Partitions**。表格按 broker 的顺序列出每个分区的副本，第一个副本是首选 leader。每个副本会显示它是否同步、在该 broker 上占用的字节数，以及 broker 报告的位移 lag。**Observe → Replication** 只列出副本不足、有副本离线或不在首选 leader 上的分区。集群健康时，它会直接说明，不显示表格。

**拓扑健康条。** 它列出副本不足的分区和没有 leader 的分区；broker 的页面则显示它担任 leader 的分区、持有的副本和不同步的副本。需要处理的分区列在 **Needs attention** 下，并链接到 **Observe → Replication**。

**Topic 设置。** **New topic** 表单会询问分区数、副本数，以及该 topic 类型声明的各项设置，包括 `min.insync.replicas`。重新分配分区时，如果副本数低于 topic 的 `min.insync.replicas`，确认按钮会保持禁用，并写出这两个数字。指南里也说明，Rahdar 没有 unclean 选举，它只选举首选 leader。

**事务。** **Activity → Transactions** 列出事务生产者及其状态、超时时间，以及事务挡住的分区。超过超时时间的事务会在顶部标出，因为在协调者将其中止之前，它会一直阻塞这些分区。

![Rahdar 中 Kafka 集群的 Transactions 界面，列出事务生产者的状态、超时时间，以及每个未结束事务挡住的分区](/blog/2026-12-kafka-durability-acks-min-insync-replicas/transactions-light.webp)

**Hanging transactions** 也在这个界面里。它只在你点击时才检查，用来找出协调者并不知道的未结束事务。这种事务没有超时机制来结束它，所以它会挡住所有 `read_committed` 消费者。

消费者组的页面按 topic 显示已提交位移、每个分区的末尾位移，以及两者之间的 lag。

![Kafka 消费者组的页面：类型、状态、成员，以及每个分区的 lag、已提交偏移量和末尾偏移量，最慢的排在最前](/blog/2026-12-kafka-durability-acks-min-insync-replicas/kafka-group-light.webp)

为什么 lag 数字被标为估算值，见[Kafka 消费者 lag 只是估算值](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)。

先把局限说清楚：Replication 界面上没有任何操作会自己写入，它也不能取代你告警里的 broker 指标。支持范围见[支持的 broker 版本](/zh/guide/supported-versions)：Rahdar 支持 Kafka 2.1 及以后版本，KRaft 和 ZooKeeper 模式都可以。3.0 之前的集群无法列出事务，因为 Kafka 3.0 才加入这项能力。

想试一试，一个 compose 文件，几分钟就够：[快速开始](/zh/guide/quickstart)。

## 常见问题 {#faq}

### 只设 acks=all 能防止 Kafka 丢数据吗？ {#is-acks-all-enough-to-prevent-data-loss-in-kafka}

不能。`acks=all` 只等待当前在 ISR 里的副本，而 ISR 可能只有 leader。要配合 `min.insync.replicas=2`、副本数 3 和 `unclean.leader.election.enable=false`。

### ISR 低于 min.insync.replicas 时会怎样？ {#what-happens-when-the-isr-falls-below-min-insync-replicas}

leader 会以 `NotEnoughReplicasException` 拒绝 `acks=all` 生产者的写入，读取不受影响。等足够多的 follower 追上并重新加入 ISR 后，写入恢复。

### 幂等生产者能做到 exactly-once 投递吗？ {#does-the-idempotent-producer-give-exactly-once-delivery}

对单个生产者会话，它在每个分区内做到 exactly-once：重试不会产生重复或乱序的记录。要跨分区原子写入并在同一单元里提交位移，需要事务和 `read_committed` 消费者。两者都管不到 Kafka 之外的副作用。

### unclean.leader.election.enable 什么时候可以设为 true？ {#should-unclean-leader-election-enable-ever-be-true}

只用于可用性比保留每条记录更重要的 topic，比如丢了也不心疼的遥测数据。选出不同步的副本会丢弃旧 leader 已确认的记录。其他情况都保持 `false`。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是各自所有者的商标。Rahdar 与它们没有隶属关系，也未获其认可。</small>
