---
title: "AKHQ 替代方案：AKHQ 与 Rahdar 的 Kafka 运维对比"
description: "管理 Kafka 用 AKHQ 还是 Rahdar？从功能、安全、审计、MCP 和多 broker 支持做一次有出处的对比，并写明哪些场景 AKHQ 更合适。"
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-akhq-alternative-akhq-vs-rahdar/messages-light.webp
tags:
  - kafka
  - akhq
  - comparison
  - tools
---

# AKHQ 替代方案：AKHQ 与 Rahdar 的 Kafka 运维对比 {#akhq-alternative-akhq-vs-rahdar-for-kafka-operations}

[AKHQ](https://github.com/tchiotludo/akhq)（前身是 KafkaHQ）多年来一直是 Kafka 图形界面里默默干活的老黄牛。它的 README 列出了一长串使用它的知名公司，协议是 Apache-2.0，最新版本 0.29.2 于 2026 年 12 月 1 日发布。如果 AKHQ 用得好好的，本文不打算劝你换掉。

本文写给那些开始对控制台提出更多要求的团队：控制台成了修改生产环境的地方；Kafka 旁边还有 RabbitMQ 或 ActiveMQ Artemis；或者希望 AI 助手不止能读。Rahdar 是我们开发的，所以我们并不中立。下文关于 AKHQ 的每条说法都链接到它自己的文档，也有一节专门写 AKHQ 在哪些情况下更合适。

**要点速览**

- **AKHQ** 是一个成熟的、只管 Kafka 的图形界面，生态覆盖面广：Kafka Connect、ksqlDB、三种 schema registry、Avro 和 Protobuf 解码、多种登录方式，以及一个只读的 MCP 服务器。不需要数据库。
- **Rahdar** 把 Kafka、RabbitMQ 和 Artemis 放进同一个全局视图，把每次变更都当作需要先预览、再按预览校验、必要时挂起等待审批并写入审计的事情。需要 PostgreSQL。
- 按大家在控制台里做什么来选：主要是看，还是也要改。

## 并排对比 {#side-by-side}

| | AKHQ | Rahdar |
| --- | --- | --- |
| 协议 | Apache-2.0 | Apache-2.0 |
| 支持的系统 | Apache Kafka | Apache Kafka 2.1+、RabbitMQ 3.13+、ActiveMQ Classic 5.18+、ActiveMQ Artemis 2.33+ |
| 运行方式 | 一个服务，YAML 配置（[集群配置](https://akhq.io/docs/configuration/brokers/)） | 一个容器加 PostgreSQL，高可用时两个副本（[快速开始](/zh/guide/quickstart)） |
| Kafka Connect、ksqlDB | 支持（[集群配置](https://akhq.io/docs/configuration/brokers/)） | Kafka Connect：列出、创建、修改、暂停、恢复、重启和删除连接器，每项都有预览（[Kafka 指南](/zh/guide/kafka#kafka-connect)）。不支持 ksqlDB |
| Schema registry | Confluent、TIBCO 和 AWS Glue（[首页](https://akhq.io/)） | 仅兼容 Confluent：注册 Avro、Protobuf 或 JSON Schema 版本，修改兼容级别，删除 subject，每一步都先预览；topic 绑定负责解码和编码记录 |
| 消息搜索 | 对 key、value、header 和 subject 组合条件组，RE2 正则，可分享的 URL（[topic 数据搜索](https://akhq.io/docs/topic-data-search/)） | 对 key、分区、offset、body 字段和 header 使用 SQL WHERE，并写明扫描上限（[Kafka 指南](/zh/guide/kafka#filtering-a-topic)） |
| Offset | 更新和删除 offset（[groups](https://akhq.io/docs/configuration/authentifications/groups/)） | 重置时有按分区预览、etag 校验和长按确认 |
| 访问控制 | 由角色组成的组，按资源和集群模式匹配 | 角色按全局、环境和集群三级划分；缺少的权限会显示并说明原因 |
| 登录 | Basic、LDAP、OIDC、GitHub、header、JWT、AWS MSK IAM | 本地用户加第二因素、OIDC SSO、API 密钥；LDAP 等目录服务可通过插件接入 |
| 审计 | 针对列出的操作，把事件发到一个 Kafka topic（[审计](https://akhq.io/docs/configuration/audit/)） | 每个变更调用，存于 PostgreSQL，在调用 broker 前后都有记录 |
| 审批 | 文档中未提及 | 审批关卡，[策略由你设定](/zh/guide/approvals)；需要两名审批人 |
| MCP | 只读工具，`akhq.mcp.enabled` | 读写工具，每个密钥可限定工具，有预览和审批（[MCP 指南](/zh/guide/mcp)） |

## AKHQ 的强项 {#where-akhq-shines}

AKHQ 在 Kafka 生态上的广度是实打实的。一个集群条目可以带一个 schema registry、任意多个 Kafka Connect 集群和 ksqlDB 实例，各自有自己的凭据。消息搜索确实好用：可以组合多组条件，使用保证线性时间的 RE2 正则，还能把搜索以链接形式分享；同一个搜索模型也支撑着 REST API 和 MCP 工具 `akhq.find_message_in_topic`。

它也能很顺畅地接入现有的身份体系：LDAP、OIDC、GitHub、反向代理传来的可信 header，或者 AWS MSK IAM。

## 两个值得知道的配置细节 {#two-configuration-details-worth-knowing}

下面两点直接来自 AKHQ 的文档，在生产环境中运行时很重要：

- groups 页面提醒，如果没有设置 JWT 签名密钥，“the API will not enforce the group role, and the restriction is in the UI only”（[groups](https://akhq.io/docs/configuration/authentifications/groups/)）。请设置这个密钥。
- 审计页面说明，必须开启安全功能才能知道是谁做的操作，否则审计事件里的用户名为空（[审计](https://akhq.io/docs/configuration/audit/)）。审计事件发往你选定的 Kafka topic，便于接入 SIEM 管道，但也意味着记录存放在一个你同样有管理权限的集群里。

这两点与其说是缺陷，不如说是运维人员必须有意识地做出的选择。

## Rahdar 的不同之处 {#where-rahdar-is-different}

### 变更先预览 {#changes-are-previews-first}

在 Rahdar 中，没有任何破坏性操作是点一下就执行的。consumer group 的 [offset 重置](/zh/blog/2026-12-reset-kafka-consumer-group-offsets-safely)会显示每个分区的当前 offset、目标 offset，以及 group 将跳过或重读的记录数。[删除 topic](/zh/blog/2026-12-delete-kafka-topic-safely) 会点名仍在其上有 offset 的 group，并估算将删除的记录。truncate 会列出每个会丢失未读记录的 group。然后：

- 操作只能凭预览的 etag 执行，期间若有成员加入或 topic 被重建，就会被判定为过时并拒绝；
- 确认按钮写明数量，需要长按；
- 在开启审批关卡的地方，执行前要第二个人批准，届时会再检查一遍；
- 审计事件在调用 broker 之前写入，结束后补上结果，并带上相关的 offset 或估算值。

![在 Rahdar 中从 offset 5 开始浏览一个 Kafka topic 的消息：每条记录的分区、offset、时间、key、大小、header 和 body，上方是 SQL WHERE 过滤](/blog/2026-12-akhq-alternative-akhq-vs-rahdar/messages-light.webp)

### 数字会说明自己有多可靠 {#numbers-say-how-sure-they-are}

从各分区加总得到的 Kafka lag 往往是估算，Rahdar 会直说（“≈ 12 400”，并附原因），而不是打印一个看似确定的整数。读不到的数字显示为 **Unavailable**，绝不显示为 0。[为什么 lag 是估算](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)解释了其中的算法。

### 能动手的助手，守同样的规矩 {#assistants-that-can-act-under-the-same-rules}

AKHQ 0.29.2 带有 MCP 服务器；其源码中的工具都是读取类：搜索 topic、group、schema 和 ACL，查找消息，获取详情。如果开启了 MCP 而关闭了安全功能，它会在启动时发出警告，因为此时端点会匿名暴露 topic 数据。这是一个合理且保守的设计。

Rahdar 的 MCP 服务器也允许助手做变更，因为它有能力兜住：每个变更工具都先预览，只能凭预览的 etag 执行，`confirm` 必须写出 group 或 topic 的名字，开启关卡的地方还要挂起等待审批。密钥的权限不会超过其所有者，可以限定为指定工具，每次调用（包括只读调用）都以该用户的名义记入审计。[MCP 那篇文章](/zh/blog/2026-12-kafka-mcp-server-for-claude-and-cursor)给出了 Claude Code、Claude Desktop 和 Cursor 的客户端配置。

### 三个系统，一个全局视图 {#one-estate-for-three-systems}

如果你同时运行 RabbitMQ 或 ActiveMQ Artemis，Rahdar 会把它们和 Kafka 放在一起，用同一把尺子评估健康状况，通用页面（订阅、目的地、浏览、告警、审计）在每个系统上都使用该系统自己的术语。Rahdar 构建在 [OpenBroker](/zh/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis) 之上，这是一个开源 Java SDK，用一套 API 对接这三个系统。

## 什么时候 AKHQ 更合适 {#when-akhq-is-the-better-choice}

- 你只运行 Kafka，并且需要在图形界面里使用 ksqlDB，或 TIBCO、Glue 的 schema registry。
- 你需要带条件组、RE2 正则和可分享链接的消息搜索。
- 你不想要数据库，审计事件写进一个 Kafka topic 就够用。
- 你的控制台主要用来看，变更走其他流程。

以下情况 Rahdar 更合适：控制台就是生产变更发生的地方，你希望每次变更都被预览、校验、在关键处审批并留下记录；助手不仅要读，还要动手；或者 Kafka 与 RabbitMQ、ActiveMQ Classic 或 Artemis 并存。

## 试一试 {#try-it}

Rahdar 采用 Apache-2.0 协议，[快速开始](/zh/guide/quickstart)几分钟就能用 Docker Compose 跑起来。要比较的不止两个？也读读 [Kafbat UI 与 Rahdar 对比](/zh/blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar)。如果发现我们对 AKHQ 有说错的地方，请提 issue，我们会修正；如果本文对你有帮助，在 [GitHub](https://github.com/sudoitir/rahdar) 上点个 Star，能帮更多人找到 Rahdar。
