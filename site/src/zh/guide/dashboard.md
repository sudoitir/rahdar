---
title: "仪表盘"
seoTitle: "仪表盘：跨集群查看消息中间件状态 | Rahdar"
titleTemplate: "消息中间件跨集群仪表盘 | Rahdar"
description: "在一个页面查看所有 Kafka、RabbitMQ 和 Artemis 集群中需要处理的问题，并排对比集群，按名称查找主题、地址、队列或消费组，全程不向 Broker 发送请求。"
---

# 仪表盘 {#the-dashboard}

仪表盘是登录后的第一个页面，告诉你应该先打开哪个集群，不管你管理的是 1 个 Broker 还是 20 个。页面读取的是 Rahdar 抓取后已存储的数据，所以打开它不会向任何 Broker 发送请求。标签页可见时，页面每 15 秒刷新一次。

页面上的所有内容都只限于你有权查看的范围。你无权访问的集群不会出现在页面的任何位置，总数和列表也只统计你有权读取的订阅与目标。

## 页面开头 {#what-it-opens-with}

开头一句话先说最严重的问题：先是严重状态的集群（例如 split brain），再是无应答的节点，然后是订阅。“artemis-b2 has not answered for 7 min”是精确时间。“for at least 7 min”表示 Rahdar 发现节点无应答时，没有看到它何时开始。点击名称会打开该去查看的位置。

只有读取完所有集群并且都正常时，才会显示“All 4 clusters are healthy.”。读取失败、对你隐藏或被略去的内容，会用小字写在这句话下面。

## 通道 {#the-lanes}

每一行是一条通道：消息从起点进入，在中间等待，从终点离开。中间部分按十的幂分格，每一格是前一格的十倍。

- 最大的通道是增长最快的问题订阅。
- 它下面的行是其他需要你处理的订阅：有告警在触发，或者有消息在等待却没有人消费。
- **New dead letters** 排在它们之后：过去 24 小时内，有消息进入了 Artemis 或 ActiveMQ Classic 存放死信的队列。没有新死信时，这样的队列不需要处理，存放过期消息的队列也一样。超过 [100,000 条消息](/zh/guide/configuration#consumer-health)后，它会重新被视为问题。在任何系统上，都可以[为单个队列设置这个数量](/zh/guide/configuration#consumer-health)。
- **Clusters** 中每个集群一条通道，显示每秒流入和流出的消息、等待中的消息，以及有多少节点应答。速率处显示圆点，表示该系统不报告速率。

窗口较窄或放大到 200% 时，每行会变成两行，并保留所有数字。

## 数字有多可靠 {#how-sure-a-figure-is}

| 显示 | 含义 |
| --- | --- |
| **12,400** | 精确值。 |
| **≈ 12,400** | 估算值，例如 Kafka 的 lag。 |
| **≥ 12,400** | 至少这么多：未应答的节点没有计入。 |
| **Unavailable**、**Unknown** | 无法读取，绝不写成 0。 |
| **Withheld** | 你的账户无权读取全部内容。 |

带虚线的数字可以点开查看原因。

## 随时间变化 {#over-time}

**Messages a second** 和 **Messages waiting** 显示你选择的时间范围，从 15 分钟到 13 个月。点开“3 of 4 clusters”可以看到未计入的集群名称及各自的原因。只有两者统计的是相同的集群时，等待消息的曲线才会连到当前总数。画斜线的时段没有采样数据。

## 其他等待与发生的事件 {#also-waiting-and-what-happened}

- **Also waiting** 列出上面通道没有显示的最大积压，以及各自的状态：增长、消退、暂停或平稳，或者 **Dead letters**、**Expired**。
- **What happened** 列出告警、无应答的节点和人员所做的更改，最新的在前。点击更改会在对应集群的审计中打开。

## 看板（Boards） {#boards}

侧边栏 Overview 下的 **Boards** 把指标并排放在一起：图表、单个数字、排行和正在触发的告警，范围可以是所有集群，也可以是你选择的集群。一开始就有一个涵盖所有集群的看板，每种消息系统也各有一个。复制一个再修改，或者自己新建。

![名为 Payments on call 的看板：以数字显示等待中的消息（带警告）、每秒流入与流出，以及一个队列的消费者数；两张按订阅划分的图表，标出告警开始和有人做出更改的时刻；下方是积压最大的队列和正在触发的告警。](/img/readme/board-light.webp)

- 面板可以与之前的时段对比，并在达到你设定的界限时变为警告或严重。
- 三角形标出告警开始的时刻，在只涉及一个集群的图表上，菱形标出有人做出更改的时刻。点击标记即可打开。
- 在图表上拖动，可以为整个看板选择那段时间。
- 仪表盘或 Metrics 图表上的 **Add to a board** 会把图表放到你的某个看板上。
- 看板可以只供自己使用，也可以与团队或所有人共享。打开它的人只能看到自己有权读取的内容。

## Outlook {#outlook}

**Outlook** 列出如果没有人处理就会丢失或耗尽的内容，最严重的在前：

![Outlook：如果没有人处理，将会丢失或耗尽的内容。一个消费组的记录未读就被删除，另一个的记录可能在 9 小时内过期，两个节点的存储何时会占满，以及 Rahdar 自己的数据库。](/img/readme/outlook-light.webp)

- 消费组还没读取就被保留策略删除的 Kafka 记录，以及可能接着被删除的记录。
- 按目前的减少速度，存储会在 90 天内占满的节点。
- Rahdar 自己的数据库，仅对有权查看 Administration 中 Data 的人显示。

无法判断的内容会在列表上方计数，所以空列表不会被误认为一切正常。

## 跨集群查找 {#find-across-clusters}

在任意页面按 **⌘ K** / **Ctrl K**，然后至少输入两个字符。搜索范围覆盖你可见集群上的所有目标（主题、地址、exchange）和订阅（队列、消费组）。新建的名称会在一分钟内出现在搜索结果中。

## 全局视图的 Subscriptions {#the-estate-s-subscriptions}

跨集群的全部订阅表格现在是独立页面：全局视图侧边栏 Messaging 下的 **Subscriptions**。它的筛选条件、集群、排序和页码都保存在地址中，形如 `/subscriptions?q=…`。

## Catalog {#the-catalog}

Messaging 下的 **Catalog** 列出你有权读取的所有主题、队列、exchange 和消费组，以及各自的用途、标签和所属团队。可以按文本、所属团队、标签或集群筛选。在 Owner 中选择 **No owner**，可以找出没有团队负责的资源。

打开一个名称并选择 **Describe**，即可填写用途、添加链接和标签。这需要该资源的 `destination:update` 或 `subscription:update` 权限，更改会记入审计。说明保存在 Rahdar 中，不会改动 Broker。所属团队是[名称模式](/zh/guide/teams-and-permissions)覆盖该资源的团队。

说明属于该集群上的这个名称。删除主题或队列后说明仍会保留，再次创建同名资源时会重新显示。

## API 与助手 {#for-the-api-and-the-assistant}

`GET /api/v1/estate/overview` 用一次有上限的响应返回整个页面的数据。`GET /api/v1/estate/find?q=…` 是搜索接口，`GET /api/v1/estate/catalog` 返回 Catalog。助手通过 `estate_overview` 工具读取同一份概览。参见 [API](/zh/guide/api) 和 [助手](/zh/guide/mcp)。

## 相关文章 {#related-posts}

- [Kafka 消费者 lag](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)：它衡量什么，为什么带有 ≈。
- [Kafka 仪表盘](/zh/blog/2026-12-kafka-dashboard)：该看什么，以及 Kafka 无法告诉你什么。
- [ActiveMQ Artemis 仪表盘](/zh/blog/2026-12-artemis-dashboard)：live、backup 与脑裂。
- [ActiveMQ Classic 仪表盘](/zh/blog/2026-12-activemq-classic-dashboard)：几条死信怎样占满存储。
