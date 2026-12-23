---
title: "配置检查"
seoTitle: "Kafka、RabbitMQ 与 ActiveMQ 配置检查 | Rahdar"
description: "Rahdar 检查每个 Kafka、RabbitMQ、Artemis 和 ActiveMQ 集群中会造成数据丢失或停机的设置，展示读取到的内容，并给出每一项的修复方法。"
---

# 配置检查（Setup review） {#setup-review}

危害最大的配置错误平时毫无征兆，直到一次故障把它们暴露出来。
**Configuration → Setup review** 会对照一份错误目录检查每个集群，
每条发现都包含：

- 哪里不对，会造成什么损失；
- 证据：每个节点实际上报了什么；
- 修复方法，附可直接复制的配置。

检查是只读的，每 15 分钟运行一次，你点击 **Review now** 时也会运行。
在 Artemis 和 ActiveMQ Classic 上，它对每个节点做**一次批量读取**；在 Kafka 和 RabbitMQ 上，
它分页读取 topic 和队列。它从不向 broker 写入任何内容。

**Upgrade** 下的发现回答“我能升级吗？”：它们是下一个版本不再接受的内容。

## 在 Kafka 上 {#on-kafka}

| 方面 | 能发现什么 |
|---|---|
| 高可用 | 只有一个 broker；Kafka 自己的 topic 只有一个副本；同步副本不足、此刻拒绝写入的分区；一个 broker 停机就无法写入的 topic；所有 broker 都没有设置 rack |
| 持久化 | 只有一个副本的 topic；只有一份拷贝就确认的记录（`min.insync.replicas` 为 1）；unclean leader election；新 topic 默认只有一个副本 |
| 集群 | 本应一致的设置在各 broker 上不一致 |
| 消息安全 | 因名称写错而自动创建的 topic |
| 安全 | 没有 authorizer；listener 未启用 TLS |
| Upgrade | 元数据保存在 ZooKeeper 中，而 Kafka 4 不再支持它 |

Rahdar 连接所用的账号需要集群和 topic 上的 `DescribeConfigs` 权限。
无权读取的内容会列为未评估。

## 在 RabbitMQ 上 {#on-rabbitmq}

| 方面 | 能发现什么 |
|---|---|
| 高可用 | 只有两个节点；只有一份副本的持久 classic 队列；成员少于三个的 quorum 队列 |
| 集群 | 节点运行不同的版本 |
| 安全 | `guest` 用户是管理员 |
| Upgrade | 未启用的稳定 feature flag；仍保存在 Mnesia 中的元数据；正在使用的已弃用功能；既不持久也不独占的队列 |

只有带 `administrator` 标签的账号才能看到用户。没有该标签时，这条规则会列为未评估。账号无权进入的 virtual host 中的队列不会被检查，检查结果会列出这些 virtual host。

## 在 ActiveMQ Classic 上 {#on-activemq}

| 方面 | 能发现什么 |
|---|---|
| 高可用 | 消息存储上没有备用 broker |
| 持久化 | 消息只保存在内存中 |
| 安全 | 未启用 TLS 的 connector |

## Artemis 最典型的问题：只有一对复制节点 {#the-classic-a-single-replication-pair}

最常见的部署是一个 primary 加一个 backup，复制采用仲裁投票。
这种部署也最容易发生脑裂。

只有一个 primary 时，没有其他节点可以投票。Artemis 会跳过投票
（`AMQ221083: ignoring quorum vote as max cluster size is 1`），
backup 只要和 primary 失去联系就会自行提升为主节点。发生网络分区时，
primary 仍在另一侧运行，于是两边都在为客户端服务，日志（journal）随之分叉。

Rahdar 将其报告为 **critical**，并给出以下方案：

- 用**分布式锁管理器**（ZooKeeper）来协调这一对节点；或者
- 部署**三对或更多 primary/backup**，这样才存在真正的多数派；以及
- 作为缓解措施，配置**网络探测器**（`network-check-list`），
  让失去网络的节点停止服务，而不是自行提升为主节点。

Rahdar 无法判断是否配置了网络探测器，因为管理 API 没有暴露这项设置。
发现中会写明这一点。如果你已经配置了，可以把这条发现标记为已知风险（见下文）。
如果恰好有两个 primary，检查只给出警告，因为只剩一个存活的 primary 时，
每次投票都由它一方决定。

## 在 Artemis 上还会检查什么 {#what-else-it-checks}

| 方面 | 示例 |
|---|---|
| 高可用 | primary 没有 backup；一对节点的两半使用不同的 HA 策略；多节点集群中的节点没有 HA |
| 集群 | 节点不在集群连接内；集群连接已停止；节点的集群连接看不到某个成员；connector 对外宣告 `localhost`；负载均衡关闭；`max-hops` 为 0；**redistribution 保持默认值 `-1`**，消费者离开后消息会滞留在该节点上；broker 版本不一致 |
| 持久化 | 持久化关闭；磁盘用量不设上限 |
| 消息安全 | 没有死信地址（毒消息会被丢弃）；重新投递次数无限；没有过期地址；地址写满时使用 `DROP` |
| 安全 | 安全功能被禁用；acceptor 未启用 TLS |

每条规则的严重程度是固定的，并且始终以文字显示：

- **Critical**：在可预见的事件下，数据可能丢失、重复或分叉。
- **Warning**：消息可能滞留，或服务可能降级。
- **Info**：加固建议。

如果修复方法是调整地址设置，发现会链接到 **Broker configuration**，
你可以在那里以金丝雀优先的方式应用它。

## 检查看不到什么 {#what-the-review-cannot-see}

- **没有响应的节点**会被点名，并说明原因。它之前的发现会保留，
  标记为 *not re-checked*（未重新检查），而不是视为已解决。
  集群级规则（仲裁、版本差异）只有在所有存活节点都响应时才会运行。
- **管理 API 没有暴露的设置**（`network-check-list`、`quorum-size`、
  `vote-on-replication-failure`）会在依赖它们的发现中点明。
- **“没有未处理的发现”不等于配置没有问题。** 它只说明，
  根据各节点上报的内容，没有一条规则发现错误。

## 接受风险 {#accepting-a-risk}

一条发现可以被**接受为已知风险**，例如开发集群上只有一对节点的情况。
接受风险时：

- 需要填写理由，可以设置过期时间（7、30 或 90 天），也可以保持有效直到撤销；
- 会写入审计记录，包括谁接受了它、为什么接受；
- 这条发现仍会显示在 *Accepted as known risks* 下。

接受风险需要该集群的 `alert:write` 权限，因为这同时会静默对应的告警。

## 为它设置告警 {#alerting-on-it}

为 **Setup risk** 创建一条状态规则：规则表单里提供了模板。
每条未被接受的 critical 或 warning 发现都会触发一次，
发现被修复或被接受后恢复。如果发现是关于一个没有响应的节点，
告警会一直保持触发：无法连接的节点无法证明风险已解除。
把规则路由到某个渠道的方法见
[告警投递](/zh/guide/alert-delivery)。

## 给 AI 助手 {#for-an-ai-assistant}

MCP 工具 `setup_review` 返回集群最近一次检查的结果，只读，
使用同样的 `cluster:read` 权限。它不会启动新的检查。
