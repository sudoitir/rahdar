---
title: 集群概览
seoTitle: "集群概览：健康状态、待处理事项和关键数字 | Rahdar"
description: "每个集群打开时的页面：健康状态、最先要处理的事项、会说明自己是否精确的关键数字、近期活动和节点，所有 broker 系统一致。"
---

# 集群概览（Overview） {#cluster-overview}

集群打开时显示它的 **Overview**，即 **Observe** 的第一项。在 Artemis、Kafka、RabbitMQ 和 ActiveMQ Classic
上它的样子一致，从上到下回答五个问题：一切正常吗，我先处理什么，有多少消息在流动，刚刚发生了什么，是哪个节点。

你可以通过集群的地址、集群没有上次所在页面时的上下文切换器、搜索，或在集群的任意视图按 **g** 再按 **g** 到达这里。
打开它除了共用的拓扑读取外不会向 broker 发送任何请求，标签页可见时每 15 秒刷新一次。一切正常时，第一行会写明数字的读取时间。

## 页面内容 {#sections}

| 部分 | 告诉你什么 |
|---|---|
| **第一行** | 当前最严重的问题及其持续时间，例如“artemis-b2 has not answered for 7 min”，以及该节点与同组节点的关系。只有全部读取完并且正常时，才会显示“eu-west-artemis is healthy.”。下面的小字写明哪些内容没读到或被隐藏，以及原因。 |
| **集群的通道** | 每秒流入、等待中和流出的消息，按十的幂分格。有颜色的部分是等待消息最多的问题订阅。 |
| **节点** | 每个提供服务的节点一条通道，刻度相同，备用节点写在它的名称下面。指针移上去会显示该节点上各订阅的消息。点击名称会在 Topology 中打开该节点。 |
| **其他需要处理的事项** | 在通道旁边：其他无响应的节点、正在触发的告警、停滞的订阅、新的死信、配置检查的发现，以及系统自身的问题。 |
| **Also waiting** | 最大的积压，每个都有自己的通道和状态，例如 **Clears in 55 min** 或 **Paused**。 |
| **Messages a second** | 最近一小时。不上报速率的系统在这里显示 **Messages waiting**。 |
| **What happened** | 告警、broker 事件和控制台更改，最新的在前，并写明是谁做的以及是否失败。链接通向 Audit、Events 和 Alerts。 |

## 数字如何说明自己有多可靠 {#how-a-figure-says-how-sure-it-is}

数字不会因为没读到就显示为 0。

| 显示 | 含义 |
|---|---|
| **12,400** | 精确。 |
| **≈ 12,400** | 估计值，例如 Kafka 的 lag。 |
| **≥ 12,400** | 至少这么多：有节点没有响应，或者有订阅不上报积压。速率也用同样的符号。 |
| **Not reported** | 系统没有提供。例如 RabbitMQ 不上报处理中的消息。 |
| **Withheld** | 你无权查看。 |
| **Unavailable** | 当前读取不到。 |

## 部分缺失与被隐藏的部分 {#partial-and-withheld-sections}

每个来源都有各自的时间限制，所以一个慢的来源不会拖住整个页面。缺少的内容会在第一行下面各用一句话说明：
“Alerts did not answer within 1.5 s.”、“Not shown: Alerts need alert:read on this cluster.”。待处理事项的某个来源缺失时，页面不会称集群为健康。
集群不具备的功能，例如 RabbitMQ 上的配置检查，则不显示。

没有任何节点响应时，第一行会直接说明，所有数字显示 **Unavailable**。注册后 Rahdar 一直没连上的集群显示
“has not been read yet”，点击这一行会打开连接设置。

## 与 Topology、Metrics 和 Setup review 的关系 {#how-it-relates}

Overview 负责概括，另外三个是你动手处理的地方。

- **Topology** 展示东西在哪里：图、面板和表格。在 Overview 上点击节点名称会在那里打开它。
- **Metrics** 展示数字在一段时间内如何变化。
- **Setup review**（Artemis 和 Kafka）保留它的发现、接受记录和修复方法。Overview 会列出其中未处理的发现，并链接过去。

集群页头里的 degraded 和 split-brain 提示不会在 Overview 和 Topology 上重复，因为页面本身说的是同一件事；
在集群的其他视图上它们仍然保留。

设计记录在
[ADR-0272](/reference/adr/0272-a-cluster-opens-on-one-overview-assembled-from-neutral-sources)。
