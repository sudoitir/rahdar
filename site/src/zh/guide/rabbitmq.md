---
title: "RabbitMQ"
seoTitle: "RabbitMQ 集群管理界面（UI） | Rahdar"
description: "Rahdar 对 RabbitMQ 集群能看到什么、能做什么：节点、虚拟主机、绑定、策略、权限、Shovel 与联邦，以及共享页面在队列、Stream 和交换机上的表现。"
---

# RabbitMQ {#rabbitmq}

按下文注册 RabbitMQ 集群后，它会和 Artemis、Kafka 集群一起出现在全局视图里，健康状态用同一套等级评判。RabbitMQ 专属的页面在集群的导航中，只有 RabbitMQ 集群才会显示。各系统共用的页面在 RabbitMQ 上同样可用，差异见下文。支持哪些 RabbitMQ 版本，见[支持的 Broker 版本](/zh/guide/supported-versions)。

Rahdar 用的词汇在各系统中保持一致：**exchange**（交换机）对应“目的地”，**queue**（队列，包括 classic、quorum 和 stream）对应“订阅”。每种类型都保留 RabbitMQ 的原生名称，所以列表里写的是“Quorum queue”或“Stream”，而不是笼统的通用词。

## 注册集群 {#register-a-cluster}

在 **Clusters → Register cluster**（`/clusters/new?system=rabbitmq`）中选择 RabbitMQ，然后填写：

- **Management URLs**：一个或多个，例如 `https://rabbit-1:15671`。Rahdar 按顺序依次尝试。允许带路径前缀，URL 中不能包含用户名或密码。
- **AMQP endpoints**：可选，例如 `amqps://rabbit-1:5671`。浏览 Stream、发送消息和插件投递都走这里。没有填写 AMQP endpoint 的集群只能管理，没有数据通道。
- **一个账号**：管理和 AMQP 共用。可以是用户名加密码，也可以是 token（Rahdar 在管理 API 上把它作为 bearer token 发送；在 AMQP 上则以空用户名加 token 作为密码，这正是 RabbitMQ 的 OAuth 2 插件接收 token 的方式）。
- 如果 JVM 不信任集群证书，需要提供 **TLS bundle**。另外还有 **event exchange 所在的虚拟主机**（默认 `/`）和 **watch interval**（默认 10 秒）。

**Check connection** 会逐个验证每个 endpoint，所以即使 rabbit-1 有响应，也会显示“rabbit-2 的 15672 端口连接被拒绝”。检查结果包括：最低节点版本，集群是单节点还是多节点，每个节点的 RabbitMQ 名称（`rabbit@host`）、是否在运行、告警和网络分区，以及该账号能做什么：管理读写、event exchange、浏览、Shovel、联邦和 Stream，无法执行时会给出对应的补救办法。没有任何 management URL 响应时注册会中止，并说明原因：

| 检查提示 | 含义 | 处理办法 |
| --- | --- | --- |
| Not a RabbitMQ management API | 有服务响应，但不是 management 插件。 | 启用 `rabbitmq_management`，或检查路径前缀。 |
| Authorization | 账号能登录，但无权读取集群。 | 给它 `monitoring` 标签：`rabbitmqctl set_user_tags <user> monitoring`。 |
| Data plane unreachable | 填写了 AMQP endpoint，但没有一个能建立连接。 | 修正这些地址，或不填 AMQP endpoint，只做管理。 |
| Version not supported | 有节点的版本低于 3.13。 | 见[支持的 Broker 版本](/zh/guide/supported-versions)。 |

如果只有部分 endpoint 有响应，集群仍会注册，同时给出一条警告，列出没有响应的那些。同一个 RabbitMQ 集群只会注册一次，以其节点上报的集群名称为准。

## 账号看不到的内容 {#what-the-account-cannot-see}

仅有 `monitoring` 标签并不够。它能看到节点、连接、通道以及每个虚拟主机的名称，但账号没有任何权限的虚拟主机，其中的内容会被 RabbitMQ 从列表中略去，而且不作任何说明。请在每个虚拟主机上给账号一项权限：

```bash
rabbitmqctl set_user_tags <user> monitoring
rabbitmqctl set_permissions -p 'orders' <user> '^$' '^$' '^$'
```

`^$` 不匹配任何名称，所以账号能看到虚拟主机里有什么，但不能读取、写入或配置其中任何内容。浏览某个 stream 还需要对它的读权限，列出 Shovel 还需要 `policymaker` 标签。来自 LDAP 或 OAuth 2 的账号，对虚拟主机的访问权要在那边授予。`administrator` 无需权限即可看到所有虚拟主机。

有虚拟主机被隐藏时，队列、交换机、绑定、策略、Shovel 和联邦链接的列表会带有一行提示，写明是哪些虚拟主机，并给出每一个所需的命令。它们的队列数和消息数是未知的，绝不会显示为 0。上次检查之后才创建的虚拟主机会立即显示数量未知，列表则在下一次检查后写明它的名称。Rahdar 在接管集群时、连接变更后以及每十分钟检查一次；授权后点击 **Check again**。在 API 和 MCP 的返回中，同样的信息在 `gaps` 字段里；没有已知的遗漏时，该字段不存在。

## 拓扑 {#topology}

**Observe → Topology** 绘制整个集群。集群的所有节点归为一组；每个图块标明节点是否在运行，并在 broker 上报时显示内存、磁盘、文件描述符和运行时长。broker 没有上报的数据显示为 **Not reported**，绝不显示为 0。**内存或磁盘告警**属于节点自身的状态，因为它会阻塞集群内所有生产者。**网络分区**表现为互相看不到对方的两个节点之间一条以警示色标出的断开链接，并用文字写明是哪两个节点。点开节点面板还能看到版本和监听器。

**Shovel** 和**联邦链接**作为通往它们所连 broker 的链接列出，并用文字写明方向。每个对端 broker 是一个图块，以主机和端口为键；地址中永远不会显示用户、密码或查询参数。链接带有自己的状态，读不到状态的链接显示为未知，而不是运行中。最多列出 500 条链接，页面会说明有多少条被省略。没有安装 Shovel 或联邦插件时，页面会提示需要启用哪个插件。

## 虚拟主机 {#virtual-hosts}

**Configuration → Virtual hosts** 列出每个虚拟主机的描述、标签、默认队列类型、队列数、消息数和限制。账号无权进入的虚拟主机（[见上文](#what-the-account-cannot-see)），其数量是未知的，并且只有带 `administrator` 标签的账号才能删除它。可以在页面上创建、修改和删除虚拟主机。每次变更都会**先预览**；删除虚拟主机会销毁其中的所有队列、交换机和消息，预览中会逐一列出。删除需要按住按钮确认，在启用审批关卡时还要等待审批，并且只对预览读取到的状态生效：如果此后状态变了，操作会因“已过期”被拒绝，你需要重新预览。

## 绑定 {#bindings}

**Messaging → Bindings** 列出从交换机到队列或到另一个交换机的绑定，包括 routing key 和参数，可按虚拟主机、源或目标过滤。创建和删除绑定走同样的预览、按住确认和审计流程。

## 策略 {#policies}

**Configuration → Policies** 列出每条策略的匹配模式、作用对象、优先级和定义，并说明该模式当前匹配了多少个队列和交换机。设置或清除策略时，预览会列出匹配项，**匹配方式与 Rahdar 一致**（对资源列表做正则匹配），同时列出那些已被更高优先级的另一条策略占用的项。operator policy 会与普通策略一起显示，并加以标记。

## 权限 {#permissions}

**Configuration → Permissions** 按虚拟主机列出每个用户的 configure、write、read 模式，以及 topic 权限。用户按名称和标签列出；密码哈希绝不会到达浏览器。设置或清除权限时，预览会给出该用户**变更前后**的权限。

## Shovel 与联邦 {#shovels-and-federation}

**Messaging → Shovels and federation** 列出动态 Shovel 及其状态、源和目标，以及联邦链接及其上游和状态。地址显示时已去掉凭据。动态 Shovel 在预览后可以删除；定义在节点配置文件中的 Shovel 会被拒绝删除，并说明原因。没有安装对应插件时，页面会说明功能不可用，以及需要启用哪个插件。

## RabbitMQ 上的共享页面 {#the-shared-screens-on-rabbitmq}

| 页面 | 在 RabbitMQ 上 |
| --- | --- |
| Subscriptions | Classic、quorum 和 stream 队列。可在页面上创建：虚拟主机、名称、类型（附一行各类型的说明）、是否持久化、参数，以及 quorum 队列的投递次数上限和 stream 的最长保留时间。 |
| Destinations | 交换机，显示其类型以及是否持久化或内部使用。名称以 `amq.` 开头的交换机不能删除。**Publish** 通过交换机和 routing key 发送消息。 |
| Consumers, Connections, Channels | 用法不变。连接可以关闭；channel 不能，页面会如实说明。 |
| Metrics, Alerts | 与其他系统使用相同的指标序列和规则。 |
| Estate, health | 见[健康状态](#health)。 |
| Topology | **Observe → Topology**，见[上文](#topology)。 |

页面不列出生产者，因为 RabbitMQ 不对外提供这部分信息。只适用于 Artemis 或 Kafka 的视图，例如 flow、consumer group 和 ACL，不会在 RabbitMQ 集群上显示。消费者健康状态根据队列的消息统计得出；关闭统计后显示为未知。

### 积压 {#backlog}

队列的积压是处于 ready 状态的消息数。管理统计数据是采样得到的，所以它是**估算值**，页面也会这样标明。**Stream** 会保留每条消息直到保留策略将其清除，因此它的大小不代表待处理的工作：积压显示为 **Unavailable** 并附上原因，也永远不会排在积压排序的最前面。它的大小可以在队列面板中查看。

### 浏览消息 {#browsing-messages}

只有 **stream** 可以浏览，因为只有 stream 是日志。浏览从某个位置开始，按 offset 读取，起点可以是第一条消息或末尾，读取不会移除任何消息。**Classic 队列和 quorum 队列不能浏览**：RabbitMQ 只能把队列里的消息交给消费者，这会让消息从队列的其他读取方那里被取走，所以 Rahdar 不这样做。页面会说明这一点和原因，Send 与 Purge 仍然可用。

### 发送与 `not-routed` {#sending-and-not-routed}

队列上的 **Send** 通过默认交换机发布，一定能送达。交换机上的 **Publish** 需要指定 routing key。如果没有任何队列以匹配的 key 绑定到该交换机，RabbitMQ 会丢弃消息，Rahdar 会提示为 **not routed**：“No queue received the message: the exchange has no binding that matches routing key 'k'. Nothing was stored.” 对话框中带有一个链接，指向按该交换机过滤的 Bindings 页面。

### 删除与清空 {#deleting-and-purging}

删除或清空队列、删除交换机，都会一次作用于整个集群，执行前会预览代价（丢失的消息、被断开的消费者、被移除的绑定）。Purge 会保留未确认的消息。

### 以相同配置重建的资源 {#a-resource-recreated-with-the-same-configuration}

RabbitMQ 无法区分重建后的资源和原来的资源。删除、清空或策略变更的预览绑定的是资源的**配置**，而不是某一次具体创建出的实例。如果资源在变更执行前被删除，又以相同配置重新创建，变更会作用到新的资源上。确认对话框以及审批人看到的请求中都带有这句说明。

## 健康状态 {#health}

健康状态根据对集群的最近一次读取判定，并与其他系统使用同一套等级。

| 等级 | 条件 |
| --- | --- |
| Critical | 没有任何 management URL 响应。有节点报告网络分区。触发了内存或磁盘告警。有 quorum 队列或 stream 失去了多数成员。 |
| Degraded | 有节点没有运行。有 quorum 队列或 stream 副本不足。Classic 队列镜像未同步（3.13）。填写了 AMQP endpoint 但没有一个能建立连接。 |

尚未读到的内容，例如首次读取之前的队列副本，会记为一条备注，绝不会算作健康。超过两分钟的读取结果显示为未知，并附上读取时间。如果集群现在上报的名称与注册时不同，健康检查会停止并给出提示；若集群确实被改名，请重新保存连接来认领它。

## 权限 {#permissions-1}

| 权限 | 允许 | 内置角色 |
| --- | --- | --- |
| `namespace:read` | 查看虚拟主机。 | Viewer、operator、admin |
| `namespace:write` | 创建和修改虚拟主机。 | Operator、admin |
| `namespace:delete` | 删除虚拟主机。 | Admin |
| `policy:read` | 查看策略。 | Viewer、operator、admin |
| `policy:write` | 设置和清除策略。 | Operator、admin |
| `access-rule:read` | 查看用户和权限。 | Viewer、operator、admin |
| `access-rule:write` | 设置和清除权限。 | Admin |

创建队列或交换机以及发布消息，使用 `subscription:create`、`destination:create` 和发送权限，与其他系统相同。绑定和 Shovel 使用 `route:write`。角色如何携带这些权限，见[团队与权限](/zh/guide/teams-and-permissions)。

## 集群需要的插件 {#plugins-the-cluster-needs}

| 插件 | 用途 | 缺少时 |
| --- | --- | --- |
| `rabbitmq_management` | 所有功能。**必需。** | 检查失败，提示“not a RabbitMQ management API”。 |
| `rabbitmq_event_exchange` | 实时通知。可选。 | 改为按 watch interval 轮询来发现事件。 |
| `rabbitmq_shovel` 和 `rabbitmq_shovel_management` | Shovel 列表。可选。 | 页面提示 Shovel 不可用，并列出所需插件。 |
| `rabbitmq_federation` 和 `rabbitmq_federation_management` | 联邦链接。可选。 | 页面提示联邦不可用，并列出所需插件。 |
| `rabbitmq_stream` | 浏览 stream。可选。 | 无法浏览 stream；注册检查会说明原因。 |

## MCP {#mcp}

AI 助手可以通过五个只读工具读取 RabbitMQ 集群：`rabbitmq_list_vhosts`、`rabbitmq_list_bindings`、`rabbitmq_list_policies`、`rabbitmq_list_permissions` 和 `rabbitmq_list_shovels`（后者同时列出联邦链接）。只有能读取 RabbitMQ 集群的密钥才能使用它们。变更操作只能在 UI 和 API 中进行。节点及其告警包含在 `describe_topology` 中，该工具适用于所有系统。详见 [MCP](/zh/guide/mcp)。

## 相关文章 {#related-posts}

- [RabbitMQ 管理界面的替代方案](/zh/blog/2026-12-rabbitmq-management-ui-alternative)：自带界面何时够用，在哪里止步。
- [死信队列](/zh/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis)：在 RabbitMQ、Kafka 和 Artemis 中如何工作，以及怎样把消息移回去。
- [Kafka、RabbitMQ 与 Artemis 对比](/zh/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate)：各自适合什么场景。
