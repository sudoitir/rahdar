---
title: "Kafka lag 为 0，消息却丢了：retention 过期实测"
description: "retention 可以在消费者读到之前删掉消息，而 lag 照样归零。在 Kafka 4.4 上实测 earliest、latest、none 的行为，以及事前预警和事后排查的方法。"
date: 2027-01-05
author: Mahdi Amirabdollahi
tags:
  - kafka
  - consumer-lag
  - retention
  - operations
image: /blog/kafka-lag-zero-data-loss-retention/lag-returns-to-zero.webp
---

# Kafka lag 为 0，消息却没了：retention 跑到了消费者前面 {#kafka-lag-is-zero-and-messages-are-gone-retention-passing-a-consumer}

消费者组丢了消息，lag 照样可以是 0。lag 等于日志末尾偏移量减去已提交偏移量，这两个数都不说明中间的消息有没有被读过。如果 retention 删掉了还没读到的记录，消费者会直接往前跳，提交新位置，lag 随之下降，看上去就像追上了一样。在我的第一个测试里，1,300 条等待中的消息一条都没被读到，lag 却从 1,300 变成了 0。

测试于 2026 年 12 月 24 日在单个 `apache/kafka:4.4.0` broker 上完成。为了把一周才会发生的事故压缩到几分钟，retention 设为一两分钟，broker 每 10 秒检查一次，而不是默认的五分钟。输出有删减。

## 删除前、删除后、重启后，lag 分别是多少 {#what-lag-says-before-during-and-after}

先建一个 retention 为两分钟的 topic，再用控制台消费者读取：

```bash
kafka-topics.sh --bootstrap-server localhost:9092 --create --topic invoices \
  --partitions 1 --config retention.ms=120000 --config segment.ms=20000

kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic invoices --group mailer --timeout-ms 8000
```

消费者组读了 200 条后停下（第一次运行带了 `--from-beginning`）。随后我写入 1,000 条，大约一分钟后又写入 300 条。接着 retention 删掉了最前面的 1,200 条记录。

| 时刻 | 已提交 | 日志起点 | 日志末尾 | 显示的 LAG | 未读且仍存在 |
| --- | --- | --- | --- | --- | --- |
| 删除之前 | 200 | 0 | 1500 | 1300 | 1300 |
| 删除之后，消费者仍停止 | 200 | 1200 | 1500 | 1300 | 300 |
| 消费者重新启动之后 | 1500 | 1200 | 1500 | 0 | 300 |

注意第二行：`kafka-consumer-groups.sh --describe` 在删除前后打印的内容一模一样。它没有显示日志起点的列，所以 1,000 条已经不存在的消息仍然算在 lag 里。

然后用同一条命令重新启动消费者：

```text
Processed a total of 0 messages

GROUP   TOPIC     PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
mailer  invoices  0          1500            1500            0
```

控制台消费者默认使用 `auto.offset.reset=latest`，Java 客户端的默认值也是它。所以丢的不只是那 1,000 条已删除的消息，还留在 topic 里的 300 条也被跳过了。控制台上没有任何相关警告。

## auto.offset.reset 如何处理这段空缺 {#what-auto-offset-reset-does-with-the-gap}

很多人只把这个配置理解为“新消费者组从哪里开始”。其实，已提交的偏移量被删掉时，也由它决定怎么办。我让四个组停在另一个 topic 的偏移量 500 处，等 retention 把日志起点推到 1500（末尾是 1800），再让每个组用不同的策略启动。

| `auto.offset.reset` | 读到的消息 | 从未读到 | 之后的 lag |
| --- | --- | --- | --- |
| `earliest` | 300 | 1000 | 0 |
| `latest` | 0 | 1300 | 0 |
| `by_duration:PT1H` | 300 | 1000 | 0 |
| `none` | 0，抛出异常后停止 | 尚未跳过任何消息 | 1300 |

`earliest` 能保住剩下的消息，但已删除的找不回来，lag 最后同样是 0。`by_duration` 是 Kafka 4.0 引入的，这里和 `earliest` 结果相同，只是因为剩下的消息都不到一小时。

只有 `none` 会告诉你出事了。偏移量停在 500，由人来决定下一步。代价是全新的消费者组也会因 `NoOffsetForPartitionException` 而启动失败，需要你先自己设好初始偏移量。

## 消费者日志里有什么 {#what-the-consumer-logs}

只有两行，级别都是 `INFO`：

```text
09:43:41 INFO [Consumer clientId=g-latest, groupId=g-latest] Fetch position FetchPosition{offset=500, ...} is out of range for partition orders-0, resetting offset
09:43:41 INFO [Consumer clientId=g-latest, groupId=g-latest] Resetting offset for partition orders-0 to position FetchPosition{offset=1800, ...}.
```

两个偏移量相减就是跳过的距离：1800 减 500。如果应用为了让客户端安静一点，把 `org.apache.kafka` 设成了 `WARN`，就看不到这两行。我有一个消费者连续跳了 11 次，日志里一行 `WARN` 或 `ERROR` 都没有。`group.protocol=classic` 和 `group.protocol=consumer` 打印的消息相同。

使用 `none` 时，poll 会抛出异常：

```text
org.apache.kafka.clients.consumer.OffsetOutOfRangeException: Fetch position FetchPosition{offset=500, ...} is out of range for partition orders-0
```

## 运行中的消费者同样会丢 {#a-running-consumer-loses-messages-too}

消费者不必停机，只要够慢就会丢。我以每秒 200 条的速度写入一个 retention 为一分钟的 topic，每个组有一个消费者，处理一条消息用 20 毫秒，每秒大约能处理 49 条。四分钟后生产者停止。

![近六分钟的两张图。earliest 组的 lag 升到约 1.6 万，在 1.4 万到 1.7 万之间波动，生产者停止后降到 0。latest 组的 lag 升到同样高度后几乎跌到 0，再次上升，又再次跌落。下图是从未读到的消息数，呈阶梯状上升，earliest 最终为 32,675，latest 为 33,158](/blog/kafka-lag-zero-data-loss-retention/lag-returns-to-zero.webp)

最后两个组的 lag 都是 0。总共 48,010 条消息，`earliest` 读到 15,335 条，`latest` 读到 14,852 条。

两条 lag 曲线完全不同：

- **`earliest`：lag 不再增长。** 有两分钟它一直在约 14,400 到 16,800 之间波动，看起来像是消费者虽慢但还撑得住。实际上每 20 秒就丢约 3,000 条，因为积压增长多快，retention 就删多快。
- **`latest`：lag 断崖式下跌。** 相隔五秒的两次采样，从 16,603 掉到 814。在监控面板上，这就像消费者恢复了。

对 `latest` 来说，针对高 lag 的告警恰好会在跳过 16,580 条消息的那一刻自动解除。

## 如何提前发现 {#how-to-see-it-coming}

要拿消费者组的位置和时间比，而不是和日志末尾比。`kafka-get-offsets.sh` 可以接受时间戳，返回该时刻或之后的第一个偏移量。用它查询一分钟后 retention 会删到哪里：

```bash
retention=120000   # retention.ms of the topic
notice=60000       # warn this long before deletion
cutoff=$(( $(date +%s) * 1000 - retention + notice ))

kafka-get-offsets.sh --bootstrap-server localhost:9092 --topic invoices --time $cutoff
kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group mailer
```

```text
invoices:0:1200

GROUP   TOPIC     PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
mailer  invoices  0          200             1500            1300
```

偏移量 1200 之前的消息都会在一分钟内到期，而消费者组还在 200，也就是说有 1,000 条消息即将被删。生产环境里应把提前量设为几小时或一天，并检查所有分区。还要注意三点：

- 如果第一条命令没有输出某个分区，说明没有比 cutoff 更新的记录，该分区的全部积压都将到期。
- Kafka 按整个日志段删除，要等段内最新的记录也过期，所以实际删除时间比这里算出的要晚。活动段同样不安全：在一个只有单个日志段、没有新写入的 topic 上，Kafka 滚动出新段，把原来的 100 条记录全部删掉了。
- 这个方法不考虑 `retention.bytes`。按大小限制时，新得多的记录也可能被删。

运行中的 Java 消费者有一个现成的指标：`records-lead`，即到日志起点的距离，`records-lead-min` 是其中的最小值。但不要只靠它。客户端只有在拉取时才会更新日志起点，两次拉取之间，这个数会随着消费者读取而上升。在慢消费者测试中，它在第一次跳跃前 17 秒从 4,173 降到了 150。我又用 30 秒的 retention 跑了一次，跳跃前一秒它仍显示 1,950，而日志起点其实已经越过了消费者。

## 事后如何排查 {#how-to-find-it-afterwards}

**消费者还没有重新启动。** 此时已提交的偏移量小于日志起点，差值就是丢失的数量。要在 `offsets.retention.minutes`（默认七天）之内检查：消费者组空置超过这个时间，已提交的偏移量也会被清除，就没有可比较的了。

```bash
b="--bootstrap-server localhost:9092"
kafka-get-offsets.sh $b --topic invoices --time earliest > /tmp/start
kafka-consumer-groups.sh $b --describe --group mailer 2>/dev/null |
awk 'NR==FNR { split($0, s, ":"); start[s[1] ":" s[2]] = s[3]; next }
  ($2 ":" $3) in start && $4 ~ /^[0-9]+$/ {
    gone = start[$2 ":" $3] - $4
    print $1, $2 ":" $3, "committed", $4, "log start", start[$2 ":" $3], "deleted unread", (gone > 0 ? gone : 0)
  }' /tmp/start -
```

```text
mailer invoices:0 committed 200 log start 1200 deleted unread 1000
```

这时先不要启动消费者。先调大 retention，保住剩下的记录，再把消费者组移到现存的第一条记录：

```bash
kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type topics --entity-name invoices --add-config retention.ms=604800000

kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --group mailer --topic invoices:0 --reset-offsets --to-earliest --execute
```

我重现了一次事故并照此操作，同样使用 `latest` 的消费者这次读到了剩下的 300 条，而不是 0 条。只写丢了消息的分区，就像这里的 `invoices:0`。我在一个两分区的 topic 上做过 dry run，只写 topic 名会把两个分区都移回开头，没出问题的分区也会被重读一遍。处理完后记得把 retention 改回去。如果是重要的消费者组，请先看[如何安全重置偏移量](/zh/blog/2026-12-reset-kafka-consumer-group-offsets-safely)。

如果消费者正在运行，这个数字只是上限。客户端缓冲区里可能还有已被删除的记录，我的消费者在日志起点越过已提交偏移量之后，又继续读了几秒。

**消费者已经跳过去了。** lag 和当前偏移量不再能说明任何问题，只剩三处线索：

- 消费者日志中的那两行 `INFO`，前提是日志还在。
- `__consumer_offsets` 里的提交历史，在压缩（compaction）清掉它之前。
- broker 日志，每次删除都有记录。

用有权读取该 topic 的账号查看提交历史：

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic __consumer_offsets --from-beginning --timeout-ms 8000 \
  --formatter org.apache.kafka.tools.consumer.OffsetsMessageFormatter 2>/dev/null \
| sed 's/}{"key"/}\n{"key"/g' | grep '"group":"mailer","topic":"invoices"'
```

```text
... "offset":200, ... "commitTimestamp":1798105966391 ...
... "offset":1500, ... "commitTimestamp":1798106130807 ...
```

一步从 200 到 1500，两次提交相隔 164 秒。处理快的消费者也可能正常走出这样一步，所以要和 broker 日志对照。下面几行来自另一个测试 topic：

```text
[2026-12-24 09:56:37,186] INFO [UnifiedLog partition=orders-0, dir=/tmp/kafka-logs] Incremented log start offset to 1000 due to segment deletion
[2026-12-24 09:56:37,195] INFO [UnifiedLog partition=orders-0, dir=/tmp/kafka-logs] Deleting segment LogSegment(baseOffset=0, ...) due to log retention time 20000ms breach based on the largest record timestamp in the segment
```

如果在新提交产生之前，日志起点就已越过旧的提交位置，那么这个组从未读过这些记录。在自己代码里检查偏移量空缺，没有听起来那么可靠：我的程序报告缺了 29,970 条，但最后还有 2,705 条被删，之后没有新消息到来，它就没发现。压缩和事务标记也会留下空缺，那并不是丢消息。

## 我会这样设置 {#what-i-would-set}

- 跳过一条消息就会造成损失的场景，用 `auto.offset.reset=none`，并写好异常处理手册。其他情况用 `earliest`，前提是消费者能处理重复消息。只有旧消息没有价值时才用 `latest`。
- retention 要长于可能出现的最长停机时间加上追赶时间，可以拿一个长假来衡量。
- `org.apache.kafka.clients.consumer.internals` 保持 `INFO` 级别，并对 `is out of range` 设置告警。
- 除了 lag 告警，再加一个“距离删除还剩多久”的告警。

除了那次 dry run 和没有新写入的 topic，以上都是在单 broker、单分区和很短的 retention 下测试的。我没有测试分层存储、压缩 topic、共享组，也没有测试 Java 以外的客户端。

## Rahdar 目前的支持情况 {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) 是面向 Kafka、RabbitMQ、ActiveMQ Classic 和 Artemis 的开源控制台。从 2026.12.29 版本起，它的 Outlook 页面会列出未读消息已被 retention 删除的消费者组，以及一天之内将要丢消息的组（如果 retention 较短，则提前量为其四分之一）。落后或正在丢消息的组每小时查询一次，每个集群每次最多 200 个，其他组每天一次。Kafka Streams 的组不检查，在两次查询之间丢了消息又继续前进的组不会出现在列表里。关于这个数字本身，见[为什么 lag 只是估算值](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)；其他功能见 [Kafka 指南](/zh/guide/kafka)。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是其各自所有者的商标。Rahdar 与它们没有隶属关系，也未获得其认可。</small>
