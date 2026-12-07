---
title: "仪表盘"
seoTitle: "仪表盘：跨集群查看消息中间件状态 | Rahdar"
titleTemplate: "消息中间件跨集群仪表盘 | Rahdar"
description: "在一个页面查看所有 Kafka、RabbitMQ 和 Artemis 集群中需要处理的问题，并排对比集群，按名称查找主题、地址、队列或消费组，全程不向 Broker 发送请求。"
---

# 仪表盘 {#the-dashboard}

仪表盘是登录后的第一个页面，告诉你应该先打开哪个集群，不管你管理的是 1 个 Broker 还是 20 个。页面读取的是 Rahdar 抓取后已存储的数据，所以打开它不会向任何 Broker 发送请求。标签页可见时，页面每 15 秒刷新一次，并显示上次更新的时间。

页面上的所有内容都只限于你有权查看的范围。你无权访问的集群不会出现在页面的任何位置，总数和列表也只统计你有权读取的订阅与目标。

## 需要处理的问题 {#needs-attention}

第一个列表是现在就需要有人处理的事项：

- 集群上**正在触发的告警**（Alerts firing），并显示数量。点击 *Open* 会进入该集群的 Alerts 页面。
- **无法连接**（Unreachable）的集群，即没有任何节点应答，并显示最后一次有应答的时间。
- **降级**（Degraded）或严重（critical）但仍有应答的集群，用文字说明原因。
- 等你决定的**审批**（Approvals）。点击 *Open* 会进入被挂起的操作。

只有在读取完所有集群之后，才会显示“Nothing needs attention”。如果某个集群读取失败，列表会改为指明是哪一个。

## 汇总数据 {#totals}

七个卡片用数字呈现整个全局视图（estate）：

| 卡片 | 统计内容 |
| --- | --- |
| **Clusters** | 你有权查看的集群数，以及其中处于 OK、Degraded、Critical、Unknown 和 Unreachable 状态的数量。 |
| **Nodes reachable** | 有应答的节点数，例如“11 of 12”，以及无应答的数量。 |
| **Backlog** | 你的订阅中等待处理的消息数。 |
| **In flight** | 已投递但尚未确认的消息数。 |
| **Consumers** | 各集群上已连接的消费者数。 |
| **Dead letters** | 死信目标中的消息数。 |
| **Firing alerts** | 当前正在触发的告警数，以及涉及的集群数。告警关闭时显示 *Off*，缺少 `alert:read` 权限时显示 *Withheld*。 |

每个数字都会说明它是**精确值**（exact）还是**估算值**（estimate），以及原因。有集群读取失败时，或积压量本身就是估算值时（例如 Kafka 消费组中有分区没有已提交的 offset），总数就是估算值。估算值用 ≈ 标记，下方有一行以“Estimate:”开头的说明，写明原因。无法读取的数字显示 *Unavailable*，绝不显示 0。

如果某个系统不报告某项数字，页面会在该数字下注明，而不是按 0 计入。In flight 会显示“Excludes N clusters whose system does not report messages in flight”，Dead letters 会显示“Excludes N clusters whose system keeps no default dead-letter destinations”。

## 集群 {#clusters}

集群按系统分组。每一行显示：

- 健康状态及其原因；
- 可连接节点数和节点总数；
- 积压量；
- 在途消息数；
- 消费者数；
- 死信数（仅限有死信机制的系统）；
- 正在触发的告警数；
- 过去一小时新增消息数的迷你趋势图。

最近一次读取已经过时的集群会保留原有数字，并标为过期，同时显示数据距今多久。Rahdar 没有采样数据的时段，趋势图会留出空缺。如果你只能读取该集群的部分订阅，趋势图不会显示，因为集群的速率无法按队列拆分。

## 积压最多、停滞的订阅与最近变更 {#top-backlogs-stalled-subscriptions-recent-changes}

仪表盘还有三个列表：

- **Top backlogs** 列出所有集群中积压最深的订阅。
- **Stalled subscriptions** 列出消费者已停止消费消息的订阅，以及有消息却没有消费者的订阅。
- **Recent changes** 列出最近经过审计的操作，来自你有权读取审计记录的集群。点击任一条目，会在对应集群的审计中打开该事件。

## 跨集群查找 {#find-across-clusters}

在任意页面按 **⌘ K** / **Ctrl K**，或点击仪表盘上的 **Find across clusters**，然后至少输入两个字符。搜索范围覆盖你可见集群上的所有目标（主题、地址、exchange）和订阅（队列、消费组）。新建的名称会在一分钟内出现在搜索结果中。

## 全局视图的 Subscriptions {#the-estate-s-subscriptions}

跨集群的全部订阅表格现在是独立页面：全局视图侧边栏 Messaging 下的 **Subscriptions**。它的筛选条件、集群、排序和页码都保存在地址中，形如 `/subscriptions?q=…`。

## API 与助手 {#for-the-api-and-the-assistant}

`GET /api/v1/estate/overview` 用一次有上限的响应返回整个页面的数据。`GET /api/v1/estate/find?q=…` 是搜索接口。助手通过 `estate_overview` 工具读取同一份概览。参见 [API](/zh/guide/api) 和 [助手](/zh/guide/mcp)。
