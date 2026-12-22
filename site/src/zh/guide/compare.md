---
title: "与其他控制台的比较"
seoTitle: "与 Kafbat UI、AKHQ、RabbitMQ Management 的比较 | Rahdar"
description: "什么时候 Rahdar 比 Kafbat UI、AKHQ 或 RabbitMQ 管理界面更合适，什么时候应该选择它们。"
---

# 与其他控制台的比较 {#compared-with-other-consoles}

Rahdar 是我们开发的，所以请把本页当作有出处的观点来读。关于其他产品的信息来自它们各自截至 2026 年 12 月 12 日的文档，每篇完整比较都附有链接。如果有错误或过时的内容，请[提交 issue](https://github.com/sudoitir/rahdar/issues)。

## 该选哪一个 {#which-one-to-choose}

- **Kafbat UI**：只运行 Kafka，想要一个不带数据库的容器，需要 ksqlDB 或 AWS Glue，或者需要托管 Kafka 的现成登录方式。
- **AKHQ**：只运行 Kafka，以查看为主、很少修改，并且需要它的消息搜索，或者 TIBCO、AWS Glue registry。
- **RabbitMQ 管理界面**：少数几个人管理一个 RabbitMQ 集群。无论如何都请保留它，Rahdar 通过它读取 RabbitMQ。
- **Rahdar**：Kafka、RabbitMQ、ActiveMQ 或 Artemis 并存，或者有人和助手在控制台里修改生产环境，每次变更都需要预览、第二个人确认或留下记录。

## Kafka 控制台 {#kafka-consoles}

| | Rahdar | Kafbat UI | AKHQ |
| --- | --- | --- | --- |
| 支持的系统 | Kafka、RabbitMQ、ActiveMQ Classic、Artemis | Kafka | Kafka |
| 需要数据库 | **需要，PostgreSQL** | 不需要 | 不需要 |
| ksqlDB | **不支持** | 支持 | 支持 |
| Kafka Connect | 支持 | 支持 | 支持 |
| Schema registry | 兼容 Confluent | 兼容 Confluent，AWS Glue 通过插件 | Confluent、TIBCO、AWS Glue |
| 重置 offset | 按分区预览，预览后若有变化则拒绝执行 | 支持 | 支持 |
| 第二个人审批 | 支持，由[你设定的策略](/zh/guide/approvals)决定哪些变更需要审批 | 文档中未提及 | 文档中未提及 |
| 审计日志 | 每次变更，在调用 broker 之前写入 | 支持 | 选定的操作，写入 Kafka topic |
| 登录 | 本地用户加第二因素、OIDC、API 密钥，LDAP 通过插件 | OAuth 2.0、LDAP、basic、云 IAM | Basic、LDAP、OIDC、GitHub、header、JWT、AWS MSK IAM |
| MCP 服务器 | 读取和变更 | 支持 | 读取 |
| 协议 | Apache-2.0 | Apache-2.0 | Apache-2.0 |

完整比较：[Kafbat UI 与 Rahdar](/zh/blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar)、[AKHQ 与 Rahdar](/zh/blog/2026-12-akhq-alternative-akhq-vs-rahdar)。

## RabbitMQ 管理界面 {#the-rabbitmq-management-ui}

| | Rahdar | RabbitMQ 管理界面 |
| --- | --- | --- |
| 安装 | 一个容器加 PostgreSQL | 随 RabbitMQ 提供 |
| 显示范围 | 你注册的每个集群 | 你打开的那个集群 |
| 修改策略或权限 | 预览会匹配什么、会收回什么 | 保存后立即生效 |
| 变更记录 | 每次变更及其结果 | HTTP 访问日志，默认关闭 |
| 创建用户、导入 definitions | **不支持** | 支持 |

完整比较：[RabbitMQ 管理界面与 Rahdar](/zh/blog/2026-12-rabbitmq-management-ui-alternative)。

## 与现有控制台并行试用 {#try-it-beside-yours}

Rahdar 可以查看你现有控制台所连接的同一批集群。[一条命令](/zh/guide/quickstart#try-it)就能带着示例 broker 启动它，你也可以在其中注册自己的 broker。
