---
title: "Message search"
seoTitle: "用 SQL 跨所有集群搜索消息 | Rahdar"
description: "用一条 SQL 查询跨所有你有权读取的 Kafka、RabbitMQ、ActiveMQ Classic 和 Artemis 集群搜索消息，运行前就会显示查询的代价。"
---

# Message search {#message-search}

Message search 用一条查询读取你有权读取的所有集群中的 Artemis 和 ActiveMQ Classic 队列、Kafka topic 和 RabbitMQ stream。消息索引和 capture 支持 Artemis、ActiveMQ Classic 和 RabbitMQ。完整列表见[各系统支持的功能](/zh/guide/supported-versions#features-by-system)。

![跨所有集群的 Message search：对所有名为 orders 的对象执行一次查询，显示每个集群的应答、按集群着色的匹配随时间分布，以及 Artemis 与 Kafka 的消息及其正文组成的同一个列表。](/img/readme/message-search-light.webp)

运维人员真正要问的往往是：*“订单 4471 去哪了？”* broker 回答不了。Artemis 和 ActiveMQ 的选择器只能看到消息头和应用属性，**看不到消息体**，而且一次只作用于一个节点上的一个队列。Kafka 和 RabbitMQ 则完全没有过滤。Message search 用一条查询跨所有集群的所有队列回答它：

```sql
SELECT * FROM * WHERE body->>'orderId' = '4471' LIMIT 50
```

## 页面 {#the-page}

按 **g** 再按 **w**，或在 estate 菜单中选择 **Message search** 打开。它属于 estate，不在某个集群之内，分为三个区域：查询、结果，以及在侧边显示一条消息的检查器。旧地址 `/clusters/<id>/sql` 会打开本页，并在查询中写入该集群的名字。查询保存在地址的 fragment 中，不会发送到服务器。打开链接只会让你审阅查询，不会运行它。

搜索一个集群需要它的 `message:read`。你看得到但读不了的集群会列出所需权限，并且不会被搜索。

### 范围 {#scope}

范围栏显示将要搜索什么：全部集群，或查询用 `cluster = 'prod-eu'`、`cluster IN (...)`、`system = 'kafka'` 指定的集群，以及会变成 `timestamp` 条件的时间范围。从列表中选择会为你写出条件，你自己写的条件也会更新列表。

### 结果 {#results}

每个集群用一个 chip 报告：完成、运行中、部分、失败、未搜索（原因：权限、预算、繁忙或已撤销）或不支持。有集群没有完成时，结果为 **Partial**，页面说明是哪个以及原因，并提供只重读失败集群的 **Retry failed**。结果使用与其他视图相同的表格，一行可在检查器中打开。带 `GROUP BY` 的 `COUNT(*)` 查询显示分组和直方图。

## 真正的方言，很小的子集 {#a-real-dialect-a-small-subset}

只有 `SELECT`。一个 `FROM`，以及 `WHERE`、`GROUP BY`、`ORDER BY` 和 `LIMIT`。没有 join、子查询、union 和 CTE，也无法表达任何修改。唯一的聚合是 `COUNT(*)`。查询先解析成语法树，再对固定的列表逐个节点校验；错误会标在出错的 token 上，附带原因，可能时还有建议。

### 各系统的 FROM 子句 {#the-from-clause-per-system}

| 系统 | 通配符 | 说明 |
|---|---|---|
| Kafka | `*` 任意字符，`regex('...')` | 按 partition 和 offset 读取 topic 日志，不下推任何条件 |
| Artemis | `*` 一个词，`#` 任意个词 | broker 用选择器过滤 |
| ActiveMQ Classic | `*` 一段，`>` 其余全部 | broker 用选择器过滤。browse 每个队列最多返回 `maxBrowsePageSize` 条 |
| RabbitMQ | `*` 任意字符，`regex('...')` | 按 offset 读取 stream。classic 或 quorum 队列需要 capture 才能读取 |

前缀 `broker.` 读实时 broker，`index.` 读索引；不带前缀时，若所列队列都已 capture 就读索引，否则读 broker。

### 列 {#columns}

目标列（免费）：`cluster`、`system`、`subscription`、`destination`、`node`。在 Artemis 和 ActiveMQ Classic 上免费：`priority`、`durable`、`timestamp`、`expiration`、`size`、`jmsType`、`correlationId`、`groupId`、`userId`、`props.<name>`。仅 Kafka：`key`、`partition`、`timestamp_type`。Kafka 和 RabbitMQ stream：`offset`。`key`、`partition`、`offset` 可用于 `WHERE`、`SELECT` 和 `ORDER BY`；集群的消息没有该列时它为 `NULL`：`key = 'x'` 排除这些行，`key IS NULL` 保留它们。仅 RabbitMQ：`exchange`、`routing_key`。扫描：`body`、`body->>'path'`、`messageId`、`messageType`、`replyTo`。`cluster` 和 `system` 在到达 broker 之前就已解析。

## 运行前先看代价 {#what-a-query-costs-before-you-run-it}

顶层每个 `AND` 条件属于三类之一：**Target**（选择集群和队列，免费）、**Pushdown**（变成选择器，仅 Artemis 和 ActiveMQ Classic）、**Scan**（Rahdar 检查 broker 返回的每条消息）。编辑器下方的**代价行**会在运行前告诉你属于哪一类。每次搜索都在所有集群共享的预算内运行：

| 上限 | 默认值 | 设置 |
|---|---|---|
| 读取的队列和 topic | 50 | `rahdar.sql.max-targets` |
| 检查的消息 | 50,000 | `rahdar.sql.scan-cap` |
| 返回的行 | 2,000 | `rahdar.sql.max-rows` |
| 时间 | 30 s | `rahdar.sql.timeout` |
| 同时读取的集群 | 4 | `rahdar.sql.clusters-at-once` |
| 同一集群同时进行的搜索 | 3 | `rahdar.sql.permits-per-cluster` |

超出预算的查询会连同估算和上限一起被拒绝，绝不会被截断。读取中预算用完的集群为 **Partial**，尚未开始的为 **Not searched** 并说明原因。**Load next** 用新的预算读取下一个窗口。

## 示例 {#worked-examples}

```sql
SELECT * FROM * WHERE body->>'orderId' = '4471' LIMIT 50;
SELECT cluster, COUNT(*) FROM * WHERE timestamp > now() - INTERVAL '1 day' GROUP BY cluster;
SELECT * FROM "ORDER.*" WHERE priority > 4 AND durable = true LIMIT 200;
SELECT * FROM index."ORDER.*" WHERE MATCH (body) AGAINST ('"order 4471" -cancelled') ORDER BY match_rank DESC LIMIT 50;
```

## 编写、运行和停止 {#writing-running-and-stopping}

**Ctrl Enter** 运行，**Ctrl Shift Enter** 进行 tail，**Ctrl .** 停止。停止会关闭 stream 并释放对 broker 的读取；已到达的行会保留，页面会说明它们不是完整答案。**Escape** 从不停止查询。全部按键见 [Keyboard](/zh/guide/keyboard#message-search)。对你被屏蔽的字段设置条件会被拒绝，并指出字段和集群。

## 已保存的查询和历史 {#saved-queries-and-history}

**Queries**（按 **o**）有三个标签：**Saved**（私有，或与所有能打开 Message search 的人共享；查看者看不到的集群显示为 "(hidden cluster)"）、**History**（在服务器上保留 30 天，只有你自己可见）和 **Examples**。加载查询只会把它放进编辑器，不会运行。

## 可选的索引 {#the-optional-index}

消息索引按队列**自愿开启**，受保留期限制，可随时丢弃。它有两种填充方式：**Sampled**（一次 poll 看到了这条消息；在两次 poll 之间到达并被消费的消息不会被记录）和 **Captured**（队列路由过这条消息，无论是否被消费）。

## 各系统的 capture {#capture-per-system}

Capture 弥补 poll 留下的空白。它按队列开启并会改变 broker 上的路由，所以有自己的权限和页面：[Message capture](/zh/guide/message-capture)。在 Artemis 上是非独占的 divert，在 ActiveMQ Classic 上是镜像 topic 上的队列 `Consumer.rahdar-<name>.VirtualTopic.Mirror.<queue>`，在 RabbitMQ 上是绑定到与队列相同 exchange 的 stream。Kafka 不需要，因为日志本身会保留。RabbitMQ 上直接发布到 default exchange 的消息不会被 capture。

ActiveMQ Classic 需要 broker 把队列镜像到 topic。缺少镜像 topic 时 capture 会被拒绝，并给出要加入 `activemq.xml` 的内容：

```xml
<broker useMirroredQueues="true" ...>
  <destinationPolicy><policyMap><policyEntries>
    <policyEntry queue="Consumer.*.VirtualTopic.Mirror.>" producerFlowControl="false" memoryLimit="64mb"/>
  </policyEntries></policyMap></destinationPolicy>
</broker>
```

## 实时 tail {#the-live-tail}

tail 是一次 poll，绝不消费。范围是一个集群，或所有队列都从索引读取时才允许；每秒最多显示 50 行，并统计被压下的行数。页面会一直说明 tail 是 sampled 还是 captured。

## 对结果采取操作 {#acting-on-a-result}

不能，这是有意的。对结果的操作走普通的消息操作，它们已有 dry run、批量上限和审计。

## 审计和数据治理 {#audit-and-data-governance}

每次搜索产生一条审计事件，含脱敏后的文本、集群、目标和行数，每个集群另有一条事件。脱敏的细节见 [Data governance](/zh/guide/data-governance)。

## 决策 {#decisions}

- [ADR-0274](/reference/adr/0274-message-search-spans-the-estate)：跨 estate 的一次搜索（英文）
- [ADR-0058](/reference/adr/0058-sql-console-query-model)：方言、AST 校验、谓词拆分（英文）
- [ADR-0059](/reference/adr/0059-message-index-is-opt-in-and-disposable)：索引（英文）
- [ADR-0062](/reference/adr/0062-message-capture-is-a-divert-into-a-ring-bounded-queue)：capture（英文）

## 相关文章 {#related-posts}

- [死信队列](/zh/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis)：怎样查明消息为什么失败，以及怎样重放。
- [开发 broker 控制台的经验](/zh/blog/2026-12-lessons-building-a-broker-neutral-console)：为什么搜索在运行之前先说明代价。
