---
title: "Apache Artemis"
seoTitle: "Apache Artemis 集群管理 | Rahdar"
description: "Rahdar 对 Apache ActiveMQ Artemis 集群的支持：用一个管理 URL 注册、按能力显示功能并给出启用它的 broker.xml、逐节点确认 live 与 backup 角色，以及 Artemis 专属功能。"
---

# Apache Artemis {#apache-artemis}

按下文方法注册 Artemis 集群后，它会和 Kafka、RabbitMQ 集群一起出现在全局视图中，健康状况按同一标准评判。Artemis 专属的页面位于集群导航中，只对 Artemis 集群显示；各系统通用的页面在 Artemis 上同样可用。支持哪些版本，见[支持的版本与功能](/zh/guide/supported-versions)。

Rahdar 描述 Artemis 的用词与其他系统一致：**address** 是目的地，**queue** 是订阅。

![Rahdar 中的 Artemis 拓扑：live 与 backup 成对显示，每个节点的角色都由节点自己回答](/img/readme/artemis-topology-light.webp)

## 注册集群 {#register-a-cluster}

只需提供一个 broker 的管理 URL。把这个 URL 和管理账号（如果 broker 使用独立的 Core 账号，再加上 Core 账号）交给 Rahdar，它会从 broker 自身发现集群里的其余节点。要提供多个种子地址，可以在同一个输入框里填写多个 URL，用逗号、空格或换行分隔；每个地址都会按 Rahdar 实际使用的形式显示出来。

Artemis 只公布 Core 连接器，从不公布 broker 管理端点的位置。因此 Rahdar 为集群保存一个**管理 URL 模式**（`http://{host}:8161/console/jolokia`：即你的 URL，主机部分留空，可在*高级*选项中修改），把其他每个节点的主机填进去，再向这个地址询问是哪个 broker 在应答。只有当应答的 broker 报告了该节点的 NodeID，这个地址才会被保留；否则该节点会连同原因一起列为“已发现”，你可以手动为它填写 URL。如果你的主机名解析到多个地址，Rahdar 会把每个地址都当作种子逐一尝试。

**Check connection** 会列出发现的每个节点，包括角色、NodeID、版本、管理 URL（以及这个 URL 来自你的种子、来自模式，还是手动设置），还有管理账号和 Core 账号在该节点上各自的结果：已接受、被拒绝、无法连接或未尝试。Core 账号被拒绝，不会掩盖管理账号已被接受这一事实。如果能读取 broker 当前运行的配置，检查还会提供**采用**选项，把这份配置作为集群的第一个声明版本：各节点一致时开关默认打开；不一致时默认关闭，并列出差异。无论哪种情况，都不会向 broker 写入任何内容。

每个 Artemis broker 只能注册一次。Rahdar 凭 broker 报告的 NodeID 识别它，而不是凭你输入的 URL，所以同一个 broker 即使通过 IP 地址、另一个端口或带结尾斜杠的 URL 访问，仍然是同一个 broker。如果检查到达或发现的任何 broker 已经属于某个已注册的集群，**Check connection** 会指出是哪个集群并给出链接，同时 **Register cluster** 保持禁用。只有部分 broker 重叠时同样如此；两个人同时注册相同的 broker 时，只会创建一个集群，另一个注册以同样的方式被拒绝。从另一个 broker 的数据目录克隆或恢复出来的 broker 带有相同的 NodeID，Rahdar 会把它当成原来的那个 broker；给它一个全新的 journal，它就有了自己的 NodeID。

## 按能力显示功能 {#capability-gating}

如果缺少某项 Artemis 能力（Core 客户端无法连接，或某个管理操作没有暴露），Rahdar 会告诉你缺的是哪一项，并给出启用它所需的 `broker.xml` 片段，而不是把功能藏起来。尚未确定的能力会让控件保持可用，并说明这一点尚不确定。

Artemis 对一个 address 只应用最具体的那一条 `security-setting`，所以片段会重新写出该功能需要的全部权限。例如，要使用 `activemq.notifications` 上的通知，下面三项缺一不可：

```xml
<security-setting match="activemq.notifications">
  <permission type="consume" roles="amq"/>
  <permission type="createNonDurableQueue" roles="amq"/>
  <permission type="deleteNonDurableQueue" roles="amq"/>
</security-setting>
```

连接、会话、已投递和已过期这几类通知，只有在配置了通知插件后才会发出，同一页面也会给出这段配置。如果片段是 address 或 security setting，该行会提供 **Declare it in Configuration**，打开针对它的导入预览（见[Broker 配置](/zh/guide/broker-configuration)）。

## 账号看不到的内容 {#what-the-account-cannot-see}

broker 对每个 divert 和 bridge 单独设防，也可能拒绝向账号提供队列列表。Rahdar 会把 broker 给出的名称与实际能读到的行作比较，因此路由和订阅的列表会带有一行提示，写明哪个节点上隐藏了多少条路由，或哪个节点拒绝列出队列，并给出需要修改的条目：

- 在 `etc/management.xml` 中，divert 和 bridge 的 `get*` 与 `is*` 方法，以及 broker 的 `listQueues`；
- 如果 broker 改为按 `etc/broker.xml` 检查权限，则是 `mops.divert.#`、`mops.bridges.#` 和 `mops.broker.listQueues` 上的 `view`。

**broker 只采用最接近的那条 match，所以请列出所有需要该访问权的角色**，而不只是这个账号的角色：新条目会让它没有列出的角色失去访问权。在 `etc/broker.xml` 中，它还会替换更宽的 match（例如 `mops.#`）的所有权限类型：只写 `view` 的条目会让所有人失去 `edit`，谁也无法再停止或启动 bridge。因此 divert 和 bridge 的条目也带有 `edit`。请为每种类型填上目前拥有它的角色，没有任何角色拥有的类型则删去。

## 谁是 live {#who-is-live}

一对 live 与 backup 共用一个 NodeID。Rahdar 从不根据配置推断 HA 角色：每个周期它都会询问每个节点自己是否处于 active 状态，拓扑页面显示的就是这个答案（所有状态的说明见[高可用](/zh/guide/high-availability#broker-pairs-in-topology)）。

只有证据相互印证时，才会标记脑裂（split brain）（[ADR-0012](/reference/adr/0012-corroborated-split-brain)）。各节点是在不同的调用中读取的，所以计划内的故障转移可能让两个节点都报告过 active，尽管它们从未同时处于 live。同一对中的两个节点在同一个周期内都是 active，判为*疑似*；在之后的周期再次出现同样的结果，则判为*严重*，只有严重才会触发告警。来自不同周期的读数属于采样偏差，会解除疑似状态。因此检测大约需要 HA 层的两个周期（HA 层周期默认为 5 秒）。

## 不用 JMX：管理走 Jolokia，消息走 Core {#no-jmx-jolokia-for-management-core-for-messages}

Rahdar 不使用 JMX。管理走基于 HTTP 的 Jolokia：读取是批量的，每个节点一次请求，绝不按队列逐个请求；按数据变化的快慢分层，并受每个节点的限流器约束。Artemis Core 客户端是第二条通道，用于通知和原样保真的消息读写；依赖它的功能会以 Core 可连接为前提，缺失时明确显示，并给出能启用它的 `broker.xml`。

## Artemis 专属功能 {#features-built-for-artemis}

下面这些是 Artemis 的功能，或带有 Artemis 相关的部分。[支持的版本与功能](/zh/guide/supported-versions#features-by-system)中的矩阵把它们与每个系统逐一对照。

- **[Message search](/zh/guide/message-search)** 及其可选的消息索引，只从 Artemis 队列采集。
- **[消息捕获](/zh/guide/message-capture)**，写入 Rahdar 自有、容量环形受限的队列。
- **[消息转移](/zh/guide/message-transfer)**，在队列之间以及集群之间转移。
- **[Broker 配置](/zh/guide/broker-configuration)**：声明集群应运行的 address 设置、security 设置、divert、address 和队列，先在 canary 节点上应用，并查看每个节点的配置漂移。
- **[配置检查](/zh/guide/setup-review)**，覆盖 HA、集群、持久性和消息安全方面的配置。
- **[Flow](/zh/guide/flow)** 与请求-响应追踪，其 flows 视图只在 Artemis 集群上提供。

## 相关文章 {#related-posts}

- [ActiveMQ Artemis 仪表盘](/zh/blog/2026-12-artemis-dashboard)：一眼看清 live、backup 与脑裂。
- [Artemis 高可用](/zh/blog/2026-12-artemis-high-availability-live-backup-split-brain)：一对主备怎样变成两个 live。
