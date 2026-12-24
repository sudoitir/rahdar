---
title: "支持的版本与功能"
seoTitle: "Rahdar 支持的 Kafka、RabbitMQ 和 Artemis 版本"
description: "Rahdar 支持哪些 Apache Artemis、Apache Kafka 和 RabbitMQ 版本，各系统提供哪些功能，以及超出支持范围时会怎样。"
---

# 支持的版本与功能 {#supported-versions-and-features}

Rahdar 管理四种 broker 系统。每种系统有各自的版本范围，集群会按它所运行系统的范围来检查。

## 各系统的功能 {#features-by-system}

只有系统本身能做到的功能才会提供。做不到的地方，该系统不显示对应页面，或者在页面上说明原因。

| 功能 | Kafka | RabbitMQ | Artemis | ActiveMQ Classic |
| --- | --- | --- | --- | --- |
| 浏览消息 | topic | 仅 Stream | 队列 | 队列（窗口） |
| Message search | topic | Stream，以及开启捕获的队列 | 队列，可选消息索引 | 队列，可选消息索引 |
| 消息捕获 | 否 | 是，队列需有默认交换器以外的绑定 | 是 | 是，需开启队列镜像 |
| 消息转移 | 否 | 否 | 是 | 是，从 Classic 转出 |
| Broker 配置 | 否 | 否 | 是 | 否 |
| 配置审查 | 是 | 是 | 是 | 是 |
| 重置 offset | 是 | 否 | 否 | 否 |
| 事务 | 是 | 否 | 否 | 否 |

RabbitMQ 的经典队列和仲裁队列在开启捕获之前无法浏览或查询：RabbitMQ 只能把其中的消息交给消费者。

## Apache Kafka {#apache-kafka}

| | Kafka 版本 |
| --- | --- |
| 最低版本 | **2.1** |
| 已测试 | 2.1、2.8 和 3.5（ZooKeeper 模式），以及 3.9 和 4.x（KRaft 模式，包括 share group） |

从 2.1 起的每个版本都受支持，**KRaft** 和 **ZooKeeper** 两种模式均可。Rahdar 从不连接 ZooKeeper：它通过 broker 访问 ZooKeeper 模式的集群，并说明集群运行在哪种模式下。

集群只显示其 broker 实际提供的功能，Rahdar 是向 broker 询问，而不是按版本号推断。Kafka 在你的版本之后新增的功能不会出现，「支持的功能」会列出它们以及提供它们的版本。例如，修改配置需要 2.3，移动副本和删除消费组需要 2.4，客户端配额需要 2.6，列出事务需要 3.0（KIP-664）。所有 broker 升级后，该功能会在大约十分钟内出现，无需重新注册集群。低于 2.1 的集群会被拒绝，因为当前的 Kafka 客户端无法与它通信（KIP-896）：检查结果会写出发现的版本和支持的范围，并且不保存任何内容。

Kafka broker 只会按其协议所及的程度报告版本，所以 Rahdar 往往无法确定具体的发行版本。这时它把版本显示为下限，例如 **at least 3.5**，并附上运行模式，绝不显示成精确的版本号。

某个版本或模式做不到的事，会显示为不可用并附上原因，绝不会当作健康状态：

| 场景 | 不可用项 | 原因 |
| --- | --- | --- |
| ZooKeeper 模式 | Controller quorum | quorum 是 KRaft 的概念。集群视图会说明 quorum 状态未知；所有 broker 都在正常服务的集群视为健康，并附一条说明。 |
| 4.0 之前 | Share group | 它们随 4.0 引入。Group 列表只显示该集群拥有的 group 类型。 |
| 没有授权器的集群 | ACL | 没有可列出的内容。ACL 页面会说明这一点，并附上 broker 给出的原因。 |
| 无权 describe 某个 group 或 topic 的账号 | 该 group 的 lag（消费滞后），或该 topic 的配置 | 该数值会说明读取失败及其原因，而不是显示 0。 |

注册比 Rahdar 构建时所针对的范围更新的集群，会被接受，并给出警告。

## RabbitMQ {#rabbitmq}

| | RabbitMQ 版本 |
| --- | --- |
| 最低版本 | **3.13** |
| 已测试 | 4.x |

从 3.13 起的每个版本都受支持。低于 3.13 的集群会被拒绝：检查结果会写出发现的版本和支持的范围，并且不保存任何内容。Rahdar 会读取每个节点的版本并显示其中最低的一个，所以正处于滚动升级中的集群，显示的是它最旧的那个节点。

集群或账号做不到的事，会显示为不可用，并附上原因和补救办法：

| 场景 | 不可用项 | 原因 |
| --- | --- | --- |
| 没有 shovel 插件的集群 | Shovel 列表 | 插件未启用。页面会写出插件名称。 |
| 没有 federation 插件的集群 | Federation link | 插件未启用。页面会写出插件名称。 |
| 没有 stream 插件的集群 | 浏览 Stream | 读取 Stream 需要 stream 插件。 |
| 经典队列和仲裁队列 | 浏览消息 | RabbitMQ 只能把这些队列的消息交给消费者，所以只能浏览 Stream。 |
| 没有 `monitoring` 标签的账号 | 整个集群 | 检查结果会指出这一点，并给出 `rabbitmqctl set_user_tags <user> monitoring`。 |

注册比 Rahdar 构建时所针对的范围更新的集群，会被接受，并给出警告。

## Apache Artemis {#apache-artemis}

| | Artemis 版本 | CI 测试的镜像 |
| --- | --- | --- |
| 最低版本 | **2.33.0** | `apache/activemq-artemis:2.33.0` |
| 已测试的最新版本 | **2.57.0** | `apache/artemis:2.57.0` |

两者之间的每个版本都受支持。CI 在每个 pull request 上，针对范围的两端运行完整的集成测试套件，而不是针对中间的每个版本。

从 2.50 起，Artemis 成为独立的 Apache 项目：它的镜像从 `apache/activemq-artemis`（止于 2.44.0）改为 `apache/artemis`。Rahdar 把这两条线视为同一种 broker，并按版本号比较。

## Apache ActiveMQ Classic {#apache-activemq-classic}

| | Classic 版本 | CI 测试的镜像 |
| --- | --- | --- |
| 最低 | **5.18** | `apache/activemq:5.18.7` |
| 最新测试 | **6.4.0** | `apache/activemq:6.4.0` |

单个 broker 或共享存储的一对 broker 通过 Jolokia 代理和 OpenWire 管理。见 [ActiveMQ Classic](/zh/guide/activemq)。

## 版本范围是如何确定的 {#how-the-range-was-established}

最低版本是指拥有 Rahdar 所调用的全部管理操作的最早发行版本。我们逐个版本查看 broker 的管理接口，再针对候选版本运行集成测试套件，结果表明：带有 *view* 和 *edit* 权限的 `addSecuritySettings` 形式，最早出现在 **2.33.0**。消息捕获、插件 tap 和配置编辑都会设置这两项权限。更旧的 broker 无法保存这些权限，所以 Rahdar 不注册它，以免设置出比界面所示更弱的安全配置。

有一个操作更新一些：`createDivert` 的 JSON 形式在 2.38.0 才出现。在更旧的 broker 上，Rahdar 回退到按位置传参的形式，两者携带的字段相同，因此创建 divert、消息捕获和插件 tap 在整个范围内都能使用。

已测试的最新版本，是 Rahdar 构建时 Artemis 的最新发行版本，并且与 Rahdar 自带的客户端库一致。

## Rahdar 如何处理 broker 的版本 {#what-rahdar-does-with-a-broker-s-version}

Rahdar 在注册集群时读取每个节点的版本，并在轮询该节点时保持更新，所以 broker 升级后无需重新注册就会被识别。

| Broker 运行的版本 | 注册 | 之后 |
| --- | --- | --- |
| 低于 2.33.0 | 被拒绝，并指出最低版本。连接检查给出同样的结果。 | 之后由拓扑发现找到的节点仍留在集群中，并在拓扑上标记为 *unsupported release*。 |
| 2.33.0 到 2.57.0 | 接受。 | 所有功能可用。 |
| 高于 2.57.0 | 接受，并警告该版本未经测试。 | 该节点被标记为 *newer release than Rahdar has tested*。 |

Rahdar 只通过 Core 协议连接、没有管理 URL 的节点，版本未知，也绝不会因此被拒绝。

## 需要更新版本的操作 {#operations-that-need-a-newer-release}

当某个操作需要比节点所运行的更新的版本，而 Rahdar 又无法回退时，对应的控件不会显示，集群的 Supported features 会列出它和所需的版本。在节点运行不同版本的集群里（例如滚动升级期间），在所有节点都支持之前，变更操作不可用，因此绝不会只在部分节点上执行。读取仍然可用，并会说明哪些节点没有报告该项。

目前没有任何操作有这个要求：从 2.33.0 起一切都能正常使用。
