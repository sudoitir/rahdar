---
title: "消息迁移"
seoTitle: "消息迁移：跨节点、跨集群移动或复制消息 | Rahdar"
description: "把消息从一个队列移动或复制到另一个节点或另一个集群的队列，可按 ID、selector 或整队列选取。迁移前先检查目标，运行中可停止、恢复或退回。"
---

# 消息迁移 {#message-transfer}

Artemis 只能在同一个 broker 内的队列之间移动消息，不能把消息移到*另一个* broker 的队列。要做到这一点，要么在 `broker.xml` 里声明一个会持续运行的桥接（bridge），要么自己写一个消费者。凌晨 3 点遇到“这 12,000 条消息应该放到另一个集群上，只搬一次”的时候，这两种办法都不是运维想要的。

消息迁移就是这个“只搬一次”的操作。它把选中的消息从一个队列移动或复制到同一集群另一个节点上的队列，或另一个已注册集群上的队列。整个过程是一次运行（run），你可以观察、停止、恢复，也可以撤销。

## 能做什么 {#what-it-can-do}

| | |
|---|---|
| **移动（Move）** | 消息离开源队列，到达目标队列。 |
| **复制（Copy）** | 源队列保持不变，目标队列收到一份完整的副本。 |
| **重新分配到某个节点（Redistribute to a node）** | 把消息移到同一集群另一个在线节点上的*同名*队列，适用于集群队列的积压集中在某一个节点上的情况。 |

迁移的对象就是 Messages 页面当前选中的内容：你勾选的行、筛选框里 selector 匹配的所有消息，或者整个队列。**Transfer…** 和 **Redistribute to node…** 在该页面的 **Actions** 菜单里。

## 移动如何保证消息不丢 {#how-a-move-keeps-the-messages-safe}

移动不是“先读出来再发送”。Rahdar 从不持有消息的唯一副本：

1. **暂存（Staging）。** 源 broker 把选中的消息分块移入它自己的一个持久队列：`rahdar.transfer.<run id>`。这一步是 broker 自己的原子操作。此时消息已经离开源队列，但仍在源 broker 上。
2. **中继（Relay）。** Rahdar 通过 Core 协议从暂存队列取出一批消息，在一个事务里发送到目标。先提交目标端事务，再确认源端消息。两步之间如果崩溃，这一批会被重新投递，而目标端的 duplicate-id 缓存会丢弃已经收到的消息，因为每条消息都带有 `_AMQ_DUPL_ID = rahdar:<run id>:<source message id>`。
3. **清理（Cleanup）。** 暂存队列清空后，Rahdar 删除暂存队列，以及它添加的 address 设置。

所以中断的运行不会丢任何消息。它会变成 **Interrupted** 状态，消息仍留在源 broker 上，你可以选择 **Resume**（恢复）或 **Return to source**（退回源队列）。

复制不需要暂存：Rahdar 浏览源队列（这不会改动源队列），并记录已经复制的 ID，所以恢复运行时不会重复复制。

同一节点上两个队列之间的移动会跳过以上全部步骤，直接分块调用 broker 自己的 `moveMessages`。

### 冻结的选择范围 {#frozen-selection}

一次运行的选择范围在你预览的那一刻就固定下来（`AMQTimestamp <= t0`）。运行期间新到达的消息不在其中，所以即使源队列还有生产者在写入，迁移也会结束。

### 大队列 {#large-queues}

Rahdar 不会把整个队列加载进内存。只有暂存队列里的消息少于两倍批大小时才会补充，所以移动一百万条消息时，每次只暂存几百条。每次 broker 调用都经过与 Rahdar 其他部分相同的按节点限流器，每次运行的速率上限（每秒消息数）也可以配置。

## 预览会检查什么 {#what-the-preview-checks}

在你确认之前，不会碰任何 broker。预览会读取目标，并用文字说明它发现了什么。检查结果分三类：

- **Refused（拒绝）**：迁移不会执行。例如目标在队列满时丢弃消息（`address-full-policy=DROP`）；目标队列带有 filter，会悄悄丢掉到达的消息；ring 队列容量小于选中的消息数；目标是 backup 节点；目标空间或磁盘不足；目标 broker 关闭了自动创建，而队列不存在；或者目标就是源队列本身。
- **Needs your acknowledgement（需要你确认）**：可以运行，但你应该知道风险。例如 last-value 队列会按 key 合并消息；目标的 duplicate-id 缓存未开启或未持久化；目标没有消费者但开启了 redistribution；目标空间紧张。
- **Could not be checked（无法检查）**：某个节点没有响应。这种情况会明确标为未知，绝不算作通过。

如果某个 `broker.xml` 设置能解决某项检查结果，预览会给出确切的配置片段。

移动，以及任何超过安全上限的迁移，都要输入源队列的名称才能启动。

## 观察一次运行 {#watching-a-run}

`Clusters → Messaging → Transfers` 列出该集群作为源或目标的所有运行。单次运行的页面会显示整条流水线 **Selected → Held in staging → Delivered**、速率和剩余时间估算、两端各节点的结果，以及两个集群上审计记录的链接。

| 状态 | 含义 |
|---|---|
| **Running** | 正在中继批次。 |
| **Waiting for the target to have room** | 目标 address 或其磁盘超过了容量阈值。运行会轮询并在有空间后自动继续；等待超过 Capacity wait 设置的时长则停止。 |
| **Succeeded** | 所有选中的消息都已迁移。 |
| **Partial** | 部分选中的消息无法取出，例如正在投递给消费者、属于定时消息，或已经不存在。会显示具体数量，不会被悄悄吞掉。 |
| **Stopped** / **Interrupted** / **Failed** | 可恢复。暂存队列里的消息仍在源 broker 上。 |
| **Returned** | 暂存的消息已退回源队列，暂存队列也已删除。 |

**Stop** 会让正在传输的那一批完成。**Resume** 从停止的位置继续。**Return to source** 把仍在暂存的所有消息移回源队列。已经送达目标的消息会留在目标，对话框会在你输入队列名之前说明这一点。

如果 Rahdar 丢失了某次运行的记录（例如从备份恢复之后），Transfers 页面会把没有对应运行的 `rahdar.transfer.*` 队列列为 **staging with no run**，并提供退回操作。不会有消息被悄悄遗留。

## 目标会收到什么 {#what-the-target-receives}

无论消息体是什么类型，都会原样复制，大消息通过磁盘流式传输，不占用内存。优先级、过期时间、时间戳、user id、group id、correlation id、reply-to 以及所有应用属性都会带过去。broker 内部的记账信息（`_AMQ_ORIG_*`、路由和投递计数相关的头）不会带过去。所有消息到达目标时都是持久的，包括原本非持久的消息：消息是在事务里到达目标的，而事务中的消息在 broker 重启后依然存在。

迁移会额外添加五个属性，方便追溯消息来源：`_rahdar_transfer_run`、`_rahdar_orig_message_id`、`_rahdar_orig_cluster`、`_rahdar_orig_node`、`_rahdar_orig_queue`。

移动时，broker 本身在移动中会清除的过期时间同样会被清除；复制则保留过期时间。通过 AMQP、MQTT 或 STOMP 发布的消息，到达时是它的 Core 转换形式，预览里会说明这一点。

## broker 需要什么 {#what-the-broker-needs}

两端都需要 **Core 连接**（`tcp://…`），只有 Jolokia 不够，因为中继使用的是 Core 客户端。源 broker 还要允许 Rahdar 的管理用户创建和使用暂存命名空间：

```xml
<security-setting match="rahdar.transfer.#">
  <permission type="createAddress"      roles="amq"/>
  <permission type="deleteAddress"      roles="amq"/>
  <permission type="createDurableQueue" roles="amq"/>
  <permission type="deleteDurableQueue" roles="amq"/>
  <permission type="send"               roles="amq"/>
  <permission type="consume"            roles="amq"/>
  <permission type="browse"             roles="amq"/>
</security-setting>
```

暂存队列被拒绝的那一刻，Rahdar 会直接显示这段配置，不需要你先找到这一页。

## 权限 {#permissions}

| 操作 | 需要 |
|---|---|
| Move | 源集群上的 `message:move` **以及**目标上的 `message:send` |
| Copy | 源集群上的 `message:read` **以及**目标上的 `message:send` |
| Return to source | 源集群上的 `message:move` |

你无权发送消息的集群仍会列在对话框里，但呈禁用状态并注明原因。你完全无权查看的目标集群，则表现得像不存在一样。每一批传输之前都会重新检查权限，所以运行途中被撤销的授权会让运行停止，并说明原因。

## 设置 {#settings}

在 **Settings → Message transfer** 下：

| 设置 | 含义 |
|---|---|
| Batch size | 每个中继事务的消息数。移动时，源队列之外最多暂存这个数量的两倍。 |
| Messages per second | 单次运行的速率上限。 |
| Concurrent runs | 所有集群上同时执行的运行数上限。 |
| Capacity threshold (%) | 目标占用到多满时，运行开始等待。 |
| Capacity wait | 目标已满时，运行等待多久后停止。 |

## 相关阅读 {#see-also}

- [ADR-0097](/reference/adr/0097-cross-broker-transfer-is-a-staged-deduplicated-relay)（英文）：为什么迁移是带暂存和去重的中继。
- [ADR-0098](/reference/adr/0098-per-cluster-core-tls-through-an-sslcontextfactory)（英文）：如何同时连接使用不同证书颁发机构的两个集群。
