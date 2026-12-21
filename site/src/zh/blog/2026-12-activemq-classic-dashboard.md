---
title: "ActiveMQ Classic 仪表盘：面向 broker 和共享存储主备对"
description: "ActiveMQ Classic 仪表盘：谁持有存储锁、脑裂、存储和内存告警、destination、死信与搜索，并与你的其他 broker 放在一起。"
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-activemq-classic-dashboard/overview-light.webp
tags:
  - activemq
  - dashboard
  - monitoring
  - operations
---

# ActiveMQ Classic 仪表盘：面向 broker 和共享存储主备对 {#activemq-classic-dashboard-for-brokers-and-shared-store-pairs}

ActiveMQ Classic 的每个 broker 都自带一个 web 控制台，地址是 `http://host:8161/admin`（[Apache ActiveMQ 文档](https://activemq.apache.org/components/classic/documentation/web-console)）。查看单个 broker 的内部，它够用。当你运行共享存储的主备对，告警之后的第一个问题是两者中谁持有锁，或者当 Classic 与 Artemis、Kafka 或 RabbitMQ 并存，而你想在一个地方看到它们全部时，它就不够了。

我们开发的 Rahdar 是一个开源控制台，支持 ActiveMQ Classic、Artemis、Kafka 和 RabbitMQ，所以本文以它对 Classic 的支持为例。所述的每种行为都在 [ActiveMQ Classic 指南](/zh/guide/activemq)中。

**要点速览**

- Classic 仪表盘应当说明哪个节点在提供服务、哪个待命、是否有两个同时提供服务，做法是询问每个节点，而不是相信配置。
- 在生产者被阻塞之前，就对存储、内存和临时存储的上限发出告警；当某个节点不报告上限时，要如实说明。
- 把 Classic 做不到的事显示为不存在并附带原因，而不是一个坏掉的按钮。

## 谁持有锁 {#who-holds-the-lock}

在共享存储的主备对中，持有存储锁的节点提供服务，另一个等待。配置说明你打算让哪个成为主；只有 broker 才知道哪个真的是主。Rahdar 每次采集都会询问每个节点是否持有锁，所以故障转移之后，拓扑显示的是备用节点在提供服务。两个节点同时提供服务会触发 critical 级别的 **Split-brain** 告警，注册一个两者都在提供服务的主备对会被拒绝，因为那就是同一个存储上的脑裂。

这就是注册时要求为每个节点都提供 Jolokia URL，而不只是一个的原因：每个节点都要被询问锁的情况。每个节点还需要一个 OpenWire URL（`tcp://host:61616` 或 `ssl://host:61617`）。failover 和 discovery URL 会被拒绝，因为 Rahdar 自己连接各个节点。**Check connection** 会列出哪个节点在提供服务、哪个待命，以及哪些功能可用、哪些不可用（附带原因）、哪些尚不清楚。在你注册之前不会保存任何内容。

## Classic 上要紧的告警 {#the-alerts-that-matter-on-classic}

每个 Classic 集群都有这些规则：

- **Store near limit**、**Memory near limit** 和 **Temp store near limit**：达到上限的 80% 并持续 5 分钟时发出警告。
- **Split-brain**：两个节点同时提供服务。
- **Node down**。

不报告上限的节点会让对应的规则处于不可用状态，而不是静默，所以缺失的上限绝不会被当作健康。

## 与其他 broker 相同的概览 {#the-same-overview-as-every-other-broker}

Classic 集群打开到的[概览](/zh/guide/cluster-overview)与 Artemis、Kafka 和 RabbitMQ 相同：一个健康结论、最需要关注的事项、关键数据、最近的活动和节点。每个数字都会说明它是精确值、估算值、未上报、被隐藏还是不可用，绝不会因为读不到而显示为 0。

![Rahdar 中的概览布局，这里以一个有一个节点宕机的 Artemis 集群为例：结论、未解决事项，以及从 7 个节点中的 5 个读取并标为下限的关键数据。Classic 集群打开到相同的布局。](/blog/2026-12-activemq-classic-dashboard/overview-light.webp)

在全局[仪表盘](/zh/guide/dashboard)上，Classic 集群与其他集群并排，它的积压、在途消息、consumer、死信和正在触发的告警出现在相同的列中。仪表盘读取的是 Rahdar 已经存下的数据，所以打开它不会向 broker 发送任何请求。

## 消息、死信与搜索 {#messages-dead-letters-and-search}

destination 和 durable subscription、浏览、发送、移动、复制和删除消息、死信、跨队列的批量操作以及传输，在 Classic 上都可以使用，每项都有预览和审计记录。

Classic 从队列头部开始浏览，最多到它的 `maxBrowsePageSize`。当队列更长时，页面会说明显示的只是一个窗口并指出该设置，总数仍然是精确的。

Classic 队列与整个全局一起在[消息搜索](/zh/guide/message-search)中搜索。Classic 通过 selector（优先级、时间、header、应用属性）过滤，看不到消息体，所以针对消息体的条件是对一次浏览所返回内容的扫描。比这更长的队列会这样说明，并建议使用采集。Classic 上的[采集](/zh/guide/message-capture)需要 broker 把队列镜像到 topic（`useMirroredQueues="true"`）；当镜像 topic 缺失时，Rahdar 会拒绝，并显示需要添加的确切 `activemq.xml`。

![Rahdar 中的消息搜索：对 Artemis、ActiveMQ Classic、Kafka 和 RabbitMQ 的 shop.orders 队列和 topic 的一次查询，每个集群的应答，以及带有所属集群的匹配结果](/blog/2026-12-activemq-classic-dashboard/message-search-light.webp)

## 把积压迁移到 Artemis {#moving-a-backlog-to-artemis}

如果你在迁移，一个 Classic 队列可以传输到另一个集群上的 Artemis 队列。预览给出确切的数量和预计的字节数，并检查目标是否会接受它们。运行时分批移动消息，报告每条消息的结果，可以停止和恢复，并在全部移动完后让 Classic 队列为空。见[消息传输](/zh/guide/message-transfer)。

## 局限，如实说明 {#limits-honestly}

- 支持的版本是 ActiveMQ Classic 5.18 及以上；CI 测试 5.18.7 和 6.4.0（[支持的版本](/zh/guide/supported-versions)）。
- 每个节点上的 Jolokia 都必须可达。
- Classic 做不到的事不会显示，集群的 **Supported features** 会列出并附带原因：手动让消息过期、重置计数器、队列设置、tap、路由、请求-应答、broker 配置和配置审查。
- Rahdar 需要旁边有 PostgreSQL。内置控制台什么都不需要。

如果你只看一个 broker，随它自带的控制台就够了。Rahdar 的价值体现在有主备对、有多个集群，或者有多种不同类型的 broker 时。

## 试一试 {#try-it}

按[快速开始](/zh/guide/quickstart)启动 Rahdar，在 **Clusters → Register cluster** 下选择 ActiveMQ Classic。Rahdar 是 Apache-2.0 开源软件，代码在 [GitHub](https://github.com/sudoitir/rahdar) 上。
