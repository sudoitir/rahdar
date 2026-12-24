---
title: "Kafka 消费者 lag 只是估算值，Rahdar 会如实标注"
description: "Kafka 消费者 lag（消费滞后）是两个不同时刻读到的数字相减，而且偏移量不一定都对应记录。Rahdar 把它标成估算值并说明原因，读不到的分区绝不当成 0。"
date: 2026-12-05
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp
tags:
  - kafka
  - consumer-lag
  - openbroker
  - operations
---

# Kafka 消费者 lag 只是估算值，Rahdar 会如实标注 {#your-kafka-consumer-lag-is-an-estimate-ours-says-so}

各种 Kafka 控制台把消费者 lag（消费滞后）显示成一个干净的整数。Rahdar 是面向 Apache Kafka、RabbitMQ 和 Apache ActiveMQ Artemis 的开源运维控制台，它显示的是 `≈ 13,200`，后面还带着原因。本文解释为什么这样做，一直讲到在类型层面强制这条规则的代码。

## lag 是一次减法，两个操作数都在变 {#lag-is-a-subtraction-and-neither-operand-holds-still}

对单个分区，lag 等于末尾偏移量（end offset）减去消费者组已提交的偏移量。对某个 topic 上的整个消费者组，lag 是各分区差值之和。有三个原因使这个结果不等于记录条数。

**读取的同时，末尾偏移量还在增长。** 已提交偏移量和末尾偏移量来自两次独立的请求。topic 繁忙时，这两个读数对应的是不同的时刻。

**不是每个偏移量都对应一条记录。** 事务生产者会往日志里写入提交或中止标记，标记也占一个偏移量。压缩（compaction）会删掉记录，但偏移量不会回收。所以两个偏移量之间的距离数的是位置，可能比实际记录数多。

**日志的起点也在移动。** 如果保留策略已经删掉了消费者组已提交偏移量之前的记录，那么消费者组就不可能落后那些已经不存在的记录。

下面是 [OpenBroker](https://github.com/sudoitir/openbroker) 的 Kafka 驱动里，单个分区 lag 的完整计算。OpenBroker 是开放的 SDK，Rahdar 通过它读取所有 broker：

```java
long lag = at.lag().orElse(Math.max(0, last - Math.max(at.offset(), first)));
```

如果集群自己报告了该分区的 lag，`at.lag()` 就是这个值。否则取末尾偏移量 `last` 减去消费者组的位置，位置先限制到不小于日志起点 `first`，最后结果限制到不小于 0。

驱动清楚这个数字有几分可信，所以它给返回的每个消费者组都附上这样一句话：

```java
/** Why a lag is only an estimate. */
static final String ESTIMATE_REASON =
        "The end offset moves while it is read, and transaction markers and compaction leave offsets that"
                + " hold no record, so the lag can overcount.";
```

## 没有答案的分区，不等于 lag 为 0 {#a-partition-with-no-answer-is-not-a-partition-with-zero-lag}

第二个问题更糟，因为它给出的数字错在让人放心的方向上。

对分区求和，前提是每个分区都有 lag。实际上有的分区没有：消费者组可能在某个分区上没有已提交偏移量，末尾偏移量也可能读取失败。最省事的写法是 `getOrDefault(tp, 0L)`，等于把这些分区报告为已经追平。

驱动拒绝这样做。没有答案的分区连同原因放进单独的 map，不参与求和：

```java
if (at == null) {
    unavailable.put(tp.partition(), "The group has no " + offsetsName() + " offset on this partition.");
} else if (last == null || first == null) {
    unavailable.put(tp.partition(), "The partition's end offset could not be read.");
} else {
    // ... lag computed, added to the breakdown and the total
}
```

总数会说明自己漏掉了什么：消费者组的原因里会多一句，“N partitions are left out of the total because their lag is unknown.”（N 个分区的 lag 未知，已从总数中排除）。

六个分区里五个分区加起来是 12,400，和六个分区全部加起来是 12,400，是两件不同的事。值班的人需要知道自己看到的是哪一种。

## 类型：精确值、估算值，或附带原因的不可用 {#the-type-exact-estimate-or-unavailable-with-a-reason}

OpenBroker 在 API 里就保留了这种区分，调用方想不小心丢掉都不行。调用方要据以操作的计数，比如预览的受影响数量、浏览的总数，都使用这个类型。下面是[完整源码](https://github.com/sudoitir/openbroker/blob/main/openbroker-api/src/main/java/io/github/sudoitir/openbroker/messaging/Count.java)，只省略了三个静态工厂方法：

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

起作用的是两个细节：

- **`Unavailable` 没有 `value` 字段。** 没有任何东西可以被读成 0。原因是必填的，所以“未知”总是带着解释出现。
- **接口是 sealed 的。** 对 `Count` 做 `switch` 时必须处理全部三种情况，否则编译器会报错。Rahdar 自己的代码里到处都是 `case Count.Unavailable(var reason) ->` 分支，原因就在这里。

积压（backlog）指标遵循同一条规则，只是形态不同。它是一个 `MetricValue`，带有取值为 `EXACT` 或 `ESTIMATE` 的 `Precision`，以及按分区拆分的明细。Kafka 驱动构造消费者组的积压时，总是使用 `Precision.ESTIMATE`，代码里没有任何路径会把 Kafka 的 lag 报告为精确值。

这个取舍是实打实的：SDK 的每个使用者都要多写一个三分支判断，本来一个 `long` 一行就够了。我们认为这个代价是对的。

## 运维人员在界面上看到什么 {#what-the-operator-sees}

界面上的规则只有一行 TypeScript：

```ts
return backlog.accuracy === 'ESTIMATE' ? `≈ ${figure}` : figure;
```

精确值直接显示。估算值带有约等于号，无障碍名称里还含有 “estimate”，屏幕阅读器也能读出来。不可用的值显示为 **Unavailable**，绝不显示 0。

这个数值本身是个按钮。点开后能看到驱动给出的原因；如果系统有分区明细，还有 **Show partitions**。

![一个消费者组在一个 topic 上按分区显示的积压：lag、已提交偏移量和末尾偏移量，最慢的分区排在最前，并标注采样时间](/blog/2026-12-kafka-consumer-lag-is-an-estimate/subscriptions-light.webp)

抽屉里的分区按最慢优先排序，第一行写明采样时间：“Sampled 0s ago. The slowest partitions come first.”（0 秒前采样，最慢的分区在前）。这张截图里，topic `orders` 上的消费者组 `analytics` 有 6 个分区，其中 4 个的已提交偏移量为 0，六个 lag 加起来是 13,200。

如果某个分区的 lag 读不到，Lag 列显示 **Unavailable**，下面附上原因；已提交偏移量或末尾偏移量缺失时，显示 **None** 或 **Unknown**。

有一点要坦白：目前 lag 未知的分区会排在列表最下面，在已追平的分区之后。有人会认为它们更应该排在最上面，这个看法有道理。

消费者组自己的页面按 topic 显示同样的表：

![Kafka 消费者组的页面：类型、状态、成员，以及每个分区的 lag、已提交偏移量和末尾偏移量，最慢的排在最前](/blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp)

全局视图（estate）的 Dashboard 把同样的规则用在更高一层。它的 Backlog 磁贴汇总用户有权读取的所有集群，横跨三种系统。当前截图里它显示 `≈ 297.5K`，下面写着：

> Estimate: events: 6 subscriptions report an estimated backlog; rabbit: 1 subscription reports no backlog, 5 subscriptions report an estimated backlog.

总和的精确程度，取决于其中最不精确的那一项，而磁贴会按集群指出是哪几项。

Rahdar 在一个界面里按分区展示这些信息，并且是开源的。如果它对你有用，欢迎在 [GitHub](https://github.com/sudoitir/rahdar) 上点个 Star；用一个 compose 文件，几分钟就能[跑起来](/zh/guide/quickstart)。

## 预览用的是同一条规则 {#the-same-rule-on-previews}

Rahdar 里每个破坏性操作都有 dry run，返回受影响的数量但不真正执行。这个数量和 lag 面临同样的问题：从预览到执行之间，队列或日志一直在变。

[ADR-0022](https://github.com/sudoitir/rahdar/blob/main/docs/adr/0022-dry-run-estimate-and-server-enforced-bulk-cap.md) 很早就定了这件事，那时 Rahdar 只支持 Artemis。dry run 的数量是 broker 端的估算，在 API 和界面里都标明是某个时间点的估算。真正执行的操作，其审计记录里写的是 broker 实际影响的数量。按 ADR 的原话，这第二个数字“is the number of record”，即以它为准。两者不一致时，审计记录里两个数都有。

Kafka 带来了新的情况，记录在 [ADR-0221](https://github.com/sudoitir/rahdar/blob/main/docs/adr/0221-a-log-purge-preview-asks-the-driver.md) 里。清空消费者组的积压，意思是把该组移到它能读到的最后一个偏移量。Rahdar 的批量预览过去用抓取到的 lag 来估算，而这个 lag 也包含尚未提交的事务所占的记录。结果是确认对话框写出的移动，broker 实际并不会执行。

现在预览会对每个选中的消费者组向驱动询问一次，确认对话框上的数字就是驱动的答案。ADR 的决定是：

> 驱动没有报告的计数就是不可用，绝不是零，并且不提供清空操作。

代价是预览时每个消费者组调用一次驱动，调用次数受现有批量选择上限的约束。ADR 把批量预览列为备选方案，暂时否决了它，因为那需要新的 SDK 形态。

## 缺失的数字会被读成零 {#an-absent-number-reads-as-zero}

Rahdar 的前端规则里有一句话，上面所有做法都由它而来：缺失的数字会被读成零，这是最危险的误读。

凌晨 3 点被叫醒的人扫一眼 lag 列。空白的单元格、一个短横线、一个 `0`，传达的是同一个意思：这个消费者没事，去别处看看。如果真相是“这个分区我们读不到”，控制台就把人从问题面前支开了。

所以数字要说明自己是什么。精确值直接显示，估算值加标记并给出解释，未知的值写明 **Unavailable** 和原因。

想在自己的集群上看看：

- [快速开始](/zh/guide/quickstart)：运行 Rahdar 并注册集群。
- [Kafka 指南](/zh/guide/kafka)：消费者组、lag 和偏移量重置。
- [Kafka 仪表盘](/zh/blog/2026-12-kafka-dashboard)：除 lag 之外还值得关注的数字。
- [Dashboard 指南](/zh/guide/dashboard)：全局视图的汇总值，以及每个值如何标明精确程度。

Rahdar 和 OpenBroker 都使用 Apache-2.0 许可证。上面引用的 lag 代码在 Kafka 驱动的 [`Subscriptions.java`](https://github.com/sudoitir/openbroker/blob/main/openbroker-kafka/src/main/java/io/github/sudoitir/openbroker/kafka/admin/Subscriptions.java) 中。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是各自所有者的商标。Rahdar 与它们没有隶属关系，也未获其认可。</small>
