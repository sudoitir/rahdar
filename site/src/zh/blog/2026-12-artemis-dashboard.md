---
title: "ActiveMQ Artemis 仪表盘：一眼看清 live、backup 与脑裂"
description: "Apache ActiveMQ Artemis 集群的仪表盘：向每个节点询问 live 与 backup 角色、经佐证的脑裂检测、批量 Jolokia 读取，以及 broker.xml 的修复方法。"
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-artemis-dashboard/artemis-topology-light.webp
tags:
  - artemis
  - activemq
  - dashboard
  - monitoring
---

# ActiveMQ Artemis 仪表盘：一眼看清 live、backup 与脑裂 {#activemq-artemis-dashboard-live-backup-and-split-brain-at-a-glance}

Apache Artemis（在 2.50 成为独立的 Apache 项目之前叫 ActiveMQ Artemis）自带一个由 Hawtio 驱动的管理控制台，位于每个 broker 的 `http://host:8161/console`，默认只允许本机访问（[Artemis 文档](https://activemq.apache.org/components/artemis/documentation/latest/management-console.html)）。它显示你打开的那个 broker。在由 live 和 backup 主备对组成的集群里，告警之后的问题涉及所有节点：哪些节点是 live，backup 是否接管了，同一主备对的两个节点是否同时 live，以及积压堆在哪个节点上。

我们开发的 Rahdar 是一个开源控制台，支持 Artemis、ActiveMQ Classic、Kafka 和 RabbitMQ，所以本文以它的 Artemis 界面为例。所述的每种行为都在 [Artemis 指南](/zh/guide/artemis)中。

**要点速览**

- 通过在每个周期询问每个节点自己是否处于 active 来获知 HA 角色，绝不依据配置。
- 只在有佐证的证据上才触发脑裂，否则一次计划内的故障转移就会把你叫醒。
- 每个节点用一个批量请求读取，这样仪表盘永远不会成为 broker 倒下的原因。

## 一个管理 URL 就能找到整个集群 {#one-management-url-finds-the-cluster}

给 Rahdar 一个 broker 的管理 URL 和管理账号，它会从 broker 找出集群的其余部分。Artemis 只通告它的 Core connector，从不通告 broker 的管理端点在哪里，所以 Rahdar 为集群保存一个管理 URL 模式（你的 URL，主机部分留空），把其他每个节点的主机填进去，只有当应答的 broker 报告了预期的 NodeID 时才保留这个地址。**Check connection** 会列出它找到的每个节点，包括角色、NodeID、版本和管理 URL，以及每个账号在那里做了什么。

Rahdar 通过 NodeID 而不是你输入的 URL 来认识 broker，所以用 IP 地址或另一个端口访问到的同一个 broker 仍然是同一个 broker，并且它不能被注册到两个集群里。

## live、backup 与脑裂 {#live-backup-and-split-brain}

一对 live 和 backup 共享一个 NodeID。Rahdar 从不通过配置推断 HA 角色：它在每个周期询问每个节点是否处于 active，拓扑显示的就是答案。

![Rahdar 中的 Artemis 拓扑：三对 live 和 backup 及其复制状态，一个 backup 不可达并附带原因，以及某个节点的详情面板](/blog/2026-12-artemis-dashboard/artemis-topology-light.webp)

脑裂需要谨慎。节点是在不同的调用中读取的，所以在一次计划内的故障转移期间，两个节点都可能说过自己是 active，却从未同时处于 live。同一主备对的两个节点在同一周期内都是 active，称为 *suspected*；同样的发现在之后的周期再次出现，则为 *critical*，只有 critical 才会触发告警。来自不同周期的读数属于采样偏差，会清除怀疑。因此检测需要大约两个 HA 层的周期，默认为 5 秒。其中的推理见 [Artemis 高可用：live、backup 与脑裂](/zh/blog/2026-12-artemis-high-availability-live-backup-split-brain)。

## 会承认自己读不到什么的集群概览 {#a-cluster-overview-that-admits-what-it-could-not-read}

每个 Artemis 集群都打开到一个[概览](/zh/guide/cluster-overview)：一个健康结论，最需要关注的事项（正在触发的告警、配置审查的发现、停滞的订阅），关键数据，最近的活动和节点。当有些节点不应答时，数据会说明它们来自多少个节点，并标为下限。

![一个 Artemis 集群的概览，其中一个节点宕机：至少有 79,896 条消息在等待，读取自 6 个节点中的 5 个；每个 live 节点的积压、没有应答的备用节点，以及三个需要处理的队列。](/blog/2026-12-artemis-dashboard/overview-light.webp)

## 对 broker 保持温和 {#gentle-on-the-brokers}

Rahdar 不使用 JMX。管理走 Jolokia：读取被合并为每个节点一个请求，绝不是每个队列一个，按变化的快慢分层，并受每个节点的限速器约束。Artemis Core 客户端是第二条通道，用于通知和忠实的消息 I/O。

当某项能力缺失时（Core 客户端不可达，或某个管理操作没有暴露），需要它的界面不会显示。集群的 **Supported features** 会列出每一项及其原因，以及启用它所需的确切 `broker.xml` 片段。

## 仪表盘之外 {#beyond-the-dashboard}

仪表盘告诉你该往哪里看。在 Artemis 上，Rahdar 还有：

- **[Flow](/zh/guide/flow)**：整个集群的 producer、address、队列和 consumer 在一张图里，包含 divert、bridge 和节点之间的跳转，每条路由都标有速率。
- HA、集群、持久性和消息安全配置的[配置审查](/zh/guide/setup-review)。
- 队列、节点和集群之间的[消息传输](/zh/guide/message-transfer)，它从不持有某条消息的唯一副本。
- **[Broker 配置](/zh/guide/broker-configuration)**：声明 address 设置、安全设置、divert、address 和队列，先在 canary 上应用，并查看每个节点的漂移。

![Artemis 集群的 Flow 页面：可显示的图层，以及从生产者经目的地到其路由到的订阅的关系图；每条路由标有速率，没有消费者的订阅以红色标出。](/blog/2026-12-artemis-dashboard/flow-light.webp)

## 局限，如实说明 {#limits-honestly}

- 支持的版本是 Artemis 2.33.0 及以上；CI 测试 2.33.0 和 2.57.0，即范围的两端（[支持的版本](/zh/guide/supported-versions)）。
- Rahdar 需要旁边有 PostgreSQL，并且 broker 的 Jolokia 端点必须能从它访问到。
- 检测脑裂有意需要大约两个 HA 周期，这样计划内的故障转移就不会触发它。

对于笔记本上的单个 broker，随 Artemis 自带的控制台是更简单的选择。Rahdar 的价值体现在有主备对、有多个节点和多个集群，或者 Artemis 与 Kafka、RabbitMQ 或 ActiveMQ Classic 并存时。

## 试一试 {#try-it}

按[快速开始](/zh/guide/quickstart)启动 Rahdar，用一个管理 URL 注册一个 Artemis 集群。Rahdar 是 Apache-2.0 开源软件，代码在 [GitHub](https://github.com/sudoitir/rahdar) 上。
