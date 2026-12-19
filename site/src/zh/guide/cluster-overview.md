---
title: 集群概览
seoTitle: "集群概览：健康状态、待处理事项和关键数字 | Rahdar"
description: "每个集群打开时的页面：健康状态、最先要处理的事项、会说明自己是否精确的关键数字、近期活动和节点，所有 broker 系统一致。"
---

# 集群概览（Overview） {#cluster-overview}

![一个 Artemis 集群的概览，其中一个节点宕机：集群结论与待处理项显示为两个标记，需要关注的告警与配置审查发现，从 7 个节点中的 5 个读取并标为下限的关键数字，以及系统自身的数字。](/img/readme/overview-light.webp)

集群打开时显示它的 **Overview**，即 **Observe** 的第一项。在 Artemis、Kafka、RabbitMQ 和 ActiveMQ Classic
上它的样子一致，从上到下回答五个问题：一切正常吗，我先处理什么，有多少消息在流动，刚刚发生了什么，是哪个节点。

你可以通过集群的地址、集群没有上次所在页面时的上下文切换器、搜索，或在集群的任意视图按 **g** 再按 **g** 到达这里。
打开它除了共用的拓扑读取外不会向 broker 发送任何请求，标签页可见时每 15 秒刷新一次。页头会写明数字的读取时间
（“as of 12:04”）。

## 各个部分 {#sections}

| 部分 | 告诉你什么 |
|---|---|
| **Health** | 一个结论（Healthy、Degraded、Critical、Unreachable、Not contacted yet 或 Unknown），多少节点有响应，这种状态持续了多久，以及用文字写出的原因。最多一个操作，例如 **Open Topology**，或凭据被拒绝时的连接设置。 |
| **Needs attention** | 最严重的在前，最多 20 项：正在触发的告警、配置检查的发现、停滞的订阅，以及系统自身的问题，例如离线分区。每行有严重程度、来源、说明、起始时间和 **Open**。 |
| **Key figures** | 先是共用的一行（有响应的节点、等待中的消息、处理中、消费者、每秒新增消息及旁边的最近一小时、死信、正在触发的告警），再是该系统自己的一行，例如 Kafka 的主题和分区。数字的名称链接到它背后的视图。 |
| **Recent activity** | 控制台的更改、告警的触发与恢复、broker 事件，最新的在前，并写明是谁做的，以及成功、失败还是部分成功。链接通向 Audit、Events 和 Alerts 中的完整列表。 |
| **Nodes** | 每个节点的名称、角色、状态、版本，以及它是否有响应。点击名称会在 Topology 中打开该节点。 |

## 数字如何说明自己有多可靠 {#how-a-figure-says-how-sure-it-is}

数字不会因为没读到就显示为 0。每个数字都会说明属于下面哪一种：

| 显示 | 含义 |
|---|---|
| **12,400** | 精确：直接从集群读取。 |
| **at least 12,400** | 估计值，下方写明原因：例如只有部分订阅上报了。 |
| **Not reported** | 系统没有提供，并写明原因：例如 RabbitMQ 不上报处理中的消息。 |
| **Withheld** | 你无权查看，并写明所需权限：例如 **Needs alert:read on this cluster**。 |
| **Unavailable** | 当前读取不到，并写明原因：例如还没有任何节点响应。 |

## 部分缺失与被隐藏的部分 {#partial-and-withheld-sections}

每个来源都有各自的时间限制，所以一个慢的来源不会拖住整个页面。缺了内容的部分会在你阅读的位置用一句话说明：
“Alerts did not answer within 1.5 s.”。关注列表为空但缺少某个来源时，会写
“Nothing reported needs attention, but this list is incomplete.”，而不是“Nothing needs attention.”。你无权读取的来源也以同样方式点名
（“Not shown: Alerts need alert:read on this cluster”），并且绝不按零计算。集群不具备的功能，例如 Kafka 上的配置检查，则根本不显示。

没有任何节点响应时，Health 显示 **Unreachable** 并写明最后一次响应的时间，所有数字显示 **Unavailable**；关注列表仍会显示
Rahdar 已经掌握的告警和发现。注册后 Rahdar 一直没连上的集群显示 **Not contacted yet**，并指向连接设置。

## 与 Topology、Metrics 和 Setup review 的关系 {#how-it-relates}

Overview 负责概括，另外三个是你动手处理的地方。

- **Topology** 展示东西在哪里：图、面板和表格。它使用同样的 Health 卡片、关键数字和关注列表，所以两处的结论读起来一样。
  集群处于 degraded 时，**Open Topology** 会带你过去。
- **Metrics** 展示数字在一段时间内如何变化。它的当前值使用同样的数字条，对未上报的数字用词也相同。
- **Setup review**（Artemis）保留它的发现、接受记录和 `broker.xml` 修复。它的顶部是同样的 Health 卡片，标题为 **Review**，
  显示未处理的数量。Overview 在 **Needs attention** 中显示它的发现，并链接过去。

集群页头里的 degraded 和 split-brain 提示不会在 Overview 和 Topology 上重复，因为 Health 卡片说的是同一件事；
在集群的其他视图上它们仍然保留。

设计记录在
[ADR-0272](/reference/adr/0272-a-cluster-opens-on-one-overview-assembled-from-neutral-sources)。
