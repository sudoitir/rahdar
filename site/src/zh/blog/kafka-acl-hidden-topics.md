---
title: "Kafka ACL 与看不见的 topic：列表为什么会少东西"
description: "账号没有 Describe 权限时，Kafka 会把对应的 topic、消费者组和事务从列表里去掉，而且不报错。本文在 Kafka 4.4 上逐项去掉权限，记录哪些内容会消失、哪些会报错，以及该授予什么。"
date: 2026-12-31
author: Mahdi Amirabdollahi
tags:
  - kafka
  - acl
  - security
  - operations
image: /blog/kafka-acl-hidden-topics/lag-with-a-hidden-topic.webp
---

# Kafka ACL 与看不见的 topic：列表为什么会少东西 {#kafka-acls-and-hidden-topics-why-lists-look-complete}

如果 Kafka 账号无权查看某个 topic、消费者组或事务 ID，broker 会直接把它从列表里去掉，不返回任何错误。列表变短甚至变空，命令的退出码仍然是 0。想看到全部内容，监控账号需要对所有 topic、所有组、所有事务 ID 以及集群本身拥有 `Describe` 权限。

topic 列表里少一行，影响还不大。同样的规则也会让消费者组的 lag 变少，还可能让一个消费者一直运行，却什么也读不到。

2026 年 12 月 24 日，我在单个 `apache/kafka:4.4.0` broker 上做了测试，使用 `StandardAuthorizer`，开始时没有任何 ACL。我先给每个账号授予所需的权限，再逐项去掉。输出有删减。

## 各类客户端需要什么权限 {#what-each-client-needs}

| 客户端 | 权限 | 缺少时的错误 |
| --- | --- | --- |
| 生产者 | topic 的 `Write` | `TopicAuthorizationException` |
| 幂等生产者（默认） | 同上 | 同上，有一个例外，见下文 |
| 事务生产者 | topic 和事务 ID 的 `Write` | `initTransactions` 抛出 `TransactionalIdAuthorizationException` |
| 事务生产者，同时提交消费偏移量 | 另需组和源 topic 的 `Read` | `GroupAuthorizationException`；缺 topic 权限时是普通的 `KafkaException` |
| 消费者组 | topic 和组的 `Read` | `TopicAuthorizationException` 或 `GroupAuthorizationException` |
| 共享组（share group） | topic 和组的 `Read` | 同样是这两种 |
| 监控 | topic、组、事务 ID 和集群的 `Describe`，topic 和集群的 `DescribeConfigs` | 往往没有错误 |

`Read` 和 `Write` 已经包含 `Describe`，应用不需要再单独授予。反过来不行：组上只有 `Describe` 而没有 `Read` 时，普通消费者和共享消费者都被拒绝。

有三种错误容易把人引到错误的方向：

- 幂等生产者对 topic 只有 `Describe`，并且对任何 topic 都没有 `Write`，得到的是 `ClusterAuthorizationException: Cluster authorization failed.` 解决办法是授予 topic 的 `Write`。从 Kafka 2.8 的 [KIP-679](https://cwiki.apache.org/confluence/display/KAFKA/KIP-679%3A+Producer+will+enable+the+strongest+delivery+guarantee+by+default) 起，不再需要旧的 `IdempotentWrite` 权限。
- 生产者对一个尚不存在的 topic 有 `Write`，得到 `Not authorized to access topics: [newtopic]`。它缺的其实是 `Create`。
- 事务提交偏移量时缺少源 topic 的 `Read`，报错是 `Unexpected error in TxnOffsetCommitResponse: Topic authorization failed.`，里面没有 topic 名。

所以应用大多会明确报错，监控账号则不会。

## 缺少权限会隐藏什么 {#what-a-missing-right-hides}

| 缺少的权限 | 悄悄消失的内容 | broker 的 authorizer 日志 |
| --- | --- | --- |
| topic 的 `Describe` | `kafka-topics.sh --list` 和 `kafka-get-offsets.sh` 里的这个 topic | 列表操作没有记录 |
| | 消费者组或共享组 lag 中它的行 | 有 |
| | `kafka-transactions.sh describe` 中它的分区 | 有 |
| | 按模式订阅的消费者看不到这个 topic | 没有 |
| 组的 `Describe`，且没有集群的 `Describe` | 所有组列表里的这个组 | 没有 |
| 事务 ID 的 `Describe` | `kafka-transactions.sh list` 里的这个事务 | 每个被隐藏的 ID 一行 |

日志一列对应镜像自带的日志配置，它把被拒绝的请求写进 `kafka-authorizer.log`。topic 或组从列表里被去掉时，这里不会留下任何记录，所以查这份日志并不能发现列表不完整。

缺少其他权限时会报错。没有集群的 `Describe`，`kafka-acls.sh --list`、`kafka-log-dirs.sh`、`kafka-metadata-quorum.sh` 和 `kafka-reassign-partitions.sh --list` 都返回 `ClusterAuthorizationException`。没有 topic 的 `DescribeConfigs`，即使账号可以查看这个 topic，`kafka-topics.sh --describe` 也会整体失败。

## 少了一行的 lag {#the-lag-that-lost-a-row}

`billing` 组读取两个 topic。权限齐全时：

```bash
kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --command-config mon.properties --describe --group billing
```

```text
GROUP    TOPIC    PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
billing  orders   0          5               20              15
billing  payroll  0          5               11              6
```

然后我把所有 topic 的 `Describe` 换成只对 `orders` 的 `Describe`，再执行同一条命令：

```text
GROUP    TOPIC    PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
billing  orders   0          5               20              15
```

![同一条 kafka-consumer-groups 命令在账号失去 payroll 的 Describe 权限前后的输出：之前两行，lag 为 15 和 6；之后只有一行，lag 为 15；两次退出码都是 0](/blog/kafka-acl-hidden-topics/lag-with-a-hidden-topic.webp)

lag 合计从 21 变成 15，没有任何报错。不要依赖退出码：这个工具即使直接被拒绝，退出码也是 0。如果 lag exporter 用的是同一个 Admin API 调用 `listConsumerGroupOffsets`，拿到的也是这份缺行的结果。要是卡住的恰好是 `payroll`，告警就不会响。这个数字本身的含义，见 [Kafka 消费者 lag 是估算值](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)。

共享组同样会少一行。一个写入了两个 topic 的未完成事务也是如此，下面第一行没有 `payroll` 的 `Describe`，第二行有：

```text
TransactionalId  TransactionState  TopicPartitions
settle-1         Ongoing           orders-0
settle-1         Ongoing           payroll-0,orders-0
```

有一种情况会报错。如果组使用较新的 `consumer` 重平衡协议，并且有在线成员分到了被隐藏的 topic，查看这个组时会得到错误：

```text
TopicAuthorizationException: The group has described topic(s) that the client is not authorized to describe.
```

使用 classic 协议的在线组没有这个错误。成员的分配里仍然能看到 `payroll-0`，但 `payroll` 的偏移量不见了。

## 什么也读不到的模式订阅 {#a-pattern-subscription-that-reads-nothing}

消费者如果指名订阅一个无权读取的 topic，会因 `TopicAuthorizationException` 停下。按模式订阅则不会。下面这个账号对组和 `orders` 有 `Read`，对 `payroll` 没有任何权限：

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --command-config cons.properties --include 'payr.*' \
  --group reports --from-beginning --timeout-ms 8000
```

```text
org.apache.kafka.common.errors.TimeoutException
Processed a total of 0 messages
```

出现超时只是因为我设置了超时时间。没有设置的服务会一直轮询，也正常加入了组，看上去一切健康。authorizer 日志里同样没有记录。授予 `payroll` 的 `Read` 之后，同一条命令读到了 10 条记录。

classic 协议和 `consumer` 协议的结果相同，由 broker 端匹配模式时也一样。用 `orders|payroll` 时，它只读了 `orders`，完全没有提到另一个。如果账号对匹配的 topic 有 `Describe` 但没有 `Read`，消费者会报错，并给出 topic 名。

## 当“不存在”其实是“无权查看” {#when-does-not-exist-means-not-allowed}

直接按名称查询被隐藏的 topic，有两个工具会说它不存在：

```text
$ kafka-topics.sh ... --describe --topic payroll
Error while executing topic command : Topic 'payroll' does not exist as expected

$ kafka-configs.sh ... --describe --topic payroll
The topic 'payroll' doesn't exist and doesn't have dynamic config.
```

broker 并没有这样说。通过 Admin API，`describeTopics` 对 `payroll` 返回 `TopicAuthorizationException`，对一个没人用过的名称也返回完全相同的错误。这很合理，因为 broker 不应该向无权查看的人确认某个名称是否存在。但不要因为工具说 topic 不存在，就去创建或删除什么。[删除 topic 之前](/zh/blog/2026-12-delete-kafka-topic-safely)查看的消费者组列表也要同样小心。

## 对组来说，集群的 Describe 不够 {#describe-on-the-cluster-is-not-enough-for-groups}

有了集群的 `Describe`，不管组权限如何，所有组都会列出来，但详情仍然被拒绝：

```text
GroupAuthorizationException: FindCoordinator request for groupId `CoordinatorKey(idValue='billing', type=GROUP)` failed due to authorization failure
```

加上 `--all-groups` 时，命令在第一次被拒绝时就停下，一个组也没有输出。

反过来的情况才是没有提示的。只有 `billing` 组的 `Describe`、没有集群的 `Describe` 时，`--list` 和 `--all-groups` 只显示 `billing`，看不出还有其他组。

## 如何检查自己的账号 {#how-to-check-your-own-account}

查询一个没人使用的名称。能查看所有 topic 的账号会得知它不存在，其他账号会被拒绝。

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --command-config mon.properties --topic nobody-uses-this --partition 0 \
  --command-property allow.auto.create.topics=false --timeout-ms 3000 2>&1 \
  | grep -o 'nobody-uses-this=[A-Z_]*' | sort -u
```

| 结果 | 含义 |
| --- | --- |
| `UNKNOWN_TOPIC_OR_PARTITION` | 账号总体上可以查看 topic |
| `TOPIC_AUTHORIZATION_FAILED` | topic 列表可能不完整 |

请保留 `allow.auto.create.topics=false`，否则这次检查可能会把 topic 创建出来。检查组时，执行 `kafka-consumer-groups.sh --describe --group nobody-uses-this`，看返回的是 `GroupIdNotFoundException` 还是 `GroupAuthorizationException`。检查事务时，`kafka-transactions.sh describe --transactional-id nobody-uses-this` 会说明是找不到这个 ID，还是授权失败。

这个办法有一个盲区。我允许对所有 topic 执行 `Describe`，只对 `payroll` 设置拒绝，结果仍然是 `UNKNOWN_TOPIC_OR_PARTITION`，而列表里没有 `payroll`。

拥有集群 `Describe` 的账号还可以对比名称。日志目录的结果不按 topic 权限过滤，所以 topic 列表里没有的 `payroll` 在这里出现了：

```bash
kafka-log-dirs.sh --bootstrap-server localhost:9092 \
  --command-config mon.properties --describe \
  | grep -o '"partition":"[^"]*"' | cut -d'"' -f4 | sed 's/-[0-9]*$//' | sort -u
```

反过来看，集群的 `Describe` 会暴露所有 topic 和组的名称。不该知道这些名称的账号，不要授予它。

## 授权命令 {#commands-to-grant}

对于监控账号，在我的测试中，下面四条命令让列表变完整：

```bash
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --operation DescribeConfigs --topic '*'
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --group '*'
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --transactional-id '*'
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --operation DescribeConfigs --cluster
```

它们都不允许读取消息。查找悬挂事务还需要更多权限：在账号获得 topic 的 `Read` 之前，`describe-producers` 和 `find-hanging` 都被拒绝，而 `Read` 会让账号能读到消息内容。

**执行之前，先查看 `allow.everyone.if.no.acl.found`。** 如果它是 `true`，没有 ACL 的 topic 和组对所有人开放，而针对 `'*'` 的第一条规则会让它们全部不再开放。我在另一个 broker 上试过：执行 topic 那条命令后，原本能写入 `orders` 的生产者收到 `TopicAuthorizationException`，另一个账号的 topic 列表变成了空的；执行组那条命令后，原本能读取的消费者收到 `GroupAuthorizationException`。在这样的集群上，要先给应用配好各自的规则。

对于应用，工具自带的快捷选项足以应付常见情况：

```bash
# producer, idempotent or not
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:app --producer --topic orders
# transactional producer
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:app --producer --topic orders --transactional-id tx1
# consumer group or share group
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:app --consumer --topic orders --group billing
```

`--producer` 还会授予 topic 的 `Create`。如果 topic 由别处统一创建，请改用 `--operation Write`。需要提交消费偏移量的事务生产者，还要执行第三条命令。每种请求所需权限的完整列表见 [Kafka 文档](https://kafka.apache.org/44/security/authorization-and-acls/)。

## 没有测试的内容 {#what-i-did-not-test}

所有测试都在单个 4.4.0 broker 上进行，使用 SASL/PLAIN。我没有测试更早的 broker 版本、`StandardAuthorizer` 以外的 authorizer、托管服务、Kafka Streams 和 Kafka Connect。客户端的结果来自一个使用 4.4.0 客户端的小型 Java 程序，其他客户端库的错误文字可能不同。

## Rahdar 目前的情况 {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) 是面向 Kafka、RabbitMQ、ActiveMQ Classic 和 Artemis 的开源控制台。它像上面的检查一样，向 broker 查询一个没人使用的名称；如果某个列表可能不完整，就在列表上方提示，并说明该授予什么权限。提示用的是“可能”，因为只能看到授权内容的账号，看到的也许已经是全部。每个列表需要哪些权限，见 [Kafka 指南](/zh/guide/kafka#what-the-account-cannot-see)。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是各自所有者的商标。Rahdar 与它们没有隶属关系，也未获其认可。</small>
