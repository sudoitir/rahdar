---
title: "Kafka 仪表盘：该看什么，以及 Kafka 无法告诉你什么"
description: "开源 Kafka 仪表盘：集群健康、有风险的分区、controller quorum、作为估算值的 consumer lag，以及 Kafka 不会上报的数据。"
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-dashboard/overview-kafka-light.webp
tags:
  - kafka
  - dashboard
  - monitoring
  - operations
---

# Kafka 仪表盘：该看什么，以及 Kafka 无法告诉你什么 {#kafka-dashboard-what-to-watch-and-what-kafka-cannot-tell-you}

Kafka 仪表盘就是一份答案清单，回答被告警叫醒的人会问的那些问题：集群是否正常，哪些分区有风险，哪个 consumer group 落后了，以及出事前刚刚改了什么。这些答案大多来自 Kafka 的 Admin API。少数根本不来自它，而一个用 0 填补这些空缺的仪表盘，比留白的更糟。

我们开发的 Rahdar 是一个开源控制台，支持 Kafka、RabbitMQ、ActiveMQ Classic 和 Artemis，所以本文以它的 Kafka 界面为例。无论用哪种工具，要问的问题都一样。

**要点速览**

- 顶部放四样东西：集群的整体结论，无 leader 或不同步的分区，controller quorum 是否有多数派，以及落后或停滞的 consumer group。
- 把每个数字标明是精确值、估算值，还是未上报。consumer lag 是估算值的情况比看上去更多。
- 只读取一次 broker，并用这次读取服务所有查看者，这样打开仪表盘不会给集群带来任何负担。

## Kafka 仪表盘应该先回答什么 {#what-a-kafka-dashboard-should-answer-first}

**一切正常吗？** 给出集群的一个结论（healthy、degraded、critical 或 unreachable），有多少 broker 应答，以及这种状态持续了多久。已连上的 broker 数与已知 broker 数之比，比任何吞吐图表都重要：一个不再应答的 broker 会改变其他所有数字的含义。

**哪些分区有风险？** 没有 leader 的分区无法读写。副本不足的分区离那种状态只差一次故障。不由首选 leader 负责的分区是更安静的信号：负载已不在你当初安排的地方。

**controller quorum 有多数派吗？** 在 KRaft 上，quorum leader 和它的 voter 决定集群还能不能做变更。仪表盘应该用文字指出 leader，并说明是否有多数派。

**哪些 consumer 落后了？** 按 group 和 topic 给出 lag，列出没有活跃成员的 group，以及 lag 持续增长的 group。

**刚刚改了什么？** topic 删除、offset 重置、配置变更，以及是谁做的。集群在一次变更之后马上出问题，这次变更就是头号嫌疑。

![Rahdar 中健康 Kafka 集群的概览：没有需要关注的事项，Kafka 不上报的数据附带原因，Kafka 的各项数据、最近的变更和三个 broker](/blog/2026-12-kafka-dashboard/overview-kafka-light.webp)

在 Rahdar 中，每个集群都打开到一个[概览](/zh/guide/cluster-overview)，从上到下回答这些问题：Health、Needs attention、Key figures、Recent activity 和 Nodes。离线分区会出现在 Needs attention 下，带有严重程度和起始时间。Kafka 的关键数据行在共享数据之外还增加了 topic 和分区。

## Kafka 不上报什么 {#what-kafka-does-not-report}

通过 Admin API，Kafka 不会上报 broker 的内存、磁盘或文件描述符数据。Rahdar 通过 Admin API 管理 Kafka，所以它的 broker 磁贴显示的是集群自己所说的：leader 数、持有的副本数、不同步的副本数和 quorum lag。broker 的资源指标属于你的指标体系，和主机放在一起。

仪表盘必须把这一点说出来，而不是藏起来。Rahdar 用五种方式之一标记每个数字：

- **12,400**：精确值，从集群读取。
- **at least 12,400**：估算值，下方附带原因。
- **Not reported**：该系统不提供，附带原因。
- **Withheld**：你无权查看，并指出所需的权限。
- **Unavailable**：此刻读取不到，附带原因。

数字绝不会因为读不到而显示为 0。

几种 Kafka 情形需要同样的诚实：

- **ZooKeeper 模式。** 显示 broker 及其连接，quorum 部分说明 controller 保存在 ZooKeeper 中，无法读取。它不会被算作健康。Rahdar 从不连接 ZooKeeper。
- **4.0 之前的 KRaft。** Kafka 4.0 之前不会列出被 fenced 的 broker，所以缺席的 broker 不会被当作健康。
- **超过 2,000 个 topic。** 一次读取最多描述 2,000 个 topic，超出后计数显示为 **at least**，页面会说明读取不完整。
- **版本。** broker 只在其协议范围内上报版本，所以版本显示为下限，例如 **at least 3.5**。

## consumer lag 是估算值 {#consumer-lag-is-an-estimate}

一个 group 的 lag 是每个分区的末尾减去该 group 已提交的 offset，再求和。group 从未提交过的分区没有可相加的 lag，而且这两个数字是在不同时刻读取的。所以当 lag 是估算值时，Rahdar 显示为 **≈ 12 400**，原因点一下即可看到，分区按最慢的在前列出。完全读不到的 lag 显示为 **Unavailable**，绝不是 0。更详细的说明见[你的 Kafka consumer lag 是估算值](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)。

![Rahdar 中的一个 Kafka consumer group：每个 topic 和分区的 lag，已提交的 offset 和每个分区的末尾，以及成员及其分配到的分区](/blog/2026-12-kafka-dashboard/kafka-group-light.webp)

## 一个仪表盘覆盖所有集群 {#one-dashboard-for-every-cluster}

集群之上是[仪表盘](/zh/guide/dashboard)：正在触发的告警、不可达和降级的集群、积压、在途消息、consumer 和死信的总数，然后是每个集群一行，带有一小时内新增消息的迷你折线图。再往下是所有集群中最深的积压和停滞的订阅。

![Rahdar 的仪表盘：一个需要关注的 Artemis 集群完整展示其原因，健康的 Kafka 和 RabbitMQ 集群以紧凑方式显示，下方是最深的积压和停滞的订阅](/blog/2026-12-kafka-dashboard/dashboard-clusters-light.webp)

仪表盘读取的是 Rahdar 的采集已经存下的数据，所以无论多少人打开它，都不会向 broker 发送请求。集群概览除了共享的拓扑读取之外不发送任何请求。标签页可见时，两者每 15 秒刷新一次。

这能覆盖多大的集群是测出来的，不是猜的。在一台有 208 个 topic、3,079 个分区和 311 个 consumer group 的 broker 上，Kafka 列表、一个涉及 40 个 topic 的 group、一次 offset 重置预览和一次 50 条记录的浏览，在第 95 百分位都在半秒内应答。方法和原始数据见 [Kafka 指南](/zh/guide/kafka#how-large-a-cluster-this-covers)。

## 局限，如实说明 {#limits-honestly}

- Rahdar 是控制台，不是指标存储：broker 资源指标和长期历史仍然属于 Prometheus 或你使用的其他工具。
- 它需要旁边有 PostgreSQL，而 Kafbat UI 和 AKHQ 这类只管 Kafka 的界面不需要。
- 它不支持 ksqlDB。
- 支持 Kafka 2.1 及以上，只通过 Admin API。更旧的集群会被拒绝，因为当前的 Kafka 客户端无法与它们通信（KIP-896）。

如果你主要想要一个轻量的、只管 Kafka 的界面，与 [Kafbat UI](/zh/blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar) 和 [AKHQ](/zh/blog/2026-12-akhq-alternative-akhq-vs-rahdar) 的对比说明了各自在什么情况下更合适。

## 试一试 {#try-it}

按[快速开始](/zh/guide/quickstart)启动 Rahdar，在 **Clusters → Register cluster** 下选择 Kafka，集群就会打开到它的概览。Rahdar 是 Apache-2.0 开源软件，代码在 [GitHub](https://github.com/sudoitir/rahdar) 上。
