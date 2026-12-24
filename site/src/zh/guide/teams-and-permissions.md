---
title: "团队与权限"
seoTitle: "消息 Broker 的团队与权限（RBAC）| Rahdar"
description: "按整个安装、环境或单个集群授予角色，并让团队按名称拥有 destination，让多个团队安全共用一个集群。"
---

# 团队与权限 {#teams-and-permissions}

Rahdar 用两种机制决定谁能看到什么、能做什么：一是角色，可以授予整个安装、某个环境或某个集群；二是**团队**，按名称拥有 subscription 和 destination。多个团队可以共用同一个 broker 集群，每个团队只能看到并操作自己拥有的资源。

## 角色，以及权限作用于哪一层 {#roles-and-where-a-permission-acts}

角色是一组权限，例如 `subscription:read`、`message:send` 或 `subscription:purge`。每个权限作用于三个层级之一，角色编辑器里用徽标标出：

- **Global**：只有在整个安装范围内授予的角色才包含它（管理用户、环境和设置）。
- **Cluster**：授予整个安装、集群所在环境或集群本身的角色都可以拥有它（broker 配置、关闭连接、告警）。
- **Resource**：针对单个 subscription 或 destination。授予的角色在它覆盖的每个资源上都生效；团队角色或共享则只在团队拥有或接收的名称上生效。

Kafka 集群有自己的几个权限，工作方式与其他权限相同：`subscription:seek`（重置消费组的 offset）、`destination:update` 和 `destination:truncate`（修改和截断 topic）作用于资源；`access-rule:read` 和 `access-rule:write`（ACL）、`transaction:read` 和 `transaction:abort`（事务）作用于集群。**Operator** 额外获得 `subscription:seek`、`destination:update`、`destination:truncate`、`transaction:read`、`transaction:abort` 和 `access-rule:read`；**Administrator** 还有 `access-rule:write`；**Viewer** 额外获得 `transaction:read` 和 `access-rule:read`。各权限的具体作用见 [Apache Kafka](/zh/guide/kafka#permissions)。

有两项权限与[审批](./approvals.md)有关。内置角色中只有 **Administrator** 拥有它们：

- `approval:decide`：批准或拒绝等待第二个人的变更。可以按整个安装、环境或集群授予；批准一项变更时，需要在它涉及的每个集群上都拥有这项权限。
- `approval:manage`：决定哪些变更需要等待。这是 Global 权限。

创建第一条策略之前，至少要有两个人在整个安装范围内拥有 `approval:decide`。

有些权限依赖其他权限：`subscription:purge` 需要 `subscription:read`，`message:send` 和 `message:produce` 需要 `destination:read`。角色编辑器会自动补上所需的权限并给出提示，缺少依赖的角色会被 Rahdar 拒绝。

在 **Settings → Access → Users** 或 **Group mapping** 中，把角色授予用户或目录组，范围可选整个安装、某个环境或某个集群。变更在用户的下一次请求时生效，无需重新登录。

Rahdar 内置 **Administrator**、**Operator** 和 **Viewer** 三个角色，以及三个团队角色：**Team Viewer**（查看和浏览）、**Team Operator**（在团队拥有的名称内发送、移动、删除、清空、暂停和创建）和 **Team Admin**（还可以管理团队的用户成员）。

## 服务账号 {#service-accounts}

API 密钥以创建者的身份工作，创建者离职、账号被禁用后，密钥也随之失效。请在 **Settings → Access → Service accounts** 中为流水线或脚本单独建立账号。这需要 `user:admin`。

1. **New service account**：填写名称。审计记录会用这个名称显示该账号做过的一切。
2. **Grant a role**：为整个安装、某个环境或某个集群授予角色。新账号没有任何权限。
3. **API keys → New key**：从账号拥有的权限中选择密钥可以使用的部分。密钥值只显示一次。

任何人都无法登录服务账号。它不在用户列表中，不算作管理员或审批人，也不会收到通知。如果它的某个角色要求两步验证，创建或轮换密钥的人必须已在当前会话中完成自己的两步验证。

它提出的变更与其他人的一样，可能需要等待[审批](./approvals.md)。创建该账号的人，以及曾经看到过它任何一个密钥的人，都不能批准这项变更，因为他们自己就可以用密钥提出它。建议由一个人负责该账号，并确保另外至少有两个人可以审批。

禁用账号后，它的所有密钥立即被拒绝；重新启用后恢复可用。升级多个副本时，要等所有副本都运行新版本后才能创建服务账号。回退到不支持服务账号的版本之前，请先禁用它们，因为旧版本会把它们当作可以审批的人。

## 团队 {#teams}

在 **Settings → Access → Teams** 中创建团队。一个团队包含：

- **Patterns**：团队在每个集群上拥有的 subscription 和 destination 名称，使用 broker 的通配符语法：`.` 分隔单词，`*` 恰好匹配一个单词，`#` 匹配任意个单词。`orders.#` 拥有 `orders.in` 和 `orders.eu.retry`。同一集群上，两个团队的 pattern 不能重叠；编辑器会指出新 pattern 与哪个团队的哪个 pattern 冲突，并在保存前显示它目前匹配多少个 subscription 和 destination。
- **Members**：用户和目录组，每个成员带一个团队角色。添加目录组可能让其中的用户获准进入 Rahdar，因此需要 `user:admin`。团队管理员只能管理用户成员，而且授予他人的权限不会超过自己所拥有的。
- **Shares**：把团队所拥有资源的一部分，以指定的团队角色共享给另一个团队，例如 Orders 团队把 `orders.events.#` 以 Team Viewer 身份共享给 Billing 团队。拥有方团队的管理员可以结束共享，也可以通过处理[请求](#requests)共享单个名称，所授予的角色不会超过自己的权限。其他共享都需要 `user:admin`。
- **Unowned**：集群上尚无团队拥有的 subscription 和 destination，并提供分配给团队的操作。

## 团队成员能看到什么 {#what-a-team-member-sees}

- 列表、计数和合计只包含该成员有权读取的内容；其他团队的 subscription 会返回“not found”，与不存在的 subscription 完全一样。
- 每个 subscription 和 destination 都显示拥有它的团队。
- 对于看得到但无权执行的操作，按钮显示为禁用，并说明缺少哪项权限以及该找谁申请。目标选择器只列出成员有权发送的 destination；创建 subscription 时，会显示成员可以使用的名称范围。
- 移动或转移消息，要求对两端都有权限。
- 实时更新、审计记录、指标、告警、Message search、捕获、API token 和 MCP 工具，都遵循同样的规则。

## 新名称与新主题的规则 {#rules-for-new-names-and-topics}

管理员在 **Settings → Clusters → Creation rules** 中设定新资源必须遵守的规则。未设定规则时没有任何限制。

| 规则 | 检查时机 |
| --- | --- |
| **Allowed names**：例如 `*.*.#` 的模式 | 创建队列、主题、地址或交换机时 |
| **Lower-case names only** | 同上 |
| **Most partitions of a topic** | 创建主题或增加分区时 |
| **Fewest replicas of a topic** | 创建主题时 |
| **Longest retention of a topic** | 创建主题，或修改其 `retention.ms` 或 `cleanup.policy` 时 |

规则对所有人生效，包括管理员；控制台、API 和 MCP 完全一致，已批准的变更在执行时会再次检查。规则通过之前不会请求代理。设定了主题限制后，创建主题时必须写明对应的值，因为集群的默认值可能超出限制。仅压缩的主题没有保留时间限制。

**Exempt environments** 按环境名称（例如 `development`）豁免其中的集群。如果环境改名，规则会对它生效，直到这项设置也随之修改。

已有的资源保持不变。规则不涵盖应用自行创建的资源、代理在首条消息到达时自动创建的地址，也不涵盖[声明式代理配置](./broker-configuration.md)所应用的内容。

## 请求 {#requests}

**New request** 可以请求新建资源，也可以请求访问已有的主题或队列。

### 新建资源 {#something-new}

无权创建主题或队列的人可以提出请求：在集群列表上使用 **Request**，或在 **Requests** 页面使用 **New request**。发送前会先检查上文的命名规则。

拥有该名称的团队中，有权创建它的成员会在收件箱中收到通知。如果没有这样的成员，则通知所有在整个集群上有创建权限的人。RabbitMQ 始终属于这种情况，因为创建队列或 exchange 需要整个集群上的权限。

**Create it** 会打开该集群自己的创建表单，并填好名称。资源以实际创建者的权限创建，而不是以请求者的权限创建。无论在这里还是在 Rahdar 的其他位置创建，该名称的所有未关闭请求都会随之关闭。如果资源是在 Rahdar 之外创建的，请用 **Mark as created** 关闭请求；**Decline** 必须填写原因。每种情况都会通知请求者。请求本身不授予任何权限。

### 访问已有资源 {#access-to-an-existing-one}

访问权限授予团队，因此请求者必须属于某个团队。请求者填写一个主题或队列的名称，不能使用通配符。拥有该名称的团队的管理员会收到通知；如果没有团队拥有它，则通知用户管理员。Rahdar 不会透露该名称是否存在，也不会透露由谁拥有。

**Give access** 以您选择的团队角色把这一个名称共享给请求方团队，并关闭请求。审批策略可以像对待其他共享一样将其挂起，请求在批准之前保持打开。撤回或拒绝请求不会取消正在等待审批的共享，请在审批中将其拒绝。没有团队拥有的名称必须先分配给某个团队。

### 谁能看到请求 {#who-sees-a-request}

其他人看不到该请求，但审计记录会显示谁请求了哪个名称。API 密钥可以处理请求，但不能提出请求。已关闭的请求保留一年，可在 **Settings → Data** 中修改。

## 查看访问权限的来源 {#explaining-access}

**Access check**（在 Users 下的某个用户上）可以针对一个集群，也可以再指定某个 subscription 或 destination，列出该用户在此拥有的每项权限，以及它的来源：角色授权、团队角色或共享。subscription 的 **Access** 面板显示它的所有者，以及谁可以对它执行操作。

每个被拒绝的请求都会记入审计记录，写明是谁、哪项权限、哪个资源。

## 给插件作者 {#for-plugin-authors}

插件权限同样声明所属层级，插件通过同一个解析器检查 subscription 或 destination。参见 [Plugins](/zh/guide/plugins)。
