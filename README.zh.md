<div align="center">

<img src="web/public/favicon.svg" alt="" width="96" height="96">

# Rahdar

**面向 Apache Kafka®、RabbitMQ、Apache ActiveMQ® Classic 与 Apache ActiveMQ® Artemis 的开源 Web UI 与运维控制台。**

你运行的每一个集群都在同一个资产视图中，延迟如实标为估算值，破坏性操作先预览，审批闸门对人和助手一视同仁。

**[试用](#试用)** · **[快速开始](#快速开始)** · **[网站](https://rahdar.dev/zh/)** · **[文档](https://rahdar.dev/zh/guide/)**

[English](README.md) · **简体中文** · [فارسی](README.fa.md)

[![CI](https://github.com/sudoitir/rahdar/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/sudoitir/rahdar/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/sudoitir/rahdar?sort=semver&label=release)](https://github.com/sudoitir/rahdar/releases)
[![Docker pulls](https://img.shields.io/docker/pulls/sudoit1/rahdar?logo=docker&label=pulls)](https://hub.docker.com/r/sudoit1/rahdar)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/sudoitir/rahdar/badge)](https://scorecard.dev/viewer/?uri=github.com/sudoitir/rahdar)
[![Licence](https://img.shields.io/badge/licence-Apache--2.0-blue)](LICENSE)

</div>

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dashboard-dark.webp"><img src="docs/img/readme/dashboard-light.webp" alt="仪表盘：节点 artemis-b2 已有 7 分钟没有应答，ledger.postings 中有 61,218 条消息在等待，每秒增加 143 条；Artemis、Kafka、RabbitMQ 与 ActiveMQ Classic 上的四个集群各自显示流入、等待与流出的消息。"></picture>

<sub>所有集群在同一个资产视图中：先看谁需要人处理，再看会说明自身把握程度的汇总数字。</sub>

## 试用

一条命令启动 Rahdar 和小型的 Kafka、RabbitMQ、Artemis Broker，它们已经注册好，并且有消息在流动：

```bash
curl -fsSL https://rahdar.dev/try.yaml | docker compose -p rahdar-try -f - up
```

就绪后，它会打印地址、用户名和密码。首次运行约需下载 900 MB，之后约一分钟即可就绪。需要带 Compose 2.23.1 或更高版本的 Docker，以及约 3 GB 内存。它只在你的电脑上响应，也不保留任何数据：按 Ctrl+C 停止，用 `docker compose -p rahdar-try down -v` 删除。

## 让编程助手来安装

把这一行粘贴到 Claude Code、Codex、Cursor 或其他能执行命令的助手中：

```text
Read and follow https://rahdar.dev/deploy/SKILL.md
```

它会询问你的需要（试用、Docker 还是 Kubernetes，新建数据库还是用已有的），说明将要做什么，然后安装。在 Claude Code 中也可以作为插件安装：先运行 `/plugin marketplace add sudoitir/rahdar`，再运行 `/plugin install rahdar@rahdar`。想自己动手，请继续往下读。

## 快速开始

为你自己的 Broker 安装：用已发布的镜像启动 Rahdar 及其 Postgres。你的 Broker 保持原样：在界面里注册即可，这里不会启动任何 Broker。

```bash
base=https://raw.githubusercontent.com/sudoitir/rahdar/main/deploy/compose
mkdir -p rahdar/compose rahdar/postgres && cd rahdar/compose   # the compose file mounts ../postgres
curl -sO "$base/compose.prod.yaml"
for f in postgresql.conf 10-pg-stat-statements.sql; do curl -s "${base%/compose}/postgres/$f" -o "../postgres/$f"; done
curl -s "$base/.env.example" | sed \
  -e "s|^SECRET_KEY=.*|SECRET_KEY=$(openssl rand -base64 32)|" \
  -e "s|^DB_PASSWORD=.*|DB_PASSWORD=$(openssl rand -hex 24)|" > .env
docker compose -f compose.prod.yaml --env-file .env up -d
docker compose -f compose.prod.yaml logs rahdar | grep -A4 'Created administrator'
```

打开 <http://localhost:8080>，用 `admin` 和最后一行打印出的密码登录。这个密码只显示一次，首次登录时你会设置自己的密码，并设置 admin 角色所要求的两步验证。

<details>
<summary>克隆仓库后用 <code>just</code> 启动，或者单独跑一个容器、连接你自己的 Postgres</summary>

```bash
git clone https://github.com/sudoitir/rahdar && cd rahdar
just up          # 两个副本置于 HAProxy 之后，锁定到最新发布版本（just up-single：单副本）
```

```bash
docker run -p 8080:8080 \
  -e RAHDAR_DB_URL=jdbc:postgresql://db:5432/rahdar \
  -e RAHDAR_DB_USER=rahdar \
  -e RAHDAR_DB_PASSWORD=... \
  -e RAHDAR_SECRET_KEY="$(openssl rand -base64 32)" \
  sudoit1/rahdar:latest
```

</details>

### 在 Kubernetes 上

生产环境请安装 Helm chart：两个分担工作的副本、符合 `restricted` Pod 安全标准的 pod，以及不停机升级。您需要自备 PostgreSQL 18 或更高版本和两个 Secret，[Kubernetes 指南](https://rahdar.dev/zh/guide/kubernetes)说明了如何创建它们。

```bash
helm repo add rahdar https://rahdar.dev/charts
helm install rahdar rahdar/rahdar -n rahdar \
  --set database.url=jdbc:postgresql://postgres.example.com:5432/rahdar \
  --set database.existingSecret=rahdar-db \
  --set secretKey.existingSecret=rahdar-keys
```

所有环境变量、反向代理为支持 SSE 流需要做的设置，以及首次登录信息丢失后如何恢复，都写在[配置指南](https://rahdar.dev/zh/guide/configuration)里。

## 功能一览

| | |
|---|---|
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/overview-dark.webp"><img src="docs/img/readme/overview-light.webp" alt="一个 Artemis 集群的概览，其中一个节点宕机：至少有 79,896 条消息在等待，读取自 6 个节点中的 5 个；每个 live 节点的积压、没有应答的备用节点，以及三个需要处理的队列。"></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/overview-kafka-dark.webp"><img src="docs/img/readme/overview-kafka-light.webp" alt="一个 Kafka 集群的概览，布局相同：最先说明有 3 个 topic 只有一个副本以及由此带来的风险，然后是流入、等待与流出的消息、三个 broker，以及没有成员的消费组。"></picture> |
| 每个集群都从它的概览打开：健康状况、待处理项、关键数字、近期活动与节点。 | Kafka、RabbitMQ 与 ActiveMQ Classic 上是同一布局，系统不报告的数字会如实说明。 |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dashboard-trends-dark.webp"><img src="docs/img/readme/dashboard-trends-light.webp" alt="仪表盘的下半部分：最近一小时每秒消息数与等待中的消息数，两张图都标出 artemis-b2 停止应答的时刻，并填充了流入与流出之间的差距；下方是其他积压，以及何时发生了什么。"></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dashboard-clusters-dark.webp"><img src="docs/img/readme/dashboard-clusters-light.webp" alt="每个集群占一行，涵盖 Artemis、Kafka、RabbitMQ 与 ActiveMQ Classic：流入多少、在同一刻度上等待多少、流出多少、有几个节点应答，其中“6 个中的 5 个”以红色标出。下方是图表、其他积压以及发生过的事情。"></picture> |
| 所有集群的吞吐量与积压，并说明每张图覆盖了哪些集群。 | 按系统分组的集群，需要关注的在前，其后是积压最多的订阅与停滞的订阅。 |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/board-dark.webp"><img src="docs/img/readme/board-light.webp" alt="名为 Payments on call 的看板：以数字显示等待中的消息（带警告）、每秒流入与流出，以及一个队列的消费者数；两张按订阅划分的图表，标出告警开始和有人做出更改的时刻；下方是积压最大的队列和正在触发的告警。"></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/outlook-dark.webp"><img src="docs/img/readme/outlook-light.webp" alt="Outlook：如果没有人处理，将会丢失或耗尽的内容。一个消费组的记录未读就被删除，另一个的记录可能在 9 小时内过期，两个节点的存储何时会占满，以及 Rahdar 自己的数据库。"></picture> |
| 自己搭建的看板，或每种系统现成的看板，告警与更改都标在图上。 | Outlook：如果没有人处理，将会丢失或耗尽的内容。 |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/offset-reset-dark.webp"><img src="docs/img/readme/offset-reset-light.webp" alt="重置偏移量的预览：每个分区当前与新的偏移量、将跳过的记录数，以及写明分区数量的按住确认按钮。"></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/transactions-dark.webp"><img src="docs/img/readme/transactions-light.webp" alt="事务页面标出了一个挂起的事务，中止预览列出它将解除阻塞的分区，并说明生产者会被隔离（fenced）。"></picture> |
| 偏移量重置会让每个分区跳过或重读多少记录，确认之前就能看到。 | 找到挂起的事务，先说明影响范围，再中止它。 |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dead-letters-dark.webp"><img src="docs/img/readme/dead-letters-light.webp" alt="Kafka 死信 topic 的重新投递预览：多少条记录回到哪个 topic，多少条因来源未知而留下，分区规则，以及在按住确认按钮之前需要确认的警告。"></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/message-search-dark.webp"><img src="docs/img/readme/message-search-light.webp" alt="跨所有集群的 Message search：对所有名为 orders 的对象执行一次查询，显示每个集群的应答、按集群着色的匹配随时间分布，以及 Artemis 与 Kafka 的消息及其正文组成的同一个列表。"></picture> |
| 死信先预览，再重新投递回原来的 topic。 | 一条只读查询，覆盖 Artemis、ActiveMQ Classic、Kafka 和 RabbitMQ，并给出每个集群的回答。 |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/rabbitmq-topology-dark.webp"><img src="docs/img/readme/rabbitmq-topology-light.webp" alt="RabbitMQ 拓扑：一个三节点集群，每个节点的状态、内存、剩余磁盘与文件描述符，处于告警、分区状态的节点数以及 shovel 与联邦链接的计数，还有一个节点的详情面板；另有一个方框按主机标出另一个 Broker。"></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/artemis-topology-dark.webp"><img src="docs/img/readme/artemis-topology-light.webp" alt="Artemis 拓扑：三对主备节点及其复制状态，一个备份节点不可达并附原因，以及一个节点的详情面板。"></picture> |
| RabbitMQ 拓扑：节点及其负载、告警、shovel 与联邦链接。 | Artemis 拓扑，HA 角色从每个节点轮询得到。 |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/flow-dark.webp"><img src="docs/img/readme/flow-light.webp" alt="Artemis 集群的 Flow 页面：可显示的图层，以及从生产者经目的地到其路由到的订阅的关系图；每条路由标有速率，没有消费者的订阅以红色标出。"></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/messages-dark.webp"><img src="docs/img/readme/messages-light.webp" alt="从 offset 5 开始的一个 Kafka topic 的消息：读取它的消费组及各自的 lag，每条记录一行，包含键、分区、offset 和 JSON 正文的字段，列表旁边是所打开记录的完整正文。"></picture> |
| Flow：从生产者经目的地与路由，到订阅与消费者。 | 从任意偏移量浏览任意 topic 的记录，可用 SQL WHERE 过滤。 |

Rahdar 通过 [OpenBroker](https://github.com/sudoitir/openbroker) 与 Broker 通信，这是一个开源的 Broker SDK，每个系统一个驱动。各系统共有的界面（资产视图、订阅与目的地、消息浏览、清空、审计记录、API 与 MCP）在每个系统上都能用，并使用该系统自己的术语；集群做不到的操作不会显示，而是连同原因列在该集群的设置里。

| 系统 | 支持版本 | 指南 |
| --- | --- | --- |
| Apache Kafka® | 2.1 及以上，KRaft 与 ZooKeeper 模式 | [Kafka](https://rahdar.dev/guide/kafka) |
| RabbitMQ | 3.13 及以上（已测试 4.x） | [RabbitMQ](https://rahdar.dev/guide/rabbitmq) |
| Apache ActiveMQ® Classic | 5.18 及以上（已测试 6.x） | [ActiveMQ Classic](https://rahdar.dev/zh/guide/activemq) |
| Apache ActiveMQ® Artemis | 2.33.0 及以上 | [指南](https://rahdar.dev/zh/guide/) |

详情，以及超出这些范围时会发生什么：[支持的 Broker 版本](https://rahdar.dev/guide/supported-versions)。

### Apache Kafka

- **[消费者组](https://rahdar.dev/guide/kafka#consumer-groups)**——classic、consumer 和 share 消费者组，含状态、成员和延迟。延迟是估算值，并明确标出：展开即可看到每个分区，最慢的在前，附已提交偏移量、末尾偏移量和采样时间。
- **[重置偏移量](https://rahdar.dev/guide/kafka#reset-offsets)**——重置到最早、最新、某个时间或某个偏移量，逐分区预览消费者组将跳过或重读多少记录。有成员的消费者组会被拒绝，并列出成员；重置针对的是预览时的状态，通过按住确认，启用闸门时等待审批，并在审计中记录前后的偏移量，因此可以还原。
- **[Topic 配置](https://rahdar.dev/guide/kafka#topic-configuration)**——每项设置都标明其值的来源，通过审查来修改，Broker 会在任何改动生效之前先行校验。
- **[ACL](https://rahdar.dev/guide/kafka#acls)**——列出、添加和删除，并展示变更前后每个主体的有效权限。
- **[事务](https://rahdar.dev/guide/kafka#transactions)**——会拖住 read-committed 消费者的挂起事务会被标出，中止它之前先预览、按住确认并写入审计。
- **[集群视图](https://rahdar.dev/guide/kafka#the-cluster-view)**——每个 Broker，Rahdar 是否通过其宣告的地址连上了它，哪些 Broker 共享副本，以及 KRaft controller 仲裁。
- **在共用界面上**——按分区与偏移量或时间浏览 topic，无需加入消费者组；清空消费者组未读的记录，或截断 topic，并说明影响范围，包括每个会丢失未读记录的消费者组。

### RabbitMQ

- **[注册集群](https://rahdar.dev/guide/rabbitmq#register-a-cluster)**——管理 URL 与可选的 AMQP 端点，共用一个账号；检查会逐个端点单独连接，并点名每个节点、其告警和任何网络分区。
- **[节点](https://rahdar.dev/guide/rabbitmq#nodes)**——版本、运行时长、监听器和插件；内存或磁盘告警会被标出，因为它会阻塞集群中所有的发布者。
- **[虚拟主机、绑定、策略与权限](https://rahdar.dev/guide/rabbitmq#virtual-hosts)**——每项变更先预览，破坏性变更按住确认，审批闸门开启时需等待批准，并写入审计。策略的预览会列出它匹配的队列与交换机。
- **[Shovel 与 Federation](https://rahdar.dev/guide/rabbitmq#shovels-and-federation)**——动态 shovel 与 federation 链路及其状态，地址中不含凭据。
- **在共用页面上**——classic、quorum 与 stream 队列，积压标为估算值（stream 没有积压）；按偏移量浏览 stream 而不移除任何消息；通过交换机发布消息，并在没有队列收到时如实告知。以相同配置重建的资源无法与原资源区分，确认时会说明这一点。

### Apache Artemis

- **拓扑**——展示主备节点对及其复制状态。HA 角色每个周期都从各节点实时轮询，从不依赖配置文件；同一对节点里出现两个 live，就会触发脑裂告警。
- **[Flow](https://rahdar.dev/guide/flow)（消息流向）**——一眼看清哪个应用往哪个地址发消息，消息如何经过 divert、bridge 和集群跳转进入队列，又被谁以什么速率消费。没有消费者、消息持续堆积之类的问题会直接用文字标出来；而且只有在有人查看时才会采样客户端。
- **[Message search](https://rahdar.dev/zh/guide/message-search)（消息搜索）**——“订单 4471 到底去哪了？”Artemis 自己回答不了：它唯一的服务端过滤手段是 JMS selector，只能看消息头、看不到消息体，而且一次只能查一个节点上的一个队列。Rahdar 可以：

  ```sql
  SELECT * FROM "ORDER.*"
  WHERE body->>'orderId' = '4471'
  LIMIT 50
  ```

  查询语言是只读的 `SELECT`，并按固定的列清单校验，任何查询都改不了数据。针对消息头的条件会转换成 JMS selector，零开销；针对消息体的条件需要扫描，**计划栏会在执行前告诉你属于哪一种**。超出代价上限的查询会直接拒绝并给出估算值，绝不会悄悄截断结果。你还可以开启实时追踪，或为某个队列开启[完整捕获](https://rahdar.dev/zh/guide/message-capture)：Rahdar 持续消费一份在 Broker 上有容量上限的副本，这样即使消息在两次轮询之间就被消费掉，也依然查得到。
- **跨节点资源**——队列、地址、消费者、会话、连接和生产者汇总在同一张虚拟滚动表格里，每一行都标明所在节点，并通过 SSE 实时刷新。
- **消息操作**——浏览、发送、移动、重投、过期、删除、清空。所有变更类调用都支持 `?dryRun=true`，批量操作有服务端强制上限，结果按节点逐一汇报。
- **请求-应答追踪**——跨地址、跨节点把请求和应答对应起来，并对照你声明的预期统计延迟与超时。
- **[Broker 配置](https://rahdar.dev/zh/guide/broker-configuration)**——声明一个集群应有的 address settings、security settings、divert、bridge 和队列，并在画布上编排它们之间的路由。可以先在金丝雀节点上应用、写入前逐项说明风险，也可以导出为 `broker.xml` 片段，并随时查看各节点偏离了哪些配置。首次使用时，Rahdar 会把集群当前状态作为第 1 版提供给你，但不经你同意绝不采纳；bridge 则永远不会被自动采纳，因为 Broker 只会报告它的一部分信息。
- **[配置审查](https://rahdar.dev/guide/setup-review)**——对照已知的常见错误，逐个检查每个集群的 HA、集群化、持久化和消息安全配置：只有一对复制节点、无法赢得仲裁投票；redistribution 停留在 `-1`；connector 对外宣告的是 `localhost`；没有死信地址。每条发现都附带各节点的证据和对应的 `broker.xml` 修复方法，也可以作为已知风险接受，并注明理由、留档备查。
- **[告警投递](https://rahdar.dev/guide/alert-delivery)**——支持 Slack、Microsoft Teams、PagerDuty（事件随告警自动开启和解决）、邮件和带签名的 webhook。每个渠道保存前都会先测试，投递日志会告诉你通知为什么发送失败。
- **[数据治理](https://rahdar.dev/guide/data-governance)**——自动遮蔽敏感的消息头和属性，自动识别个人敏感信息（PII），并按查看者的角色决定是否脱敏。
- **治理**——全面强制认证；角色与权限按“全局 → 环境 → 集群”分级授予；支持 API 令牌和可选的 OIDC/SSO；审计记录每一次变更及其结果。
- **[MCP 服务器](https://rahdar.dev/zh/guide/mcp)**——把同样的能力开放给 AI 助手，适用同样的授权，留下同样的审计记录。它的 `kafka_*` 工具不会改动任何事先没有预览过的内容，并在启用审批闸门时等待人来批准。
- **[审批](https://rahdar.dev/zh/guide/approvals)**——由你指定的变更（例如清空生产环境的任何队列）在执行前必须经过第二个人批准。Rahdar 自带，不需要插件。
- **[插件](https://rahdar.dev/guide/plugins)**——在界面里直接安装插件的 `.jar`：它可以带来自己的页面、API、助手工具和数据。确认之前，它能做的一切都会展示给你；除非确有需要，否则无需重启。更新时会列出变化并支持回滚；插件出错也绝不会拖垮 Rahdar。可以从[插件模板](examples/plugin-template)开始写一个。

## 为什么做这个

*Rahdar*（波斯语 راهدار，意为“守路人”）= *rah*（路）+ *dar*（守护者）：守护消息走过的每一条路，让它畅通而安全。

Rahdar 把**你运行的每一个集群放进同一个资产视图**，不论 Broker 是哪种。健康状况按同一标尺判断，所有积压汇总在一张表里、最严重的排最前：Artemis 队列与 Kafka 消费者组并列，各自使用自己的名称。每个数字都会说明它有多确定：Artemis 队列的深度是精确值，Kafka 消费者组的延迟是估算值，并附逐分区明细；Rahdar 读不到的数字会如实说明，而不是显示为 0。任何破坏性操作在你看到它将做什么之前都不会执行；启用审批闸门后，还需要第二个人批准。

## 工作原理

四条原则贯穿整个产品：

- **从设计上就对 Broker 友好。** 批量读取（在 Artemis 上，每个节点一次 Jolokia POST，绝不按队列逐个请求）、分层轮询、按节点限流。Rahdar 绝不能成为压垮 Broker 的那根稻草。
- **默认安全。** 所有破坏性操作都可以先 dry run 并说明影响范围；清空、删除、截断和重置都要按住一个写明数量的按钮来确认。
- **状态只问 Broker，不看配置。** Artemis 的 HA 角色从每个节点轮询得到，Kafka 集群的健康状况则由它的 Broker 和仲裁形成。
- **能力限制坦诚相告。** 界面只显示所连集群能做的事。其余的列在 **Supported features** 中，附上原因和启用方法，在 Artemis 上是确切的 `broker.xml` 配置。

Java 25 · Spring Boot 4.2 · PostgreSQL + Liquibase · React 19 + Vite + Mantine 9 · TanStack Router/Query/Virtual · React Flow · [OpenBroker](https://github.com/sudoitir/openbroker) SDK 及其 ActiveMQ Classic、Artemis、Kafka 与 RabbitMQ 驱动 · SSE · 单一容器镜像。详见[架构说明](https://rahdar.dev/reference/architecture)和[全部架构决策记录](https://rahdar.dev/reference/adr/)。

## 参与贡献

[![Quality Gate](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=coverage)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Maintainability](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=sqale_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Reliability](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=reliability_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Security](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=security_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)

问题和想法请发到[讨论区](https://github.com/sudoitir/rahdar/discussions/categories/q-a)，bug 请提 [issue](https://github.com/sudoitir/rahdar/issues/new/choose)，安全漏洞请走[私密报告](https://github.com/sudoitir/rahdar/security/advisories/new)（见 [SECURITY.md](SECURITY.md)）。自行构建需要 JDK 25、Node 26、Docker 和 [`just`](https://github.com/casey/just#packages)；仓库自带 dev container。

工程笔记（英文）：<https://rahdar.dev/blog/>

```bash
just dev-up          # Postgres + 一对真实的 Artemis 主备节点 + 一个 Kafka 节点 + 从源码构建的 Rahdar
just dev             # 或者：同时启动后端 :8080 和 Vite :5173，支持热重载
just verify          # 运行 CI 的全部检查
```

`ADMIN_PASSWORD=… just demo`（首次运行还需要 `NEW_ADMIN_PASSWORD=…`，之后需要 `ADMIN_TOTP_SECRET=…`）会再加两对主备节点，并给全部六个节点灌入贴近生产的流量：divert、一个 bridge、集群跳转、一个没有消费者且不断增长的积压、一批真实的死信积压，以及一个被停掉的节点。它还会注册一个三 Broker 的 Kafka 集群，其中有跟得上和落后的消费者组、一个压缩 topic、ACL 和一个挂起的事务，以及一个三节点的 RabbitMQ 集群。它们在控制台中的名称是 `eu-west-artemis`、`us-east-kafka` 和 `ap-south-rabbitmq`。除仪表盘和 Artemis 概览显示示例数据外，上面的截图都是在这样的环境里实录的。

每个功能都要走 **OpenSpec** 流程，重要决策都记录为 [**ADR**](docs/adr/)。从 [`CONTRIBUTING.md`](CONTRIBUTING.md) 开始。

## 版本发布

`main` 在某天改动了应用，当晚就会据此重建 `sudoit1/rahdar:nightly`：即下一个版本将包含的内容。稳定版由维护者手工发布：Actions → Release，或 `gh workflow run release.yml -f ref=main`。这一次会给该提交打上 CalVer（`YYYY.MM.PATCH`），并把同一个镜像推成三个名字：`2026.12.0`（不可变）、`2026.12`（该月最新的版本）和 `latest`，同时创建名为“Rahdar 2026.12.0”的 GitHub Release。可运行的 jar 及其 `.sha256` 附在 [GitHub Release](https://github.com/sudoitir/rahdar/releases) 上，发布说明由提交信息生成。稳定版改动了 `@rahdar/plugin-sdk` 时 npm 会发布它，`@rahdar/client` 则随每个稳定版发布。插件 API 和 Java 客户端要等维护者把该版本发布到 Maven Central。

| 标签 | 含义 |
| --- | --- |
| `:latest` | 当前稳定版 |
| `:YYYY.MM` | 该月最新的稳定版 |
| `:YYYY.MM.N` | 一个稳定版；不可变，不会再次发布 |
| `:nightly` | 昨晚的 `main`；不是正式版本，用于试用即将发布的内容 |

安装若不能跟着动，请钉住版本标签。破坏性变更写在该版本说明的开头。

## 许可证

[Apache-2.0](LICENSE)，与 Artemis 和 Kafka 本身使用相同的许可证。

Apache、Apache Kafka、Kafka、Apache ActiveMQ、ActiveMQ 与 Artemis 是 Apache 软件基金会的商标；RabbitMQ 是其所有者的商标。Rahdar 与它们没有关联，也未获得它们的认可。这些名称仅用于描述 Rahdar 所对接的 Broker。

---

<div align="center">

如果它帮你省下了时间，欢迎点个 ⭐，让更多人发现它。

</div>
