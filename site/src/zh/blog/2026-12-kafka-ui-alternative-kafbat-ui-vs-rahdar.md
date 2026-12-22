---
title: "Kafka UI 替代方案：Kafbat UI 与 Rahdar 对比"
description: "Kafka 该用 Kafbat UI 还是 Rahdar？从功能、部署、安全、MCP 和多 broker 支持做一次有出处的公平对比，并写明哪些场景 Kafbat UI 更合适。"
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar/kafka-group-light.webp
tags:
  - kafka
  - kafka-ui
  - comparison
  - tools
---

# Kafka UI 替代方案：Kafbat UI 与 Rahdar 对比 {#kafka-ui-alternative-kafbat-ui-vs-rahdar-compared}

如果你搜索过“Kafka UI”，大概率会找到 [Kafbat UI](https://github.com/kafbat/kafka-ui)，也就是很多人仍称为 provectus kafka-ui 的那个项目的社区延续版。它免费、采用 Apache-2.0 协议、一条 `docker run` 就能启动，功能也很多。那为什么还有人要找替代方案？

通常有三个原因：你运行的不只有 Kafka；控制台已经成了大家修改生产环境的地方，团队想要刹车；或者有人想把 AI 助手接到集群上。本文从这几点以及其他方面，把 Kafbat UI 和我们开发的开源控制台 Rahdar 做对比。Rahdar 是我们做的，所以请把本文当作有出处的观点来读：关于 Kafbat UI 的每一条说法都链接到它在 2026 年 12 月 12 日的 README 或文档（当时最新版本为 v1.5.1），最后一节写明 Kafbat UI 在哪些情况下是更好的选择。

**要点速览**

- **选 Kafbat UI**：你想要一个只管 Kafka 的轻量界面，包含 ksqlDB、AWS Glue 和自定义 serde、云 IAM 和托管服务支持，而且不用运行数据库。
- **选 Rahdar**：你的 Kafka 和 RabbitMQ、ActiveMQ Classic 或 ActiveMQ Artemis 一起运行；或者控制台用来修改生产环境，你希望每次变更（包括 AI 助手发起的变更）都有预览、条件执行、审批关卡和审计记录。
- 两者都是 Apache-2.0，都有基于角色的访问控制、数据脱敏、审计日志和 MCP 服务器。

## 一览 {#at-a-glance}

| | Kafbat UI | Rahdar |
| --- | --- | --- |
| 协议 | Apache-2.0（[仓库](https://github.com/kafbat/kafka-ui)） | Apache-2.0（[仓库](https://github.com/sudoitir/rahdar)） |
| 支持的系统 | Apache Kafka，包括 MSK、Azure Event Hubs 和 Google Cloud 托管 Kafka（[功能](https://ui.docs.kafbat.io/overview/features)） | Apache Kafka 2.1+、RabbitMQ 3.13+、ActiveMQ Classic 5.18+、ActiveMQ Artemis 2.33+（[支持的版本](/zh/guide/supported-versions)） |
| 运行方式 | 一个容器，用 YAML、环境变量或界面向导配置（[README](https://github.com/kafbat/kafka-ui#getting-started)） | 一个容器加 PostgreSQL；高可用时两个副本挂在负载均衡后面（[快速开始](/zh/guide/quickstart)） |
| Kafka Connect、ksqlDB | 支持（Connect 和 KSQL 是 RBAC 资源，[RBAC 文档](https://ui.docs.kafbat.io/configuration/rbac-role-based-access-control)） | Kafka Connect：列出、创建、修改、暂停、恢复、重启和删除连接器，每项都有预览（[Kafka 指南](/zh/guide/kafka#kafka-connect)）。不支持 ksqlDB |
| Schema registry | 创建和管理 Avro、JSON Schema、Protobuf schema；AWS Glue、Smile 等 serde 插件（[README](https://github.com/kafbat/kafka-ui#schema-registry)） | 兼容 Confluent 的 registry：列出 subject 和版本，注册 Avro、Protobuf 或 JSON Schema 版本，修改兼容级别，删除 subject，每一步都先预览；topic 绑定在浏览时解码记录、在生产时编码记录。暂不支持 AWS Glue |
| 浏览消息 | JSON、文本和 Avro，实时视图，CEL 过滤（[功能](https://ui.docs.kafbat.io/overview/features)） | 所有分区在一张表里，SQL WHERE 过滤并写明扫描上限，实时跟随（[Kafka 指南](/zh/guide/kafka#filtering-a-topic)） |
| Consumer lag | 总量和按分区 | 按分区，凡是估算都标注为估算 |
| 重置 offset | 支持（RBAC 动作 `RESET_OFFSETS`） | 支持，带按分区预览、etag 校验和长按确认 |
| 删除 topic | 支持 | 预览会列出有 offset 的 group 和记录估算，etag 校验，长按确认 |
| 审批关卡 | 文档中未提及 | 支持，[策略由你设定](/zh/guide/approvals)；需要两名审批人 |
| 审计日志 | 支持（[审计文档](https://ui.docs.kafbat.io/configuration/audit-log)） | 每个变更调用都在调用 broker 之前写入，结束后补上结果 |
| 认证 | OAuth 2.0、LDAP、basic、云 IAM | 本地用户加第二因素、OIDC SSO、API 密钥；LDAP 等目录服务可通过插件接入 |
| MCP 服务器 | 支持，`mcp.enabled`，SSE 端点 `/mcp/sse`（[MCP 文档](https://ui.docs.kafbat.io/faq/mcp)） | 支持，Streamable HTTP 端点 `/mcp`，每个密钥可限定工具（[MCP 指南](/zh/guide/mcp)） |

## 部署：一个容器，还是一个容器加一个数据库 {#deployment-one-container-or-one-container-and-a-database}

Kafbat UI 的快速开始只要一条命令，持久化安装时挂载一个配置文件即可（[README](https://github.com/kafbat/kafka-ui#persistent-installation)）。没有数据库。对开发者的笔记本或小团队来说，这很难被超越。

Rahdar 需要 PostgreSQL。这是实实在在的成本，而且是有意为之：用户、角色、API 密钥、设置、审计记录、指标历史和待审批请求都存在里面，两个 Rahdar 副本可以共用它实现高可用。[快速开始](/zh/guide/quickstart)用 Docker Compose 同时启动两者。如果你用不上数据库里存的这些东西，Kafbat UI 要运维的更少。

## Kafka 的深度 {#kafka-depth}

就 Kafka 本身的功能广度而言，Kafbat UI 覆盖的生态更多：Kafka Connect 连接器、ksqlDB、AWS Glue 和 Smile 等 serde 插件，以及对托管服务和云 IAM 的一流支持。Rahdar 管理 Kafka Connect 连接器，但不管理 ksqlDB，它的 schema registry 支持也只覆盖兼容 Confluent 的 registry。

Rahdar 在集群自身的运维上走得更深：ACL 变更会以变更前后的有效权限来审阅（“User:app loses READ on topic orders”），能发现阻塞 `read_committed` consumer 的悬挂事务，支持首选 leader 选举和带强制限流的副本重分配，schema 注册、兼容级别修改和 subject 删除都会先预览并可挂起等待审批，拓扑视图会说明连上了哪些 broker。大部分内容见 [Kafka 指南](/zh/guide/kafka)。

## 有人修改生产环境时的安全 {#safety-when-people-change-production}

两个项目在理念上的最大差别就在这里。

Kafbat UI 用 RBAC 控制谁能做什么，并在审计日志里记录操作。这回答了“这个人可以重置 offset 吗？”

Rahdar 还要回答“这个人知道这次重置会做什么吗？它还是同一次重置吗？”每个破坏性操作都先预览。Kafka 的 [offset 重置](/zh/blog/2026-12-reset-kafka-consumer-group-offsets-safely)会显示每个分区当前和目标 offset，以及将跳过或重读的记录数；[删除 topic](/zh/blog/2026-12-delete-kafka-topic-safely) 会点名仍有 offset 的 group 并估算将删除的记录。之后操作只能凭预览的 etag 执行，期间若有成员加入或 topic 被重建，就会被判定为过时并拒绝。确认按钮写明数量，需要长按。在开启审批关卡的地方，执行前还要第二个人批准。

![Rahdar 中一个 Kafka consumer group 的页面：类型、状态、成员，以及每个分区的 lag、已提交 offset 和 end offset](/blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar/kafka-group-light.webp)

数字也会说明自己有多可靠。如果 lag 是从账号无法全部读取的分区加总而来，就显示为“≈ 12 400”并附上原因；读不到的数字显示为 **Unavailable**，绝不显示为 0。我们另写了一篇[为什么 lag 是估算](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)。

## MCP 与 AI 助手 {#mcp-and-ai-assistants}

两者都带 MCP 服务器。Kafbat UI 的需要用 `mcp.enabled` 开启，通过 SSE 在 `/mcp/sse` 提供服务；文档介绍了如何通过 `mcp-remote` 连接 VS Code 和 Claude（[MCP 文档](https://ui.docs.kafbat.io/faq/mcp)）。

Rahdar 的 MCP 服务器默认开启，位于 `/mcp`，用个人 API 密钥认证；密钥的权限不会超过其所有者，还可以限定为指定工具。通过 MCP 对 Kafka 的变更和界面一样，要经过预览、etag、`confirm` 和审批；每次调用（包括只读调用）都以该用户的名义、附带密钥名记入审计。[MCP 那篇文章](/zh/blog/2026-12-kafka-mcp-server-for-claude-and-cursor)给出了 Claude Code、Claude Desktop 和 Cursor 的可复制配置。

## 不止一种 broker {#more-than-one-broker}

如果 Kafka 是你唯一的 broker，可以跳过这一节。如果不是，这里多半就是决定因素。Rahdar 把 Kafka、RabbitMQ 和 Artemis 集群放进同一个全局视图，用同一把尺子评估健康状况，通用页面（订阅、目的地、浏览、清空、审计、告警）在每个系统上都用该系统自己的说法。RabbitMQ 的 quorum queue 就叫 quorum queue；读取一个 topic 的 Kafka consumer group 叫 “group on topic”。系统做不到的功能会被隐藏，并在 Supported features 中列出原因。详见 [Kafka、RabbitMQ 与 Artemis 对比](/zh/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate)。

## 什么时候 Kafbat UI 更合适 {#when-kafbat-ui-is-the-better-choice}

对自己的需求诚实一点。以下情况 Kafbat UI 更合适：

- 你只运行 Kafka，想要一个不需要数据库的容器；
- 你依赖在界面里使用 ksqlDB 或 AWS Glue registry；
- 你在用 MSK、Event Hubs 或 Google Cloud 托管 Kafka，希望直接用上它们的 IAM 集成；
- 大多数人用控制台是为了看，而不是改。

以下情况 Rahdar 更合适：生产变更在控制台里发生，需要预览、第二双眼睛和持久的记录；AI 助手会对你的 broker 动手；或者 Kafka 与 RabbitMQ、Artemis 并存。

## 两个都试试 {#try-both}

完全可以让两者对着同一个集群跑上一周，用真实使用来做决定。Rahdar 的[快速开始](/zh/guide/quickstart)只需几分钟。如果你还在考虑 AKHQ，可以读 [AKHQ 与 Rahdar 对比](/zh/blog/2026-12-akhq-alternative-akhq-vs-rahdar)。

如果这篇对比公平又有用，在 [GitHub](https://github.com/sudoitir/rahdar) 上点个 Star，能帮更多人找到它。如果你觉得我们在某处对 Kafbat UI 不公平，请提 issue，我们会更正。
