---
title: "Rahdar 是什么"
seoTitle: "开源 Kafka、RabbitMQ 和 Artemis 管理控制台 | Rahdar"
description: "面向 Apache Kafka、RabbitMQ 和 ActiveMQ Artemis 的跨集群管理与可观测控制台：它能做什么、刻意不做什么，以及它如何对待你的 broker。"
---

# Rahdar 是什么 {#what-rahdar-is}

大多数 broker 控制台一次只管理**一个 broker**，也只认识一种消息系统。问题一旦跨节点、跨集群或跨系统，这就不够用了，而真正有价值的问题几乎都是跨的：“哪个节点是 live”“积压在哪里”“那条消息去了哪儿”。

一个 Rahdar 实例就能管理多个 **Apache Kafka、RabbitMQ、Apache ActiveMQ Classic 和 Apache ActiveMQ Artemis** 集群：所有集群在同一个全局视图里，同一套术语，每个汇总数字都会标明自己有多精确，只有系统确实支持的功能才会出现在界面上。

它直接连接你**现有的** broker，只需要一个管理端点和一个账号，不会启动任何 broker。

## 它能做什么 {#what-it-does}

| | |
|---|---|
| **拓扑（Topology）** | 所有系统共用一个页面：健康状态条、拓扑图、详情面板和表格呈现同一组事实，另有一份需要关注的事项清单。Artemis 会画出 live/backup 对、复制状态以及共享 NodeID 的分组；Kafka 会画出机架、controller quorum 以及共享副本的 broker；RabbitMQ 会画出集群节点、节点的告警与分区，以及通往其他 broker 的 shovel 和 federation 链路。每个节点显示其 broker 上报的负载，没有上报时显示 **Not reported**。对 Artemis，HA 角色在每个轮询周期都从每个节点读取，绝不从配置推断。一对节点中出现两个 live 会触发严重级别的脑裂告警。 |
| **跨节点资源** | 订阅、目的地、消费者、channel、连接和生产者汇总在一张虚拟化表格中，按节点标注归属，并通过 SSE 实时更新。 |
| **消息操作** | 浏览、发送、移动、重试、过期、删除、清空。支持 dry run：只返回受影响的数量而不执行；批量操作有服务端强制的上限，并按节点报告结果。 |
| **[Message search](/zh/guide/message-search)** | 在集群的消息上运行受限的只读 SQL 方言，消息体也可查询；可选带保留期限的索引，并支持实时 tail。 |
| **Request-reply 追踪** | 跨地址、跨节点把请求与应答关联起来，并按你声明的预期给出延迟和超时统计。 |
| **指标与告警** | 深度、吞吐和消费者序列存放在分区的 Postgres 表中，提供图表，规则按所测数据触发。 |
| **治理** | 每个端点都要认证；动态的角色/权限模型，作用域从全局到环境再到集群；API token；可选的 OIDC/SSO；每次变更调用都会记录审计事件。 |
| **[MCP 服务器](/zh/guide/mcp)** | 把同样的能力开放给 AI 助手，使用同样的授权和同样的审计记录。 |

## 它遵循的四条规则 {#four-rules-it-is-built-on}

这些不是愿景，而是代码必须遵守的约束。

**天生对 broker 友好。** 读取按节点批量进行，并按数据实际变化的快慢分层，再经过每个节点各自的限流器。在 Artemis 上，每个节点只发一次 Jolokia POST，绝不是每个队列一次。Rahdar 绝不能成为 broker 宕机的原因。

**默认安全。** 每个破坏性操作都接受 `?dryRun=true`，只返回受影响的数量而不执行。清空和删除需要按住一个按钮来确认，按钮上写明操作名称和数量。审计事件与命令在同一个事务中写入，且写在调用 broker *之前*，操作结束后再更新结果。因此即使操作中途崩溃，也会留下一条“曾尝试执行”的记录。

**HA 状态不信任配置。** 谁是 live，要问节点本身，每次轮询都问一遍。

**如实的能力提示。** 当功能因连接缺少某项能力而不可用时，界面会直接说明，并指出怎样才能启用。在 Artemis 上，这就是确切的 `broker.xml` 片段。不会有功能悄悄消失；对*尚未*确认的能力，控件保持可用并注明不确定性，因为没有证据不等于证明不存在。

## 它刻意不做什么 {#what-it-deliberately-is-not}

- **不是 broker 的安装或配置工具。** 它管理的是你自己运行的 broker。
- **不是消息队列客户端。** Message search 只支持 `SELECT`，实时 tail 是轮询而不是消费，两者都不会修改任何数据。

## 截图 {#screenshots}

| 仪表盘 | 按系统分组的集群 |
|---|---|
| ![仪表盘：节点 artemis-b2 已有 7 分钟没有应答，ledger.postings 中有 61,218 条消息在等待，每秒增加 143 条；Artemis、Kafka、RabbitMQ 与 ActiveMQ Classic 上的四个集群各自显示流入、等待与流出的消息。](/img/readme/dashboard-light.webp) | ![每个集群占一行，涵盖 Artemis、Kafka、RabbitMQ 与 ActiveMQ Classic：流入多少、在同一刻度上等待多少、流出多少、有几个节点应答，其中“6 个中的 5 个”以红色标出。下方是图表、其他积压以及发生过的事情。](/img/readme/dashboard-clusters-light.webp) |

## 下一步 {#next}

- [快速开始](/zh/guide/quickstart)：一条命令用示例 broker 试用，或者安装
- [配置](/zh/guide/configuration)：运行所需的环境
- [架构](/reference/architecture)（English）和[决策记录](/reference/adr/)（English）
