---
title: "开源 Kafka、RabbitMQ、ActiveMQ 运维控制台的七条设计经验"
description: "Rahdar 是开源的消息中间件运维控制台。这篇文章总结它的七条设计经验：限制读取负载、按住确认、先写审计、如实标注估算值。"
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - operations
  - kafka
  - rabbitmq
  - artemis
  - openbroker
image: /blog/2026-12-lessons-building-a-broker-neutral-console/dashboard-trends-light.webp
---

# 开发开源消息中间件运维控制台的七条经验 {#lessons-from-building-an-open-source-operations-console-for-message-brokers}

做消息中间件的运维控制台，最重要的一条经验是：控制台只是一个访客，它所在的系统有别人在依赖。它不能给 broker 添负担，不能猜测状态，不能把不知道的事藏起来，还要让不可逆的操作慢下来。我们开发的 Rahdar 是一个开源（Apache-2.0）的控制台，支持 Apache Kafka、RabbitMQ 和 Apache ActiveMQ Artemis。下面每条规则都对应一份有理由的决策记录，其中几条推翻了我们早先的决定，文中会注明。

## 七条经验一览 {#the-seven-lessons-at-a-glance}

| 经验 | 决策 | 决策记录 |
| --- | --- | --- |
| 控制台不能成为 broker 宕机的原因 | 批量读取，每个节点一次请求，客户端内部限流 | [ADR-0076](/reference/adr/0076-rate-limit-every-jolokia-request-inside-the-client) |
| 每个破坏性操作都有预演和按住确认 | 不执行任何操作的预览，需要按住的按钮 | [ADR-0186](/reference/adr/0186-destructive-actions-are-confirmed-by-press-and-hold) |
| 调用 broker 之前先写审计记录 | 独立事务，先提交 | [ADR-0078](/reference/adr/0078-audit-row-commits-before-the-broker-call) |
| 高可用状态不能信配置 | 轮询每个节点，告警前复核一次 | [ADR-0012](/reference/adr/0012-corroborated-split-brain) |
| 估算值要标注，未知不能显示为零 | 精确值、估算值、或带原因的不可用 | [ADR-0216](/reference/adr/0216-the-kafka-namespace-its-operations-and-permissions) |
| 集群做不到的功能要隐藏，并说明原因 | 只在系统具备相应能力时才列出视图 | [ADR-0222](/reference/adr/0222-a-view-is-listed-only-where-its-system-has-what-it-shows) |
| 所有 broker 共用一套词汇 | 每个功能之下都是开放 SDK OpenBroker | [ADR-0203](/reference/adr/0203-rahdar-reaches-every-broker-through-openbroker) |

## 经验 1：控制台不能成为 broker 宕机的原因 {#lesson-1-a-console-must-never-be-the-reason-a-broker-falls-over}

轮询方式不当的运维控制台，会在你最需要它的时候把 broker 拖垮。在第一个页面写出来之前，我们就定下了第一条规则：Rahdar 不能成为 broker 宕机的原因。

做法很朴素。对 Artemis，管理读取走每个节点的 Jolokia 端点。抓取调度器在每个分层的定时点上，对每个节点只发一次批量请求，而不是每个队列发一次（[ADR-0015](/reference/adr/0015-tiered-scrape-scheduler)）。消费者、会话这类跨节点视图也一样：向每个提供服务的节点发一次批量 POST，再在控制台里合并（[ADR-0017](/reference/adr/0017-cross-node-aggregation)）。

限流器的位置让我们吃了亏。最初我们在每个调用点各取一个许可，每个逻辑操作取一次。后来审计发现，有些调用方一个许可对应了很多请求：按 id 操作消息时，每个 id 发一次请求；安装抓取时，一个许可下发出了八到十个请求。每个漏洞，要么来自忘了限流的新调用方，要么来自后来多发了一个请求的老调用方。[ADR-0076](/reference/adr/0076-rate-limit-every-jolokia-request-inside-the-client) 把许可移进客户端内部，在每个 HTTP 请求之前获取，并以节点 URL 为键。一个批次每 50 个操作消耗一个许可，所以无法借批量绕过上限。一千个 id 现在是二十次请求，而不是一千次。

同样的思路也决定了页面能做什么。[Dashboard](/zh/guide/dashboard) 读的是抓取已经存下的数据，打开它不会向任何 broker 发请求。Message search 是只读的，并且限定了它会碰到的范围：

![对 ORDERS.# 中某个租户的消息搜索的 Outcome 标签页：每个集群一行，列出检查了多少条、匹配了多少条，并说明另外三个没有这类队列的集群为何没有结果](/blog/2026-12-lessons-building-a-broker-neutral-console/console-query-light.webp)

每个集群都会报告检查了多少条、匹配了多少条。这里由 broker 自己检查条件，所以检查了四条，四条全部匹配。会读取过多消息的搜索在开始之前就会被拒绝，并说明超过了哪个上限。详见 [Message search 指南](/zh/guide/message-search)。

## 经验 2：每个破坏性操作都有预演和按住确认 {#lesson-2-every-destructive-action-has-a-dry-run-and-a-hold}

Artemis 没有预演（dry-run）模式：管理操作要么执行，要么不执行。所以预览的数量只能用别的办法算。在活跃的队列上，这个数量不可能精确，因为从计数到执行之间，消息仍在进出。[ADR-0022](/reference/adr/0022-dry-run-estimate-and-server-enforced-bulk-cap) 记录了我们的答案：每个破坏性操作都接受 `?dryRun=true`，返回受影响的数量，但不执行。这个数量标注为某一时刻的估算值。已执行操作的审计记录里，写的是 broker 实际影响的数量，以这个数字为准。批量上限在服务端强制执行，因为只在浏览器里限制的上限不算上限。

确认方式是我们改过主意的地方。起初我们要求输入资源名称。这个做法行不通：名称很长，运维人员习惯直接粘贴，而“删除 37 个队列”根本没有一个名称可输。[ADR-0186](/reference/adr/0186-destructive-actions-are-confirmed-by-press-and-hold) 取代了它：

- 按钮在按住时逐渐填满，填满后（1.5 秒）才会执行。单击、双击或提前松开，都不会触发。
- 按钮上写明操作和数量，例如“Delete 37 queues”。
- 焦点一开始落在 Cancel 上，所以键盘用户第一个到达的不会是需要按住的那个按钮。

这道防线要拦住的，是并非有意的点击。按住就能做到，不用让运维人员重新输入他们本来就知道的内容。

## 经验 3：调用 broker 之前先写审计记录 {#lesson-3-write-the-audit-row-before-the-broker-call}

我们最初的规则，是把审计记录和命令放在同一个事务里写入。这是错的。broker 不在你的数据库事务之内。如果扇出到多个节点时，进程在某个节点已经改变状态后停止，事务回滚，审计记录随之消失：broker 已经被改动，而审计轨迹却显示什么都没发生。此外，它还让一个数据库连接在 N 个节点的 broker 调用期间一直占用着。

[ADR-0078](/reference/adr/0078-audit-row-commits-before-the-broker-call) 的做法是：在任何 broker 调用之前，先用独立事务提交一条待定的审计记录，再用第二个事务记录结果（成功、失败，或带部分计数的失败）。如果调用方的事务在结果记录之前回滚，这条记录会标记为失败并附上原因，所以待定记录不会比从未发生的操作活得更久。

## 经验 4：高可用状态不能信配置 {#lesson-4-never-trust-config-for-high-availability-state}

Artemis 的 live 与 backup 一对节点共用一个 NodeID。两者中谁在提供服务，是运行中 broker 的事实，而不是 `broker.xml` 里写的内容，所以 Rahdar 轮询每个节点的 `Active` 属性，而不是读取配置（[ADR-0002](/reference/adr/0002-broker-transport-and-capability-model)）。

我们的第一版随后犯了第二个错误：一对节点都报告 `Active=true` 时，它就发出严重级别的脑裂（split-brain）告警。每个节点都是通过各自的 HTTP 调用读取的，间隔几秒，所以在有计划的故障切换期间，一次采样可能仍显示 active，而下一个节点稍晚的采样也显示 active，尽管两者从未在同一时刻处于运行状态。这条规则在例行维护时也会呼叫值班人员，而总是误报的监控最终会被静音。

[ADR-0012](/reference/adr/0012-corroborated-split-brain) 要求有互相印证的证据。同一个采样周期内有两个节点处于 active，只算“疑似”，界面显示为“checking”。只有当前周期和上一个周期都成立，才升级为“严重”。真正的检测大约需要两个周期，远在人工响应时间之内，而且告警一旦响起就有意义。[高可用指南](/zh/guide/high-availability) 用文字列出了一对节点可能显示的所有状态，从“Live, serving” 到 “Split brain” 和 “Unreachable”。

## 经验 5：估算值要标注，未知不能显示为零 {#lesson-5-an-estimate-is-labelled-and-unknown-is-never-zero}

最糟糕的数字，是朝着让人安心的方向出错的数字。空白单元格、短横线和 0，都在告诉运维人员去别处看看。而真相如果是“我们读不到”，控制台就把他们从问题身边支走了。

所以每个计数都带有准确度：精确值、估算值，或带原因的不可用（[ADR-0216](/reference/adr/0216-the-kafka-namespace-its-operations-and-permissions)）。Kafka 消费者组的积压量，从构造上就是估算值：end offset 和已提交偏移量（offset）不是在同一时刻读到的，而且偏移量上可能没有记录。我们为这种情况单独写过一篇文章：[Kafka 消费者 lag 只是估算值](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)。

这条规则可以向上推广。跨集群的 Dashboard 会汇总你有权读取的所有集群：

![仪表盘的下半部分：最近一小时每秒消息数与等待中的消息数，两张图都标出 artemis-b2 停止应答的时刻，并填充了流入与流出之间的差距；下方是其他积压，以及何时发生了什么。](/blog/2026-12-lessons-building-a-broker-neutral-console/dashboard-trends-light.webp)

积压显示为 `≥ 88,616`，因为有一个节点没有应答；标题旁的标记说明其中一部分是估算值。每秒消息数的图表写着“2 of 4 clusters”，标记会指出哪些集群的系统不报告速率。总和的精确程度，不会超过其中最不精确的那一项，而图表会指明是哪几项。Rahdar 在一个页面上展示这些。它是开源的，如果它对你有用，欢迎在 [GitHub](https://github.com/sudoitir/rahdar) 上点个 Star，让更多运维同行找到它。

预览遵循同样的规则。[ADR-0221](/reference/adr/0221-a-log-purge-preview-asks-the-driver) 规定，driver 没有报告的计数就是不可用，绝不当作零，此时也不提供清除操作。

## 经验 6：集群做不到的功能要隐藏，并说明原因 {#lesson-6-hide-what-a-cluster-cannot-do-and-say-why}

我们的好几个页面最初是为 Artemis 写的，却对每个集群都列出。Kafka 集群通过 bootstrap servers 连接，没有管理 URL，这些页面在上面会出现 Artemis 的措辞，比如 “Management URL: None set”，或者一个空页面，或者一个指向“未找到”页面的链接。运维人员看到空页面，会认为产品做不了这件事，而一个不可能工作的页面则是在说谎。

[ADR-0222](/reference/adr/0222-a-view-is-listed-only-where-its-system-has-what-it-shows) 决定：只有当系统具备视图所展示的内容时，才列出该视图。侧边栏、命令面板和键盘快捷键都不再包含它，路由与 API 一样返回“未找到”。诚实的另一半是：没有任何东西是悄悄消失的。[支持的版本与功能](/zh/guide/supported-versions#features-by-system)页面按系统列出每项功能，版本不够的集群也会说明原因。例如 Kafka 2.8 集群无法列出事务，因为这需要 Kafka 3.0（KIP-664），能力说明里会这样写。

| 功能 | Kafka | RabbitMQ | Artemis | ActiveMQ Classic |
| --- | --- | --- | --- | --- |
| Offset 重置 | 支持 | 不支持 | 不支持 | 不支持 |
| 事务 | 支持 | 不支持 | 不支持 | 不支持 |
| 消息捕获 | 不支持 | 支持，队列需有绑定 | 支持 | 支持，需开启队列镜像 |
| Broker 配置 | 不支持 | 不支持 | 支持 | 不支持 |

有两个限制让这套做法保持诚实。适用于所有系统、只是在某个系统上暂时没有内容的视图，保留它的空状态，不会被隐藏。系统本身没有、但运维人员可以自行添加的能力，仍留在视图中，处于禁用状态并附上原因。

## 经验 7：通过开放 SDK，让所有 broker 共用一套词汇 {#lesson-7-one-vocabulary-for-every-broker-through-an-open-sdk}

Rahdar 最初是一个 Artemis 控制台，而 Artemis 渗透进了每一层：18 个类导入了它的客户端，13 个模块发送原始的 MBean 操作字符串，Rahdar 还自己维护连接池和 TLS 工厂。照这样接入第二种 broker，就意味着每一层都要再复制一份。

[ADR-0203](/reference/adr/0203-rahdar-reaches-every-broker-through-openbroker) 把这一切都移到了 OpenBroker 之后。OpenBroker 是一个独立的公开 Java SDK，不依赖任何框架，为所有 broker 提供同一套词汇：按类别和种类划分的资源、标准属性和指标键、带预览的操作、消息模型，以及带一致性测试套件的 driver 接口。架构规则规定，Rahdar 的主代码里不能出现任何 broker 客户端包。接入新系统，就是在 OpenBroker 里新增一个 driver，如果该系统有自己独有的功能，再在 Rahdar 里加一个模块。共享的功能、数据库 schema 和 REST 接口都不用改。

![Artemis 集群的 Flow 页面：可显示的图层，以及从生产者经目的地到其路由到的订阅的关系图；每条路由标有速率，没有消费者的订阅以红色标出。](/blog/2026-12-lessons-building-a-broker-neutral-console/flow-light.webp)

这张截图里的 Destinations 和 Subscriptions 是共用词汇，而不是某一种 broker 的名词。代价是真实存在的，ADR 里也列出了：Rahdar 的发布现在依赖 OpenBroker 的发布，所以 driver 出了 bug，就要等补丁版本发布之后才能解除对 Rahdar 的阻塞。

## 动手试试 {#try-it}

Rahdar 用一个 Docker Compose 文件运行，几分钟就能启动，步骤见[快速开始](/zh/guide/quickstart)。[指南](/zh/guide/)涵盖每个页面，上面所有决策都收录在 [ADR 参考](/reference/adr/)（英文）中，[支持的版本](/zh/guide/supported-versions)说明了你的集群能做什么。

## 关于开发 broker 控制台的常见问题 {#questions-about-building-a-broker-console}

### 一个好的消息中间件运维控制台是什么样的？ {#what-makes-a-good-operations-console-for-message-brokers}

它对 broker 的负载有上限，每个数字都标明可信程度，不可逆的操作可以预览，并且确认起来有一定的门槛。它在动手之前先记录要做什么。功能要和所连接系统真正能做的事相符。

### 如何避免 broker 控制台压垮 broker？ {#how-do-you-stop-a-broker-console-from-overloading-the-broker}

批量读取，让一个请求覆盖整个节点；分层轮询，而不是一次性全部轮询；在发出请求的客户端内部强制限流。在每个调用点各自限流，下一个忘记限流的调用方就会绕过它。

### 为什么用按住确认，而不是输入资源名称？ {#why-press-and-hold-instead-of-typing-the-resource-name}

输入名称对单个资源有效，对“删除 37 个队列”这类批量操作就失效了，因为没有唯一的名称可输。运维人员还会直接粘贴名称，这样防护就变成了填表。在写明操作和数量的按钮上按住，可以拦住无意的点击，又不用再要求输入更多内容。

### Rahdar 是开源的吗？ {#is-rahdar-open-source}

是。Rahdar 和它使用的 OpenBroker SDK 都采用 Apache-2.0 许可，代码在 [github.com/sudoitir](https://github.com/sudoitir/rahdar) 下。

<small>Apache Kafka、Apache ActiveMQ Artemis 和 RabbitMQ 是其各自所有者的商标。Rahdar 与它们没有隶属关系，也未获其认可。</small>
