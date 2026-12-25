---
title: "审批"
seoTitle: "让 broker 变更经过第二个人批准 | Rahdar"
description: "让清空队列、重置 offset、权限变更等操作先经过第二个人批准：如何开启、哪些变更会被挂起、谁可以批准，以及没有人能批准时如何恢复。"
---

# 审批 {#approvals}

Rahdar 可以把一项变更挂起，等第二个人批准后再执行，例如清空生产环境的队列、重置 offset、新增管理员。哪些变更需要挂起，由**审批策略**决定。审批策略是 Rahdar 自带的功能，不需要插件。没有策略时，什么都不会挂起。

无论变更来自控制台、REST API 还是[助手](/zh/guide/mcp)，规则都一样。

## 开启审批 {#turn-it-on}

1. **准备两名可以批准的人。** 两人都需要在整个安装范围内拥有 `approval:decide`。**Administrator** 角色自带这项权限；其他人则在 **Administration → Roles** 中把它加入某个角色，再授予该角色。
2. 打开 **Administration → Approvals**。如果还缺什么，页面会直接说明。
3. 在 **What to hold first** 中选一项，例如 *Everything destructive in production*。旁边会显示它本会挂起最近 30 天中的多少项变更，并附上例子。然后点击 **Review the policy**，或者选择 **Write your own**。
4. 点击 **Create policy**。第一条策略立即生效。

![审批关闭时的 Approvals 页面：两名可以批准的人，三条可供开始的策略以及各自本会挂起最近 30 天中的多少项变更，旁边按天列出这些变更并附例子](/img/readme/approvals-setup-light.webp)

创建和修改策略需要 `approval:manage`，**Administrator** 同样拥有。有了第一条策略之后，再新建、修改或删除策略，也要由第二个人批准。

## 查看覆盖范围 {#what-is-covered}

![Approvals 页面：三项等待中的变更以及谁可以处理，生产环境、预发布环境和整个安装中各类变更是否挂起，谁可以批准，以及最近 30 天有多少变更等待过](/img/readme/approvals-light.webp)

**Administration → Approvals** 最上面是当前等待的变更，以及谁可以处理。如果那里显示 **Nobody**，或者只有一个名字，就需要你来处理，否则请求可能会过期。

**What waits for a second person** 列出每类变更在每个环境中的情况。**Held** 表示该环境中这一类变更全部会挂起，只有少数[从不挂起](#never-held)的操作除外；**Runs at once** 表示直接执行；**Partly held** 会写明受什么限制，例如数量或集群。指定了集群的策略始终显示为 **Partly held**，即使列出了全部集群也一样：在该环境中注册新集群不会因它而挂起。*Whole installation* 一列是不属于任何环境的变更，例如角色变更。由插件负责审批期间，或 break-glass 开启期间，不显示这张表。

统计范围是最近 30 天。如果记录开始得更晚，或者变更超过 5,000 项，则从页面写明的那一天算起。统计包含你无权查看的集群上的变更，但例子中不会出现。只有审批开启时才会记录变更的数量，所以设了最小数量的策略一开始会显示 **Unknown**，而不是 0。策略没有包含的审批相关变更会单独计数，因为只要存在任何策略，它们都会挂起。审批人的角色只有拥有 `user:admin` 的人才能看到。

## 变更挂起之后 {#what-happens}

- 发起人会看到变更已送审，可以在 **Operations → Mine** 中跟进。请求页面会列出谁可以审批，也可以在那里取消请求。
- 审批人会在收件箱和 **Operations → Waiting for me** 中看到它。请求页面写明会改什么、影响多少、谁发起的、被哪条策略挂起。
- 新建、修改或删除策略的请求还会说明：最近 30 天的变更中有多少在这条策略的范围内，并附上例子。旧版本记录的变更，以及没有策略时记录的变更，缺少数量、类型或所在集群；无法据此判断的会单独计数。总数包含你无权查看的集群上的变更，但例子中不会出现。
- **Approve** 会以发起人的身份执行一次。如果结果只能由发起人查看，例如新的 API 密钥，则由发起人自己领取，默认时限 15 分钟，可以修改。
- **Reject** 必须填写理由，发起人能看到。
- 执行前 Rahdar 会再检查一遍：发起人是否仍有权限、状态是否与预览一致、现在会影响多少。如果对不上，就不执行，需要重新发起。
- 一直没有人处理的请求会过期。

## 策略可以规定什么 {#what-a-policy-can-say}

![一条针对生产环境破坏性变更的新策略：每类变更旁边是该类的数量，侧栏显示这条策略本会挂起什么](/img/readme/approvals-policy-light.webp)

| 字段 | 含义 |
| --- | --- |
| **What to hold** | 按 **Kinds of change** 选（见下文），或按 **Single actions** 选，例如 *Purge a queue or subscription*、*Reset the offsets of a group* |
| **Environments**、**Clusters** | 适用范围，留空表示全部。两项都填时，集群必须属于所选环境之一 |
| **From this many messages** | 低于这个数量的变更直接执行。只统计消息和记录；批量执行统计的是队列，所以始终会挂起 |
| **May affect more than approved** | 执行时的影响范围最多可以比批准时多出多少。设为 10% 时，按 10,000 条消息批准的清空操作最多可以清空 11,000 条 |
| **Waits at most** | 请求多久后过期，从 1 分钟到 30 天 |
| **Approving needs a second factor** | 只有登录 Rahdar 时使用了第二因素的人才能批准 |
| **Name** | 审批人在每个请求上都会看到 |

变更的种类：

- **Destructive changes**：清空或删除队列、topic，移动消息，重置 offset。
- **Access changes**：用户、角色、团队、API 密钥、插件、集群连接、Kafka ACL 和 RabbitMQ 权限。
- **Settings changes**：设置、告警规则、通知渠道和 broker 配置，包括 Kafka broker 的设置。
- **Bulk changes**：批量执行，以及一次关闭大量连接。
- **Changes to approvals**：只要存在任何策略就始终会挂起，最多等待一天，影响范围也不允许增长。只有想要求得更严格时才需要选它：缩短等待时间，或要求第二因素。策略无法放宽这条规则。

三个例子：

| 目标 | 策略 |
| --- | --- |
| 不允许一个人单独清空生产队列 | *Destructive changes*，环境 *production* |
| 任何集群上的大批量清空和移动都要有人复核 | *Purge a queue or subscription* 和 *Move messages*，从 1,000 条消息起 |
| 不允许一个人单独新增管理员 | *Access changes*，全部范围 |

几条值得了解的规则：

- **一项变更可能同时符合多条策略。** 这时取最短的等待时间和最小的增长比例；只要有一条要求第二因素，就需要第二因素。
- **数量未知时会挂起**，不以消息计数的变更也一样。对 50 个队列的批量执行，无论最小数量设为多少都会挂起。
- **涉及两个集群的变更**，例如把消息从一个集群转移到另一个，只要符合其中任何一个集群的策略就会挂起。
- **限定了集群或环境的策略不包含用户和角色。** 它们属于整个安装，需要一条不限范围的策略。
- **策略保留历史。** 每次修改都会增加一个版本，请求始终对应当时挂起它的那个版本。

## 谁可以批准 {#who-may-approve}

需要同时满足：

- 在变更涉及的**每个**集群上都拥有 `approval:decide`。这项权限可以按整个安装、环境或集群授予；
- 不是发起人本人；
- 账号在请求发起之前就已存在；
- 在控制台中操作。API 密钥和助手都不能批准；登录时间较久的，需要重新登录。

如果发起人在提交请求之后修改过别人的权限，这个请求就不能再批准。发起人见过其密钥的[服务账号](./teams-and-permissions.md#service-accounts)所做的权限变更也算在内；如果请求由服务账号发起，任何知道其密钥的人修改过别人的权限，也同样不能再批准。

只要有策略在生效，Rahdar 就会拒绝让审批人少于两名的权限变更。

## 哪些操作从不挂起 {#never-held}

读取和预览从不挂起。另外有几个操作只是收回访问权限或解除限制，等待反而有害，所以也不挂起：

- 结束某个用户的会话；
- 吊销某个用户的 API 密钥；
- **Check again**，即重新向 broker 确认它允许什么。

这些操作照常检查权限并留下记录。停用用户则可能被挂起，因为这可能会减少一名审批人。紧急情况下，请先结束会话并吊销密钥。

## 出问题时 {#when-something-goes-wrong}

**“Approvals need a second approver”。** 能批准的人不到两名，例如有账号被删除。授予 `approval:decide` 这一操作本身也可能被挂起；如果没有人能批准它，请使用 break-glass。

**请求立刻被拒绝。** 没有人能在它涉及的所有集群上批准。请在这些集群上授予 `approval:decide`。

**Break-glass。** 开启后，所有变更都不经审批直接执行。只有管理部署的人才能开启：

1. 在每个 Rahdar 实例的环境变量中，把 `RAHDAR_GATE_BREAK_GLASS` 设为你的理由，然后重启。使用 compose 文件时，把它写入 `.env`，然后运行 `docker compose up -d`。如果 compose 文件来自较早的版本，需要先在 `environment` 下加上这一行。
2. 解决问题：授予 `approval:decide`，或修改策略。
3. 删除这个变量并重启。

开启期间，每个页面都会显示横幅，每一项绕过审批的变更都会记入审计。原本在等待的请求会继续等待。

**“1 instance runs changes without approval”。** 运行旧版本的实例不认识这些策略：它会直接执行收到的变更，并取消未处理的请求。请升级或停止它。只要还有这样的实例在运行，就无法创建第一条策略。参见[升级](./upgrading.md#approvals)。

**“The policies cannot be read now”。** 在数据库恢复响应之前，可能需要审批的变更都会被拒绝。

## 通知到渠道 {#tell-a-channel}

审批人总会在收件箱里收到提醒。如果还想通知 Slack、Teams、邮件或 webhook，请打开 **Settings → Approval notices**，说明见[告警投递](./alert-delivery.md#approval-requests)。

## 从审批插件迁移过来 {#move-from-a-plugin}

由插件负责审批期间，Rahdar 自带的策略不会挂起任何变更。迁移时，插件的策略先移交过来等待；插件一停用，就由 Rahdar 接手。中间不会出现无人把关的时刻。

1. 升级所有 Rahdar 实例。
2. 把策略移交过来。支持移交的插件会自己完成：更新插件，并按它的文档操作。否则，请把策略写成[策略文件](https://github.com/sudoitir/rahdar/blob/main/docs/approval-policies-file.md)，然后打开 **Administration → Approvals**，点击 **Import from a file** 并选择该文件。页面会显示每条策略、每个角色和每个渠道会怎样，在你确认之前什么都不会改变。之后，这些策略会在 **Waiting to take over** 下等待。
3. 处理完未决的请求。切换时仍未处理的请求会被取消，发起人会收到通知。
4. 在 **Administration → Plugins** 中打开该插件，点击 **Disable**。对话框会列出之后由哪些策略负责、哪些没有移交成功，以及有什么阻碍，还会说明有多少角色得到或失去批准的权限，以及之后哪些渠道会收到请求通知。如果有些变更现在会挂起、之后却不会，就会出现 **Let changes run without approval**：勾选之前请先看清原因。停用插件本身也可能需要第二个人批准。
5. 检查 **Administration → Approvals**。

导入需要 `approval:manage`；如果会改动角色，还需要 `user:admin`：在插件中可以批准的角色会得到 `approval:decide`。策略的历史会保留。移交之后又在插件里做的修改不会带过来，除非插件再次移交。

如果想在切换前放弃，请点击 **Waiting to take over** 旁边的 **Withdraw…**。等待中的策略会被丢弃，角色因此得到的权限也会收回。

## 退回 {#go-back}

**退回插件：** 重新启用它。它会立即按自己原有的策略接手，Rahdar 自带的策略则保留并等待。你在 Rahdar 中做的修改不会传给插件。

**退回旧版 Rahdar：** 请在退回**之前**启用插件。旧版本不认识内置策略，没有插件时会不经审批直接执行所有变更。

**不再使用审批：** 删除最后一条策略。这一操作需要第二个人批准，未处理的请求会被取消。

## 复制策略或自动化 {#copy-or-automate}

**Administration → Approvals** 中的 **Export** 会保存所有策略及其历史，**Import from a file** 可以读取这个文件，也可以在另一个安装中导入。策略用 id 指定环境和集群，所以导入后请检查 **Where**。已有策略时，导入需要第二个人批准。

脚本可以通过 [REST API](./api.md) 完成同样的操作：`GET /api/v1/approval-policies/export` 和 `POST /api/v1/approval-policies/import`，后者带上 `?dryRun=true` 时只说明会发生什么。所有字段见[文件格式](https://github.com/sudoitir/rahdar/blob/main/docs/approval-policies-file.md)。
