---
title: "MCP 服务器"
seoTitle: "Kafka、RabbitMQ 和 Artemis 的 MCP 服务器 | Rahdar"
description: "Rahdar 支持 Model Context Protocol，AI 助手可以针对你的真实集群回答问题，权限授予和审计记录与真人操作完全一致。"
---

# MCP 服务器 {#mcp-server}

Rahdar 支持 [Model Context Protocol](https://modelcontextprotocol.io)，
AI 助手可以直接查询你的真实集群来回答“`ORDERS.DLQ` 为什么积压”这类问题，
不必靠猜。

Rahdar 提供的是**面向意图**的工具，例如 `diagnose`、
`message_action`、`artemis_config_change`，而不是 REST API 的镜像。
镜像式的接口会把模型的上下文耗在接口细节上，还要由模型自己拼出诊断结论；
所以这里的工具按用户会问的问题来设计
（[ADR-0045](/reference/adr/0045-mcp-server-is-a-capability-surface)）。

## 获取密钥 {#get-a-key}

登录 → 头像菜单 → **Account** → **API keys** → **New key** → 选择过期时间、
密钥携带的范围和权限，也可以限定它能调用的 **MCP tools** → 复制密钥值。
密钥值只显示一次。不属于任何人的用途，请使用[服务账号](./teams-and-permissions.md#service-accounts)的密钥。

- **过期。** 每个密钥都会过期，有效期最长不超过本安装设置的最大生命周期
  （默认 90 天，见 *Settings → API tokens → Maximum lifetime*）。调低最大值后，
  现有密钥的有效期会立即缩短。
- **工具。** 限定了工具名单的密钥只能看到这些工具，外加
  `rahdar_help`。其余工具不会列出，也不会向它描述；调用这些工具时，
  返回的结果与调用一个不存在的工具完全相同。
- **轮换。** **Rotate** 会为该密钥签发新的密钥值，旧值在轮换重叠期内（默认 24 小时）
  继续有效，因此更新助手配置时不必停机。密钥本身保留原有的权限和过期时间。
- **限流。** 每个密钥每分钟最多 600 个请求，并发最多 8 个；同一用户名下所有密钥
  合计每分钟最多 1,200 个请求。每个响应都带有
  `RateLimit-Limit`、`RateLimit-Remaining` 和 `RateLimit-Reset`，超出限额的
  请求会收到 `429` 和 `Retry-After`。
- **用量** 按天显示每个密钥的请求数，以及其中被拒绝、被限流或失败的数量。
  拥有 *See and revoke every user's API tokens* 权限的管理员，可以在
  **Admin → API keys** 下看到所有密钥，未使用的密钥会被标记，任何密钥都可以吊销
  （[ADR-0136](/reference/adr/0136-token-rotation-lifetime-cap-limits-and-usage)）。

## 连接 {#connect}

向与界面同源的 `POST /mcp` 发请求，把密钥作为 bearer token 传入。

```json
{
  "mcpServers": {
    "rahdar": {
      "type": "http",
      "url": "https://rahdar.example.com/mcp",
      "headers": { "Authorization": "Bearer as_..." }
    }
  }
}
```

使用 MCP 2026-07-28 的客户端和使用更早版本的客户端连接同一个地址，看到的工具也相同。
其他网站的网页不能调用它：`Origin` 不是 Rahdar 自身地址的请求会得到 `403`。

不用客户端，也可以直接做冒烟测试：

```bash
curl -s https://rahdar.example.com/mcp \
  -H "Authorization: Bearer as_..." \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
```

`scripts/mcp-config-e2e.sh` 在开发环境上通过这条通道跑完整个配置流程：
握手、`tools/list`、声明、生成计划、拒绝过期计划、应用、收敛，
以及每一种读取；跑完后会清除它应用的内容，因此可以反复运行。

## 提供的内容 {#what-is-there}

| 类型 | 名称 | 用途 |
|---|---|---|
| Tool | `rahdar_help` | 目录本身：每个工具、它的读写性质和参数 |
| Tool | `estate_overview` | 这个密钥能看到的所有集群中需要关注的事项，以及总数；从这里开始 |
| Tool | `diagnose` | 诊断一个集群（每个节点的 HA 角色、脑裂、复制滞后、正在触发的告警），或端到端诊断一个订阅 |
| Tool | `list_resources` | 按 `role` 列出目的地、订阅、路由、连接、通道、消费者和生产者，每一项都带有 id 和 kind |
| Tool | `metric_series` | 一个指标按时间分桶的时间序列 |
| Tool | `artemis_config_diff` | 以多数节点为基准，对比每个节点的配置：哪些键发生漂移，哪些节点不同 |
| Tool | `artemis_config` | 集群的声明配置、各节点的漂移、`broker.xml` 片段，或过去的应用记录 |
| Tool | `browse_messages` | 浏览订阅或 topic 的消息头，或按 id 取一条消息体；对 topic，`filter` 是 SQL WHERE，返回结果会说明扫描了哪些内容 |
| Tool | `trace_request_reply` | 请求-应答流、延迟和超时统计、已配置的预期 |
| Tool | `activity_log` | broker 事件，或 Rahdar 自身的审计记录 |
| Tool | `message_action` | 移动 / 重试 / 删除 / 过期 / 清空 |
| Tool | `resource_lifecycle` | 创建、更新、暂停、恢复或销毁订阅或目的地 |
| Tool | `artemis_divert_lifecycle` | 创建或删除 divert |
| Tool | `artemis_config_change` | 声明配置，或以金丝雀优先的方式应用配置，风险需按 id 逐项确认 |
| Tool | `connection_action` | 关闭连接、通道、消费者，或某个目的地的全部消费者 |
| Tool | `send_message` | 入队一条消息（Kafka 上会被拒绝，请改用 `produce_record`） |
| Tool | `produce_record` | 预览要写入 topic 的一条记录，或带上预览返回的 `etag` 真正写入 |
| Tool | `copy_records` | 预览把一个 topic 的记录复制到另一个 topic，或重新投递死信 topic 的记录，再带上预览的 `planHash` 执行；不会删除任何内容 |
| Tool | `describe_topology` | 任意系统的集群，内容与 **Observe → Topology** 所示一致：分组、带状态和负载的节点（broker 没有上报的数值为 null 并附原因）、边、健康概览以及需要关注的事项；需要 `cluster:read` |
| Tool | `prepare_cluster` | 一个打开 **Register cluster** 的链接，地址和用户名已填好；由本人在页面上输入密码、检查连接并注册。带有密码或令牌的调用会被拒绝；需要 `cluster:write` |
| Tool | `kafka_list_groups`, `kafka_describe_group` | 消费者组及其状态、成员和 lag（消费滞后），以及单个消费者组的分区和成员 |
| Tool | `kafka_preview_offset_reset`, `kafka_reset_offsets` | 预览重置会移动什么，以及对照预览执行的重置本身 |
| Tool | `kafka_topic_config`, `kafka_set_topic_config` | topic 的各项设置及其来源，以及修改这些设置 |
| Tool | `kafka_list_acls` | 集群的 ACL |
| Tool | `kafka_change_acls` | 在预览之后添加和删除 ACL |
| Tool | `kafka_list_quotas`, `kafka_set_quota` | 集群的客户端配额，以及在预览之后设置或移除限制 |
| Tool | `kafka_list_connectors`, `kafka_describe_connector` | Connect 连接器（失败的排在前面），以及单个连接器的任务、错误堆栈、设置（密钥已遮盖）和 topic |
| Tool | `kafka_change_connector`, `kafka_control_connector` | 在预览之后创建、修改或删除连接器，以及暂停、恢复或重启它 |
| Tool | `kafka_list_transactions` | 协调器上未结束的事务 id；`hangingOnly` 只找出有问题的：协调器漏掉的未结束事务，以及分区上悬挂的事务（`topic` 可缩小搜索范围） |
| Tool | `kafka_abort_transaction` | 在预览之后，中止协调器漏掉的事务，或按列表返回的 id 中止一个悬挂事务 |
| Tool | `kafka_create_topic`, `kafka_increase_partitions`, `kafka_delete_topic`, `kafka_delete_group` | 在预览之后创建 topic、增加分区或删除 topic，以及删除空的消费者组 |
| Tool | `kafka_list_partitions`, `kafka_list_replication`, `kafka_list_reassignments` | 一个 topic 的分区；副本不足、离线或不在首选 leader 上的分区；正在进行的副本迁移 |
| Tool | `kafka_suggest_replicas`, `kafka_preview_reassign`, `kafka_reassign` | 跨机架的副本放置建议、迁移一个分区的副本会复制多少数据，以及始终限速的迁移本身 |
| Tool | `kafka_preview_cancel_reassignment`, `kafka_cancel_reassignment` | 取消迁移后会留下什么，以及取消迁移 |
| Tool | `kafka_preview_preferred_election`, `kafka_elect_preferred` | 选举首选 leader 会改变什么，以及执行选举 |
| Tool | `kafka_schema_subjects`, `kafka_schema_subject` | schema 的 subject 列表，以及单个 subject 的版本和兼容性 |
| Tool | `kafka_register_schema`, `kafka_set_schema_compatibility`, `kafka_set_schema_binding`, `kafka_delete_subject` | 注册 schema、设置兼容性、选择 topic 的解码方式，以及删除 subject |
| Tool | `rabbitmq_list_vhosts`, `rabbitmq_list_bindings`, `rabbitmq_list_policies`, `rabbitmq_list_permissions`, `rabbitmq_list_shovels` | RabbitMQ 集群的虚拟主机、绑定、策略、权限，以及 shovel 和 federation 链接 |
| Tool | `setup_review` | 集群最近一次的配置审查 |
| Tool | `alert_rule` / `rahdar_setting` | 告警规则；运维设置 |
| Resource | `rahdar://clusters`, `rahdar://permissions`, `rahdar://tools` | 这个密钥能看到什么、能做什么 |
| Resource | `cluster://{id}/topology`, `cluster://{id}/features`, `cluster://{id}/nodes/{nodeId}/settings` | 节点；集群能做什么（逐项功能），以及不能做的原因和启用方法；单个节点的生效设置 |
| Prompt | `triage_cluster`, `investigate_subscription`, `before_you_purge`, `tune_scrape_load` | 运维手册 |

## 资源、角色与系统 {#resources-roles-and-systems}

工具通过资源的**规范 id** 来指定资源，例如 `artemis.queue/orders`。
`list_resources` 在每一行都会返回这个 `id`，并附上系统赋予它的 `kind` 和 `kindLabel`。
参数的名字对应资源的实际身份：`subscription`、
`destination`、`resource`（生命周期操作的对象）和 `target`。`list_resources` 接收要列出的
`role`，取值为 `destination`、`subscription`、`route`、`connection`、`channel`、
`consumer` 和 `producer` 之一，还可以再指定其中一种 `kind`。

只为某一种 broker 系统存在的工具，名称以该系统的 id 为前缀：
`artemis_config`、`artemis_config_change`、`artemis_config_diff`、
`artemis_divert_lifecycle`、`kafka_*` 和 `rabbitmq_*` 系列工具，以及 `setup_review`。只有能读取该系统集群的密钥才能看到这些工具；
如果调用时指定了另一种系统的集群，会返回工具错误，并说明该集群运行的是哪种系统。

## 安全约定 {#the-safety-contract}

当助手能调用管理 API 时，安全模型就必须简单、明确，不玩花样。
这里的约定如下：

- **密钥的权限永远不超过其所有者。** 每次调用都会用所有者的*当前*权限与密钥的授权取交集，
  所以收窄一个人的权限，他名下的密钥会立即同步收窄
  （[ADR-0046](/reference/adr/0046-mcp-authenticates-with-existing-api-tokens)）。
- **变更操作默认只做演练（dry run）。** 真正的破坏性执行还要求 `confirm` 等于订阅或目的地自己的名称。
  这与批量上限的 `override` 是两回事：二者回答不同的问题，`confirm` 永远不能代替 `override`。
  开启[审批关卡](/zh/guide/approvals)后，已确认的 `message_action` 删除或重试同样会被挂起等待审批
  （[ADR-0179](/reference/adr/0179-an-approval-gate-in-the-service-layer-asks-one-provider)）。
- **Kafka 的变更先预览，再挂起。** `kafka_preview_offset_reset` 会返回每个分区
  将跳过或重读的内容、谁仍在占用该消费者组，以及一个 `etag`；`kafka_reset_offsets`、
  `kafka_set_topic_config` 和 `kafka_abort_transaction` 只能对照其预览的 `etag` 执行，
  状态一旦变化就会因预览过期而被拒绝，开启审批关卡的地方还会被挂起等待审批。真正执行时还要求
  `confirm` 等于消费者组、topic 或事务 id，并且 `kafka_set_topic_config` 和
  `kafka_abort_transaction` 默认只预览（`dryRun`）。和所有会修改数据的工具一样，
  安装处于只读模式时它们会被隐藏。
- **配置应用是同一套约定在集群层面的版本。** 演练会返回计划、其中的风险，
  以及真正执行时必须原样回传的 `acknowledge` id；真正执行要求 `confirm` 等于集群名称、
  `expectedPlanHash` 等于预览时得到的哈希，先在金丝雀节点上执行，
  遇到第一个失败就停止。详见[Broker 配置](/zh/guide/broker-configuration)。
- **每次调用都会审计**，包括读取，记为 `MCP_TOOL_CALL`，归在所有者名下，
  并附上密钥名称（`ada [token: laptop-agent]`），记录工具、集群和结果。
  变更操作写入的记录（包括演练）都挂在这条记录之下
  （[ADR-0137](/reference/adr/0137-one-gate-on-the-mcp-transport)）。
- **整个安装可以设为只读。** 开启 *Settings → MCP server →
  Read-only* 后，所有变更类工具都会被隐藏，并对每个密钥一律拒绝，不论 `confirm` 填什么。
  单个只读密钥则只需要只授予读权限。
- **密钥没有授权的集群**，返回的是“*no such cluster, or
  this key has no grant on it*”，不会点明缺少哪项权限，也不会确认该 id 是否存在。

## 发现机制 {#discovery}

`rahdar_help` 是一个工具，而不是可选的资源。同一份目录生成
所有 schema、帮助文本、资源和服务器说明，因此它们不会互相矛盾
（[ADR-0054](/reference/adr/0054-mcp-discovery-is-a-tool-not-a-resource)）。

## 相关文章 {#related-posts}

- [面向 Claude 和 Cursor 的 Kafka MCP 服务器](/zh/blog/2026-12-kafka-mcp-server-for-claude-and-cursor)：用限定范围的密钥一步步接入助手。
