---
title: "ActiveMQ Classic"
seoTitle: "ActiveMQ Classic 管理控制台与迁移到 Artemis | Rahdar"
description: "管理 ActiveMQ Classic broker 或共享存储的一对 broker：谁在服务、目的地、消息、死信、存储与内存告警，以及把积压迁移到 Artemis。"
---

# ActiveMQ Classic {#activemq-classic}

注册一个 Apache ActiveMQ Classic broker 或共享存储的一对 broker 后，它会和 Artemis、Kafka、RabbitMQ 集群一起出现在同一个全局视图和拓扑里。支持哪些 Classic 版本，见[支持的 Broker 版本](/zh/guide/supported-versions)。

## 注册单个 broker 或一对 broker {#register-a-broker-or-a-pair}

在 **Clusters → Register cluster**（`/clusters/new?system=activemq`）中选择 ActiveMQ Classic，并声明每个节点：

- **名称**；
- **OpenWire URL**，`tcp://host:61616` 或 `ssl://host:61617`。failover 和 discovery URL 会被拒绝，由 Rahdar 自己连接各节点；
- **Jolokia URL**，例如 `https://host:8161/api/jolokia`。每个节点都必须填写，因为 Rahdar 要询问每个节点谁持有存储的锁。

同一个账号用于两者；证书不被 JVM 信任时，再选择一个 **TLS bundle**。**Check connection** 会询问每个节点，列出谁在服务、谁在待命，以及哪些功能可用、哪些不可用（附原因）、哪些尚不确定。点击注册之前不会保存任何内容。两个节点同时服务的一对会被拒绝：这是同一存储上的脑裂。

## 在 Classic 上能做什么 {#what-works-on-classic}

目的地与持久订阅、浏览、发送、移动、复制和删除消息、死信、跨队列的批量操作以及消息转移，每项都有预览和审计记录。Classic 从队列头部浏览，最多到 `maxBrowsePageSize`：队列更长时，页面会说明这是一个窗口，指出该设置，总数仍然精确。

Classic 做不到的功能不会显示，**Supported features** 会列出它们及原因：手动让消息过期、重置计数器、队列设置、tap、路由、request-reply、Message search 和 broker 配置。

## Message search 和 capture {#message-search-and-capture}

Classic 的队列在 [Message search](/zh/guide/message-search) 中与整个 estate 一起搜索。Classic 用选择器过滤，看不到消息体，所以消息体条件是对 browse 所返回内容的扫描，每个队列最多 `maxBrowsePageSize` 条。Classic 上的 [capture](/zh/guide/message-capture) 需要 broker 把队列镜像到 topic：`useMirroredQueues="true"` 加上持有队列的策略条目。缺少镜像 topic 时 Rahdar 会拒绝，并显示要加入的 `activemq.xml`。

## 谁在服务 {#who-is-live}

Rahdar 每次采集都询问每个节点是否持有锁，从不依赖注册时的信息。故障切换后，拓扑会显示待命节点开始服务。两个节点同时服务时，会触发严重级别的 **Split-brain** 告警。

## 告警 {#alerts}

每个 Classic 集群都有 **Store near limit**、**Memory near limit** 和 **Temp store near limit**（持续 5 分钟超过上限的 80% 时警告）、**Split-brain** 和 **Node down**。节点未报告上限时，对应规则显示为不可用，而不是保持沉默。

## 把积压迁移到 Artemis {#move-a-backlog-to-artemis}

在 Classic 队列上，用 **Transfer** 把消息转到另一个集群上的 Artemis 队列。预览给出精确的数量和预计字节数，并检查目标是否会接收。运行时分批移动，报告每条消息的结果，可以停止和恢复，全部移动后 Classic 队列为空。见[消息转移](/zh/guide/message-transfer)。

## 端点策略 {#the-endpoint-policy}

Rahdar 连接的每个地址都会先经过检查。默认拒绝链路本地地址（包括云元数据地址）；**Settings → Installation** 可以拒绝或允许地址范围，并拒绝主机名模式（[配置](/zh/guide/configuration)）。

## 相关文章 {#related-posts}

- [ActiveMQ Classic 仪表盘](/zh/blog/2026-12-activemq-classic-dashboard)：在单个 broker 或共享存储主备对上该看什么。
