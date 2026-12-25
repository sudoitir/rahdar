---
title: "Apache Kafka"
seoTitle: "Kafka UI 控制台：消费者组 lag、偏移量（offset）、topic、ACL | Rahdar"
description: "管理 Kafka 消费者组与 lag，安全地重置偏移量，查看 topic 配置、分区分布、副本复制、ACL 和事务。"
---

# Apache Kafka {#apache-kafka}

按[快速开始](/zh/guide/quickstart#register-a-cluster)中的方法注册 Kafka 集群后，它会和 Artemis 集群一起出现在全局视图中，健康状态按同一标准评判。Kafka 专属的页面在集群导航里，只对 Kafka 集群显示。所有系统共用的页面在 Kafka 上同样可用，差异见下文。支持哪些 Kafka 版本和模式，见[支持的 broker 版本](/zh/guide/supported-versions)。

Rahdar 描述 Kafka 的用词与其他系统一致：**topic** 是一个目的地，**读取某个 topic 的消费者组**是一个订阅。每种对象都保留各自的原生名称，所以表格行里写的是“Topic”或“Group on topic”，而不是一个中性的词。

## 托管 Kafka {#managed-kafka}

以下设置来自各服务商自己的文档。

| 服务 | 安全协议 | SASL 机制 | 账号 |
| --- | --- | --- | --- |
| Confluent Cloud | SASL over TLS | `PLAIN` | 用户名填集群 API key，密码填它的 secret |
| Amazon MSK | SASL over TLS，AWS 内部使用端口 9096 | `SCRAM-SHA-512` | 集群在 Secrets Manager 中的 secret 所含的用户名和密码 |
| Aiven | SASL over TLS，使用 SASL 端口 | `SCRAM-SHA-256` | 一个服务用户，并配上信任该项目 CA 的证书 |
| Azure Event Hubs | SASL over TLS，端口 9093 | `PLAIN` | 用户名填 `$ConnectionString`，密码填命名空间的连接字符串 |

不支持 Amazon MSK 的 IAM 访问控制。Event Hubs 只实现了 Kafka 管理 API 的一部分；缺少哪些功能，见集群的 Supported features。

**OAuth 客户端。**集群使用 `OAUTHBEARER` 时，填写 token 端点、客户端 id 和 secret，Rahdar 会自行登录并续期 token。broker 除 token 外还需要的内容填在 **Extensions** 中，每行一个 `name=value`：对 Confluent Cloud，`logicalCluster` 填集群 id（`lkc-…`），`identityPoolId` 填身份池 id（`pool-…`）；如果由 Confluent 自动匹配身份池，则不必填后者。直接粘贴的 token 只能用到过期为止，之后需要手动更换。

## 消费者组 {#consumer-groups}

**Messaging → Consumer groups** 列出每个消费者组的类型（classic、consumer 或 share）、状态（stable、empty 或 rebalancing）、成员数和 lag（消费滞后），分页读取。可以按名称、类型或状态过滤。

进入某个组的页面，会按 topic 逐个列出每个分区：该组已提交的偏移量、分区末尾的偏移量，以及两者之间的 lag；下面是成员列表，包含客户端 id、主机和分配到的分区。

**lag 是估算值，页面会明说。**一个组的 lag 是各分区 lag 之和。如果某个分区该组从未提交过偏移量，或者当前账号无权读取，这个分区就没有可累加的 lag。此时数字显示为 **≈ 12 400**，其无障碍名称中带有“estimate”；点开可以看到原因，系统能给出明细时还有 **Show partitions**，按最慢的分区在前列出各分区，并标明采样的时间。完全读不到的 lag 显示为 **Unavailable** 并附原因，绝不显示为 0。topic 被删除时，Kafka 会同时删除各组在该 topic 上提交的偏移量；在所有 broker 收到这一变更之前，组页面会把它们显示为最后提交的值，并注明该 topic 已被删除。

### 重置偏移量 {#reset-offsets}

**Reset offsets…** 用来改变组下一次读取的位置。拥有 `subscription:seek` 权限的用户才能使用；对偏移量无法修改的组（share 组没有偏移量）则置灰，并说明原因。

1. 选择 topic（默认全部）和目标位置：最早的偏移量、最新的偏移量、某个时间，或某个具体偏移量。
2. 要移动的内容会立即显示，此时什么都还没有改。每个分区会显示当前位置、重置后的位置，以及该组会跳过多少条记录（往新的方向移动时）或重新读取多少条记录（往旧的方向移动时）。
3. 按住按钮确认，按钮上会写明涉及的分区数。

所选内容保存在页面地址里，把链接发给同事，打开的就是同一份预览。

只有 **empty** 的组才能重置。如果组里还有成员，或正在 rebalance，页面会列出成员，每 5 秒重新检查一次，等成员全部离开后才提供重置。重置针对的是页面上显示的状态：如果之后组发生了变化（有成员加入，或偏移量移动了），就什么都不会移动，页面会显示现在重置会怎样。某个分区的偏移量超出范围时，同样会被拒绝，并指出是哪个分区。启用了审批关卡时，重置会等待批准，执行时会再次检查该组的状态。

重置之后，页面会继续跟踪这个组：消费者是否已经回来，还落后多少条记录。

**Put it back。**每次重置都会连同前后的偏移量一起记录。在 **Operations** 下，这次操作的页面提供 **Put it back**：先显示现在执行会怎样，再把每个分区移回原来的偏移量。原来没有偏移量的分区保持不动；topic 中已不存在的偏移量会被拒绝。对 topic 设置或客户端配额的修改也可以用同样的方式还原。

## Topic 配置 {#topic-configuration}

在 topic 行菜单中选择 **Configuration**，可以看到各项设置的当前生效值、来源（设在这个 topic 上、broker 默认值、broker 的配置文件，或 Kafka 的默认值）以及默认值。**敏感**值不会发送到浏览器。只读的设置会标明只读。

可以一次改多项设置（**Change**，或删除 topic 上的覆盖值，回退到默认值），然后点 **Review changes**。审查页面会列出每项设置修改前后的值、被删除的设置回退到什么值，以及 broker 对每个值自身的校验结果；被 broker 拒绝的值会阻止应用。**Apply** 针对审查时读到的状态执行，需要 `destination:update` 权限。

## ACL {#acls}

**Configuration → ACLs** 列出集群的访问控制条目：principal、权限（allow 或 deny）、操作、资源类型、名称以及名称的匹配方式。没有授权器的集群没有 ACL 入口；集群的 Supported features 会说明这一点，并指出开启授权器的 broker 设置（`authorizer.class.name`）。

可以添加条目（**Add an ACL**）和删除条目（**Remove**），然后点 **Review changes**。审查页面会显示每个受影响 principal 修改前后的有效权限，用文字说明将失去什么（例如“User:app loses READ on topic orders”），并提示 DENY 会覆盖 ALLOW。无论改动什么（只添加条目也一样），应用都需要按住按钮确认，审批门开启时还会被挂起等待批准。它需要 `access-rule:write` 权限，读取需要 `access-rule:read`。ACL 在批准期间又发生变化时，放行会被当作过期拒绝，不会调用任何东西。

脚本可以用操作 `access-rule.change` 做同样的修改，见[操作](/zh/guide/api#operations)。

## 客户端配额 {#client-quotas}

**Configuration → Client quotas** 列出限制客户端的配额：按用户、按 client id、两者组合、按 IP 地址，或各自的默认值。修改限额后点 **Review changes**：broker 会在不应用的情况下校验改动，审查页面用文字说明哪些实体的有效限额会改变。**默认值**还会覆盖没有自己配额的客户端，而集群无法列出它们，所以审查页面会这样说明，并且不给出猜测的数量。调低或删除限额，或修改默认值，都是破坏性确认。应用依据审查结果执行，审批门开启时会被挂起，审计事件记录修改前、修改后和回读的限额。读取需要 `quota:read`，修改需要 `quota:write`。

## Kafka Connect {#kafka-connect}

在集群的连接设置里登记 Kafka Connect 的 REST API：一个不含账号的 `http` 或 `https` 地址，以及可选的 `user:password` 凭据，凭据会被加密保存且不再显示。Rahdar 在保存时和每次请求之前都会按 endpoint 策略检查该地址。

**Messaging → Kafka Connect** 列出 connector，失败的排在前面，显示类型、状态、worker、task 数量和错误的第一行。如果 endpoint 没有响应，页面会说明无法访问，并给出原因和最后一次看到的时间。可以创建 connector、修改设置、暂停、恢复、重启或删除。每个改动都先预览，secret 在所有地方都会被遮蔽，只显示为 set、changed 或 unchanged。读取需要 `connector:read`，修改需要 `connector:write`。

## 事务 {#transactions}

**Activity → Transactions** 列出事务型生产者，包含状态、超时时间，以及事务扣住的分区。超过超时时间的事务会在顶部标出：协调器会自行中止它，在此之前它会一直阻塞这些分区。**Abort…** 会预览中止的效果，列出会被解除阻塞的分区，并说明该生产者会被 fence；按住按钮确认，需要 `transaction:abort` 权限。

列表下方的 **Hanging transactions** 只在你点击时才检查，并且只针对协调器不认识的未完成事务。没有超时会结束这类事务，它会拖住所有读取已提交记录的消费者。页面标题会说明每句话针对的是这两类中的哪一类。集群账号需要对所有 transactional id（`TransactionalId *`，且没有拒绝其中一部分的规则）、集群本身以及主题 `__transaction_state` 拥有 `Describe` 权限。缺少这些权限就无法知道哪些事务仍在运行，因此找到的事务会标为可能仍在运行，并且不能中止。该主题有分区没有 leader 时也是如此；集群的 authorizer 不以 ACL 形式列出规则时（例如 Ranger）同样如此：请以超级用户身份用 Kafka 自带的 `kafka-transactions.sh` 检查并中止。

## 拓扑 {#topology}

**Observe → Topology** 把一个 Kafka 集群显示为若干分组的图块，同时用文字陈述同样的事实；所有系统都使用这个页面（见[拓扑](/zh/guide/index)）。一个图块是一个为客户端提供服务的 broker，按机架分组。不服务客户端的 controller 是 controller quorum 分组条中的一个图块，该分组条会写出 leader，并说明是否达到多数；同时参与投票的 broker 在两处各有一个图块。链接把两个持有同一分区副本的 broker 连起来，用文字列出，并写明它们共有的分区数；出现问题时（某个共有副本不同步，或某个共有分区没有 leader）列在持有它们的机架下面，而且始终列在所选 broker 下面。quorum leader 用文字标出，而不只靠颜色。超过 24 个 broker 时图块缩小，超过 60 个时变成单元格；在大型集群中，健康的机架默认折叠，有问题的机架展开。超过 200 对时只保留最强的 200 对，页面会说明省略了多少条链接。无论如何，表格都会列出全部 broker。**Diagram** 和 **Table** 的选择保存在地址中。

图上方的健康摘要依次列出：已连上的 broker 数与已知 broker 数、controller、topic、分区、副本不足的分区、没有 leader 的分区、不由首选 leader 担任 leader 的分区，以及 controller quorum 是否达到多数。选中一个 broker，可以看到它担任 leader 的分区、持有的副本、不同步的副本、所在机架、地址、集群是否连上了它（没连上则给出原因），以及指向该 broker 配置的链接。需要关注的分区列在 **Needs attention** 下，并链接到 **Observe → Replication**。Kafka 不报告节点的内存、磁盘或文件描述符数据，所以图块展示的是集群自己能说明的内容：leader 数、持有的副本数、不同步的副本数和 quorum lag。这个页面上没有任何写操作：没有动作，也没有菜单。

集群不知道的数值显示为 **Unavailable** 并附原因，绝不显示为 0。

**ZooKeeper。**broker 及其链接照常显示。quorum 部分仍保留在页面上，并说明 controller 记录在 ZooKeeper 中，无法读取，因此不会被计为健康。

**4.0 之前的 KRaft。**页面显示 quorum 及其 leader 和投票成员，并说明 Kafka 4.0 之前不会列出被 fence 的 broker，所以列表里没有的 broker 不能当作健康。

**专用 controller。**不服务客户端的 controller 单独是一个图块。它不计入 broker 数，也没有副本共享的链接。

**topic 多于一次读取能描述的数量。**驱动一次最多描述 2,000 个 topic。达到或超过 2,000 时，topic 数和分区数会写成**至少**这个数，需要关注的分区数也一样。页面会说明读取不完整及其原因。需要关注的 topic 名称最多列出 20 个，页面会说明有多少个名称没有列出。

读取集群需要 `cluster:read` 权限。需要关注的分区数随该权限一起给出，它们对应的 topic 名称还需要 `destination:read`。没有这个权限时，名称不会显示，页面会注明，数量仍然保留。

`GET /clusters/{id}/kafka/cluster` 和 `kafka_describe_cluster` 工具已经移除。同样的信息现在通过 `GET /clusters/{id}/topology/graph` 获取，AI 助手使用 `describe_topology`。broker 的配置仍在 `/clusters/{id}/kafka/brokers/{broker}/config`。

## 分区与复制 {#partitions-and-replication}

topic 的行上有 **Partitions**。表格按 broker 报告的顺序保留每个分区的副本，第一个副本是**首选 leader**。当由其他副本担任 leader 时，该行会说明这一点，但不会重排列表。每个副本会显示是否同步、在该 broker 上占用的字节数，以及 broker 报告的 **offset lag**。字节数不是记录数，也不包含远程存储。未来副本（log 目录迁移尚未完成时产生）会标为 future。

集群能报告时，会显示 **Local log start** 和 **tiered offset**。没有启用分层存储的 topic 会注明这一点，此时本地起点与 log 起点相同。集群无法回答这次读取时，页面会说明原因，不会编造数字。读取 log 目录失败的 broker 只会被点名一次，其余已响应的 broker 上的副本照常显示。

**Observe → Replication** 只列出副本不足、有副本离线，或不由首选 leader 担任 leader 的分区。如果集群里一个都没有，页面会这样说明，并且不显示表格。这个页面本身不会写入任何内容。

有两个操作，都先预览，按住确认，并记入审计：

- 对你选中的分区执行 **Elect preferred leaders**。已经由第一个副本担任 leader 的分区保持不变。不支持 unclean 选举。
- 对单个分区执行 **Reassign**。表单从分区当前的副本开始。**Suggest placement** 保留现有副本，并为还没有副本的机架添加一个 broker。建议会明确标为建议。关闭表单不会发送任何内容。预览会显示新旧两组副本、两个复制因子、需要复制的字节数（估算）、以字节每秒计的限流，以及耗时估算。限流是必填项。复制因子低于 topic 的 `min.insync.replicas` 时，确认按钮置灰，并写明这两个数字。迁移完成后，本次迁移添加的限流会被移除，原来就已设置的限流会恢复。预览会说明会发生其中哪一种。

进行中的迁移会列出来，取消迁移同样要先预览再确认。两个操作都需要 `destination:update` 权限。没有该权限时，它们仍然可见但置灰，并写明所需权限。broker 无法执行的操作不会显示，集群的 Supported features 会列出它并说明原因。

## Kafka 上的共享页面 {#the-shared-screens-on-kafka}

### Groups on topics {#groups-on-topics}

**Messaging → Subscriptions** 的标题是 **Groups on topics**。每一行是一个 topic 上的一个组：它的 lag、当前状态和成员。有问题的组排在最前面，选中的组会在列表旁边打开，并显示最近一小时的情况。一个组只有在有已提交的偏移量或存活的分配时才会出现在这个列表里；两者都没有的组只在 **Messaging → Consumer groups** 中显示。

这里没有可创建的东西：组读取某个 topic 后就会出现在该 topic 上。路由类型、持久性、暂停和 ring size 不在这个页面上。对 group on topic 仍可使用清空（Purge）和重置偏移量。删除空的组仍在该组自己的页面上进行。删除这一行不会移除组的成员。

### Topics {#topics}

**Resources → Destinations** 的标题是 **Topics**，创建按钮写作 **New topic**。表单要填名称、分区数、复制因子，以及 topic 类型声明的那些设置（`cleanup.policy`、`retention.ms`、`retention.bytes`、`max.message.bytes`、`min.insync.replicas`）。按住按钮确认，需要 `destination:create` 权限。

### 浏览消息 {#browsing-messages}

默认情况下，一个 topic 或 topic 上的一个组，会在一张表里读取**所有分区**，表的上方是读取该 topic 的各个组。每一行有记录的写入时间、key、分区和偏移量，JSON 正文共有的每个字段也各占一列。选中的记录会在列表旁边打开，显示它的 headers 和正文，其余内容在 **Details** 里。每页最多 200 条记录，按时间戳排序，时间戳相同时依次按分区、偏移量排序。没有时间戳的记录会标明。如果某条记录排在页面已显示的记录之后，下一页仍会补上那条较早的记录，并从已显示记录之后继续读取。偏移量属于各自的分区：topic 没有统一的偏移量。下一页会从每个分区自己的偏移量继续，例如 `0:120,1:40`。仍欠着的较早偏移量会写在同一位置，例如 `0:12::10`：分区 0 从偏移量 12 继续，并且还要补上偏移量 10。必须在已显示的某条记录之前停止的读取写作 `0:10:11`。Latest 在第一页显示最新的记录，之后的页面继续读取更早的记录，不会再回到更新的记录。

选择 **One partition** 可以只看单个分区。起点可以是最早的记录、最新的记录、某个 **offset** 或某个**时间**。所有分区使用同一个偏移量，意思是每个分区各自的这个偏移量，而不是整个 topic 范围内的一个偏移量。浏览状态（所有分区或指定的单个分区，以及起点）保存在地址里，所以可以分享。

当偏移量超出末尾时，页面会说明（在单个分区上，说明该分区在哪里结束；在所有分区上，说明每个分区各在自己的偏移量处结束）。如果保留策略已经删掉了起点，浏览会从比你要求更晚的位置开始，页面也会说明。仍未结束或已中止的事务中的记录不会显示。有 key 而没有 value 的记录是 **tombstone**，页面会标明。记录的 **headers** 在详情中列出，并在行上显示数量；驱动自己的 `openbroker.*` 字段不会显示，非文本的值以 base64 显示。headers 与属性受同样的管控，所以被屏蔽的值依然被屏蔽。

### 过滤 topic {#filtering-a-topic}

过滤框的标题是 **Filter (SQL WHERE)**。它接受 [Message search](/zh/guide/message-search)方言的条件，可用的列有：`key`、`partition`、`offset`、`body`（以及用 `body->>'path'` 访问 JSON 值）、`timestamp`、`size`、`messageId` 和 `props.<header>`，例如 `partition = 2 AND key LIKE 'eu-%'`。Kafka 无法在存放记录的地方筛选，所以 Rahdar 依次从每个分区读取记录，保留匹配的那些，直到页面满了，或者已经**扫描**了 5,000 条记录，这个上限由所有分区共享（`rahdar.messages.log-filter-scan-cap`）。页面会说明扫描了多少条记录，以及每个分区从哪个偏移量扫到哪个偏移量，**Next** 会从这些记录之后继续：如果扫描在上限处停下而页面没有填满，后面可能还有匹配的记录。一个永远匹配不到的过滤条件，每页都要读这么多记录，所以请用分区或起点缩小范围。从最新记录开始过滤时，会从日志末尾往回退一个扫描上限的位置，再从那里往后读。

不属于该方言的过滤条件会被拒绝，并指出哪个关键字、运算符或列有问题以及位置；如果问题出在字面量上，则只给出位置，你在字符串里输入的内容不会被重复显示。如果过滤条件引用了内容规则会屏蔽的字段，而调用者没有 `message:clear` 权限，则在读取任何记录之前就会被拒绝，并指出这个字段；被规则归类的 key 会像 header 一样被屏蔽显示。

### 跟踪 topic {#following-a-topic}

**Follow** 从每个分区的末尾开始，实时显示到达的记录，不使用消费者组，也不提交偏移量。它接受同样的过滤条件，可以跟踪一个分区或全部分区（最多 64 个）。Rahdar 每秒轮询一次，每个分区每次最多读 200 条记录。跟踪是完整的，不是抽样：从起点开始的每条记录都会显示，除非视图提示出现 **gap**，表示保留策略或压缩在记录被读取之前就删掉了它们。如果某个分区的新记录多于一次轮询能读完的数量，它会标为 **behind** 并说明还有多少条在等待，追上之后也会说明。暂停时会保留新到的记录，并说明有多少条在等待。视图保留最新的 1,000 行，并会说明这一点。最多可以同时跟踪五个 topic，第六个会被拒绝，直到你停掉一个。离开页面时跟踪结束。需要 `message:read` 权限。

### 生产一条记录 {#producing-a-record}

**Produce record** 写入一条记录，可以带 key、value、headers 和可选的分区。key 和 value 各自可以写成 **none**（没有 key，或 tombstone）、**text**、**JSON**、**base64**，或者通过 schema registry 使用该侧的绑定，写成必须符合已注册 schema 的 JSON 对象；这里不会注册 schema。**Preview** 不写入任何内容：它会说明分区是你选的、由 key 的哈希决定，还是由生产者决定，两侧各自的大小，schema 的 subject、版本和 id，以及当某种 schema 类型无法校验该记录时的警告。不符合要求的记录会被拒绝，并指出字段，但不会显示内容。按住一个写有 topic 名称的按钮确认。如果自预览以来 schema、绑定或分区数发生了变化，Rahdar 会提示，并要求重新预览。

生产需要该 topic 上的 `message:produce` 权限，会作为 `message.produce` 经过审批关卡（审批人看到的是大小和 schema，看不到 key、value 或 header 的值），审计记录不含内容：分区规则、编码、subject 和版本、header 名称和大小、写入前分区的末尾偏移量，以及写入后记录落到的分区和偏移量。如果 broker 的确认一直没有返回，结果为 **in doubt**：再次生产之前，先去查找这条记录。向 topic 发送消息会被拒绝，请使用 **Produce record**。`produce_record` 工具通过 MCP 完成同样的事情：不带 `etag` 时是预览，带上预览返回的 `etag` 时才真正生产。

### 导出一页 {#exporting-a-page}

**Actions** 菜单里的 **Export** 把浏览的一页，或者 follow 持有的记录，保存为 CSV 或 JSON，包含 headers 以及解码后的 key 和 value。导出的内容与页面显示的完全一致：被屏蔽的值在文件里仍然是被屏蔽的。

### 清空与截断 {#purge-and-truncate}

Kafka 按保留策略而不是按消费来保留记录，所以删除记录的两种方式并不相同：

- 对 group on topic 执行 **Purge**（`subscription:purge`），会清空这一个组尚未读取的部分。预览会指出让系统拒绝该操作的成员或 rebalance，确认按钮保持置灰并说明原因。
- 对 topic 执行 **Truncate**（`destination:truncate`），会为**所有**读取者删除截断点之前的记录：截断点可以是每个分区一个偏移量，或一个时间。预览会说明将删除多少条记录，并列出每个会丢失未读记录的组及数量。压缩 topic 会拒绝该操作，并附上 broker 给出的原因。按住一个写有记录数的按钮确认；启用审批关卡时需要等待批准；审计会记录前后的 log start offset。

### 针对单条记录的操作 {#per-record-actions}

Kafka 的记录是不可变且共享的，所以无法移动、复制、重试或删除单条记录。这些操作不会显示，Supported features 会列出它们并说明原因，API 也会以同样的原因拒绝它们。系统类型不具备的其他操作也是如此。

## 账号看不到的内容 {#what-the-account-cannot-see}

集群账号无权 `Describe` 的内容，Kafka 会从列表中略去，而且不作任何说明。Rahdar 会说明：这样的列表带有一行提示，写明略去了什么、需要授予什么权限。提示的措辞是“可能”，因为只能看到授权内容的账号，看到的也许已经是全部。

| 列表 | 账号需要的权限 |
| --- | --- |
| topic、分区，以及组的 lag | 对所有 topic 的 `Describe` |
| group on topic | 对所有 topic 和所有组的 `Describe` |
| 消费者组，以及删除或截断 topic 之前列出的组 | 对所有组的 `Describe` |
| 事务 | 对所有 transactional id 的 `Describe` |

```bash
kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal User:<account> --operation Describe --topic '*'
kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal User:<account> --operation Describe --group '*'
kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal User:<account> --operation Describe --transactional-id '*'
```

`READ` 已包含 `Describe`。对于组，仅有集群上的 `Describe` 并不够：Kafka 会列出这些组，但拒绝提供它们的详情；只要有一个组被拒绝，group on topic 列表就会为空或停留在旧数据。如果 Rahdar 无法判断是否还有未显示的组或事务，授予 topic `__consumer_offsets` 或 `__transaction_state` 上的 `Describe` 即可确定。授权后点击 **Check again**；否则提示会在十分钟内消失。在 API 和 MCP 的返回中，同样的信息在 `gaps` 字段里；没有已知的遗漏时，该字段不存在。

Rahdar 的做法是询问一个没有人使用的随机名称，这不会创建任何东西。如果账号被拒绝，broker 的 authorizer 日志会为每次询问记录一行：每次最多五行，与隐藏内容的多少无关。询问在每十分钟、每次变更之后以及点击 **Check again** 时进行。Transactions 页面则不同：页面打开期间，Kafka 会为它隐藏的每个 transactional id 记录一行。如果账号可以读取 ACL，Rahdar 还会对每类名称询问最多 20 个规则涉及的名称，先问拒绝规则涉及的，一旦被拒绝就停止。**在设置了 `allow.everyone.if.no.acl.found=true` 的集群上，不要为所有 topic 添加第一条规则**：原本因为没有规则涉及自己的 topic 而拥有访问权的所有账号，都会因此失去访问权。请只在规则遗漏了该账号的那些 topic 上授权。

有两种情况 Rahdar 无法发现：账号无权读取 ACL 时，某条规则隐藏了部分 topic；以及自定义 authorizer 在没有规则的情况下隐藏的名称。

## 用脚本做修改 {#changes-from-a-script}

以下修改可以作为[操作](/zh/guide/api#operations)通过 API 预览和执行，权限、审批和审计与各自页面上的相同。

| 修改 | 操作 |
| --- | --- |
| Broker 配置 | `broker.update-config` |
| Leader 选举与副本迁移 | `kafka.partition.elect`, `kafka.partition.reassign`, `kafka.partition.cancel-reassignment` |
| 未结束和挂起的事务 | `transaction.abort`, `transaction.abort-hanging` |
| Connector | `kafka.connector.change`, `kafka.connector.control` |
| Schema，以及 topic 的解码方式 | `schema.write`, `schema.binding` |

## 权限 {#permissions}

| 权限 | 允许的操作 |
| --- | --- |
| `subscription:seek` | 重置组的偏移量。 |
| `destination:update` | 修改 topic 配置、选举首选 leader，或重新分配副本。 |
| `destination:truncate` | 截断 topic。 |
| `message:produce` | 向 topic 生产记录。 |
| `access-rule:read` | 列出 ACL。 |
| `access-rule:write` | 添加和删除 ACL。 |
| `quota:read` | 查看客户端配额。 |
| `quota:write` | 设置和删除客户端配额。 |
| `connector:read` | 查看 connector、task 和设置（secret 被遮蔽）。 |
| `connector:write` | 创建、修改、暂停、恢复、重启和删除 connector。 |
| `transaction:read` | 列出事务。 |
| `transaction:abort` | 中止事务。 |

角色如何携带这些权限，见[团队与权限](/zh/guide/teams-and-permissions)。

## 能支持多大的集群 {#how-large-a-cluster-this-covers}

测量日期为 2026-10-30，使用 Rahdar `2026.10.65`（`506a77d0`），环境为一个 Kafka broker、208 个 topic、3,079 个分区和 311 个消费者组（350 个 group-on-topic 序列）。机器配置、测量方法和全部原始数据见规模指南。

在这个规模下，Kafka 各列表、包含 40 个 topic 的组、偏移量重置预览、topic 配置、ACL 列表、事务、broker、50 条记录的浏览以及积压明细，响应时间的第 95 百分位都在半秒以内。请求的行数超过可返回数量时，列表在 500 行处截止，响应体保持在 1 MiB 以下。抓取每个周期读取一次集群各节点和一次订阅，分区最多每 30 秒批量读取一次。一轮抓取在它的间隔内完成。

group on topic 的指标历史是每分钟一个样本，共六个序列，不论是否有记录在生产。以每秒 1,000 条记录的速率运行一小时，存了 123,510 行；安静的一小时存了 123,900 行。两者都低于每个序列、每个指标、每分钟一行的上限（126,000）。这一小时里 broker 事件存储没有新增 Kafka 行。订阅列表的实时更新，在名称数量超过 100 之后，是关于整个集群的一个信号。稳定读取时最长的帧为 18 字节，此版本上观察到的最长帧为 549 字节，都在 8,192 字节的预算之内。

## 相关文章 {#related-posts}

- [Kafka 仪表盘：该看什么](/zh/blog/2026-12-kafka-dashboard)：值得放上屏幕的几个数字，以及 Kafka 无法报告的内容。
- [acks=all 与 min.insync.replicas](/zh/blog/2026-12-kafka-durability-acks-min-insync-replicas)：哪些设置在保护记录。
- [安全重置 consumer group offset](/zh/blog/2026-12-reset-kafka-consumer-group-offsets-safely)：可放进运维手册的检查清单。
- [安全删除 Kafka topic](/zh/blog/2026-12-delete-kafka-topic-safely)：谁还在读，会丢失什么。
- [Kafka 消费者 lag](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)：持续增长、居高不变、分布不均，以及为什么只是估算值。
- [死信队列](/zh/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis)：在 Kafka 中如何工作，以及怎样把记录移回去。
