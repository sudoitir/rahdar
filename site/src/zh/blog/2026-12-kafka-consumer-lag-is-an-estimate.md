---
title: "Kafka 消费者 lag：它衡量什么，为什么只是估算值"
description: "怎样查看 Kafka 消费者 lag，持续增长、居高不变和分布不均各说明什么，以及它为什么只是估算值：实测中 1,000 条记录的 lag 显示为 1,010。"
date: 2026-12-05
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp
tags:
  - kafka
  - consumer-lag
  - openbroker
  - operations
---

# Kafka 消费者 lag：它衡量什么，为什么只是估算值 {#kafka-consumer-lag-what-it-measures-and-why-it-is-an-estimate}

消费者 lag 表示一个消费组落后 topic 末尾多远。对单个分区来说，它等于末尾 offset 减去消费组已提交的 offset；对整个消费组来说，就是各分区之和。

它数的是 offset，不是消息，所以只是估算值。先看怎么读它。

## 怎样查看消费者 lag {#how-to-check-consumer-lag}

~~~bash
kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --describe --group billing
~~~

~~~text
GROUP    TOPIC   PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
billing  orders  0          98              98              0
billing  orders  1          96              96              0
billing  orders  2          6               106             100
~~~

这是在 Kafka 4.4.0 上测试的输出，去掉了空的客户端列。在分区 2 上，6 是 `billing` 下一条要读的记录，106 是生产者下一条要写的记录。如果显示的是 `-` 而不是数字，说明消费组在这个分区上没有提交过 offset，并不等于 0。

## 持续增长、居高不变，还是分布不均 {#growing-flat-or-skewed}

只看一次说明不了什么。每隔一分钟看一次，多看几次，而且要逐个分区看。

| 现象 | 通常的含义 | 该查什么 |
| --- | --- | --- |
| 所有分区都在增长 | 记录到达的速度超过了消费组的处理速度 | 每条记录的处理时间、对其他系统的慢调用、成员数量 |
| 在增长，而且已提交的 offset 不动 | 消费组卡住了，或者在反复 rebalance | 消费组状态、`max.poll.interval.ms`、每次都失败的某条记录 |
| 很高，但不再变化 | 消费组跟得上新数据，但追不上旧的积压 | 这个延迟能否接受；临时增加处理能力 |
| 只有一个分区很高 | 大部分记录落在同一个 key 上，或者某个成员很慢 | 生产者使用的 key、负责该分区的成员 |
| 有规律地起伏 | 生产者按批写入，或者提交间隔较长 | 只要能回到 0 附近，就不用处理 |

上面的输出就是分布不均的例子：总数 100，全部在分区 2 上。再加一个成员也没用，因为这个分区已经由一个成员专门处理。只看总数是看不出来的。

在消费组里，超出分区数量的成员只会闲着。如果同一个分区的工作要由多个消费者分担，应该用 [share group](/zh/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate#does-a-kafka-share-group-make-kafka-a-queue)。

如果积压的数据已经不值得处理，可以[移动消费组的 offset](/zh/blog/2026-12-reset-kafka-consumer-group-offsets-safely)。被跳过的记录就不会再处理了。

## 为什么只是估算值 {#why-the-number-is-an-estimate}

**有些 offset 上没有记录。** 每个事务结束时会在日志里写入一个标记，标记也占一个 offset。我们用 10 个事务往一个分区写了 1,000 条记录，末尾 offset 是 1,010，停在 offset 0 的消费组 lag 也是 1,010。而使用 `read_committed` 的消费者读到的正好是 1,000 条。日志压缩删除记录后，也会留下同样的空位。

**两个 offset 不是同一时刻读到的。** 它们来自两次请求，繁忙的 topic 在这中间还在变化。

**日志的起点也在移动。** 保留策略删掉消费组还没读的记录之后，消费组就不可能再落后这些记录了，但简单相减仍然会把它们算进去。

用于告警或扩容，这些误差影响不大。如果有人在等 lag 正好变成 0，或者把 lag 当成丢失的订单数，就有问题了。

## 没有答案的分区，不等于 lag 为 0 {#a-partition-with-no-answer-is-not-a-partition-with-zero-lag}

有些分区没有 lag 可加：消费组从没在那里提交过，或者末尾 offset 读取失败。最省事的写法是 `getOrDefault(partition, 0L)`，结果就是把这些分区报成已经追平。

六个分区中的五个加起来是 12,400，和六个全部加起来是 12,400，是两回事。值班的人需要知道自己看到的是哪一种。凌晨三点，空白、短横线和 0 传达的都是同一个意思：这里没事，去别处看看。

## 代码怎样保留这个区别 {#how-the-code-keeps-the-difference}

[OpenBroker](https://github.com/sudoitir/openbroker) 是我们编写的开源 Java SDK，用来读取各种 broker。它的 Kafka 驱动用一行代码计算一个分区的 lag：

```java
long lag = at.lag().orElse(Math.max(0, last - Math.max(at.offset(), first)));
```

如果集群自己报告了 lag，就用集群的值。否则用末尾 offset `last` 减去消费组的位置，这个位置不会早于日志起点 `first`，结果也不会小于 0。

没有答案的分区连同原因放进单独的 map，不参与求和：

```java
if (at == null) {
    unavailable.put(tp.partition(), "The group has no " + offsetsName() + " offset on this partition.");
} else if (last == null || first == null) {
    unavailable.put(tp.partition(), "The partition's end offset could not be read.");
} else {
    // ... lag computed, added to the breakdown and the total
}
```

会影响操作的计数，例如清空队列将删除多少条消息，使用[一个藏不住这种区别的类型](https://github.com/sudoitir/openbroker/blob/main/openbroker-api/src/main/java/io/github/sudoitir/openbroker/messaging/Count.java)：

```java
/** A number that says how much it can be trusted. */
public sealed interface Count {

    record Exact(long value) implements Count {}

    /** Derived, such as a backlog computed from offset distances. Never shown as exact. */
    record Estimate(long value) implements Count {}

    /** The system cannot say, and why. An unavailable count is never zero. */
    record Unavailable(String reason) implements Count {
        public Unavailable {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
```

`Unavailable` 没有 `value`，所以没有东西会被读成 0。接口是 sealed 的，`switch` 漏掉一种情况就无法编译。代价是原本一个 `long` 就能解决的地方，要写三个分支。

## Rahdar 怎样显示 {#what-rahdar-shows}

[Rahdar](/zh/guide/) 是我们基于 OpenBroker 开发的控制台，它在 Kafka 的 lag 前面加上 `≈`。点开数字，可以看到原因和各个分区，最慢的在前。

![一个消费者组在一个 topic 上按分区显示的积压：lag、已提交偏移量和末尾偏移量，最慢的分区排在最前，并标注采样时间](/blog/2026-12-kafka-consumer-lag-is-an-estimate/subscriptions-light.webp)

图中 `analytics` 在 `orders` 上落后 13,200，六个分区里有四个的已提交 offset 仍是 0。读不到的分区显示 **Unavailable** 和原因，总数会说明排除了几个分区。

消费组页面上有同样的表，还有状态和成员，正是上面的诊断所需要的：

![Kafka 消费者组的页面：类型、状态、成员，以及每个分区的 lag、已提交偏移量和末尾偏移量，最慢的排在最前](/blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp)

## 预览遵循同样的规则 {#the-same-rule-on-previews}

预览也有同样的问题：从预览到执行，日志还在变化。清空消费组的积压，就是把它移到能读到的最后一个 offset。以前的预览直接用 lag 作为这个数字，而 lag 还包含未结束的事务所占的记录，所以确认框里写的移动，broker 并不会照做。

现在，[预览会就每个选中的消费组询问驱动](https://github.com/sudoitir/rahdar/blob/main/docs/adr/0221-a-log-purge-preview-asks-the-driver.md)。驱动答不上来，数量就显示为不可用，也不提供清空操作。审计记录写的是实际影响的数量。

除了 lag 还该看哪些数字，见 [Kafka 仪表盘](/zh/blog/2026-12-kafka-dashboard)。[快速开始](/zh/guide/quickstart)会连同示例集群一起运行 Rahdar。计算 lag 的代码在 [`Subscriptions.java`](https://github.com/sudoitir/openbroker/blob/main/openbroker-kafka/src/main/java/io/github/sudoitir/openbroker/kafka/admin/Subscriptions.java)。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是各自所有者的商标。Rahdar 与它们没有隶属关系，也未获其认可。</small>
