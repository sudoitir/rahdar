---
title: "SQL Console"
seoTitle: "用 SQL 查询 Artemis 消息 | Rahdar"
description: "用 SQL 跨整个 Artemis 集群查询消息，连 JMS 选择器看不到的消息体也能查，运行前就会显示查询的代价。"
---

# SQL Console {#sql-console}

SQL Console 可以读取 Artemis 队列、Kafka topic 和 RabbitMQ stream；消息索引仅支持 Artemis。参见[各系统支持的功能](/zh/guide/supported-versions#features-by-system)。

![SQL Console：对 ORDERS.* 下各订阅的一次查询，谓词下推到各 broker，每个节点的应答，以及找到的行](/img/readme/sql-light.webp)

运维人员真正要问的往往是：*“订单 4471 去哪了？”*
Artemis 回答不了。它唯一的服务端过滤手段是 JMS 选择器，只能看到消息头和应用属性，**看不到消息体**，而且一次只作用于一个节点上的一个队列。

SQL Console 可以回答：一条查询，覆盖集群中的所有队列。

```sql
SELECT * FROM "ORDER.*"
WHERE body->>'orderId' = '4471'
LIMIT 50
```

## 真正的 SQL 语法，精简的子集 {#a-real-dialect-a-small-subset}

只支持 `SELECT`。只能有一个 `FROM`。可用 `WHERE`、`ORDER BY`、`LIMIT`。没有 join、子查询、union 和 CTE，也无法写出任何修改数据的语句。

刻意采用真正的 SQL 语法，是为了让编辑器现成的语法、高亮和补全无需改造就能工作。查询先解析成 AST，再按固定的列目录逐个节点类型校验，默认一律拒绝。不会对查询文本做模式匹配来校验；用正则表达式断言“不含 `DROP`”，正是这类功能最常见的出错方式。

队列名必须用双引号括起来，因为 `ORDER.IN` 里有保留字和点号。通配符沿用 Artemis 的规则，而不是 SQL 的：`*` 匹配以点分隔的一级，`#` 匹配多级。

## 查询读取哪里的数据 {#where-the-query-reads}

由 schema 限定符决定读取哪个后端，它写在查询文本里，所以粘贴进工单的查询仍然能说明数据来自哪里。

| | |
|---|---|
| `FROM broker."Q"` | 在线 broker。当前的真实状态。 |
| `FROM index."Q"` | 历史索引。仍保留已被消费的消息，且只覆盖你订阅过的队列。 |
| `FROM "Q"` | 如果查询涉及的每个队列在其节点上都已捕获，就读索引，否则读在线 broker；只做采样的队列按在线数据读取。捕获不会回填，所以开始捕获时队列里已有的消息不在索引中；结果会说明索引从哪里开始。执行计划会说明它选了哪一个。 |

## 运行前就能看到谓词的代价 {#what-a-predicate-costs-—-before-you-run-it}

这一节最值得了解。顶层每个 `AND` 子句都会被归类：

| 类别 | 含义 |
|---|---|
| **Target** | 决定读取哪些队列。没有代价。 |
| **Pushdown** | 变成 JMS 选择器，由 broker 过滤，Rahdar 看不到不匹配的消息。没有代价。 |
| **Scan** | Rahdar 要检查 broker 返回的每一条消息。 |

消息头和应用属性可以下推。消息体永远不能，因为只有 Rahdar 能读它。编辑器下方的**代价行**会在**运行前**用一句带文字和数字的话告诉你查询属于哪一类。如果超过配置的代价上限，查询会被拒绝，并给出估算值、上限和缩小范围的提示。系统选择拒绝而不是截断：截断的结果一眼看上去与完整结果没有区别，故障处理中的运维人员会把它当成“没有这条消息”。

| 代价行显示 | 含义 |
|---|---|
| **Broker-filtered** | 由 broker 过滤。Rahdar 最多从队列中检查行数上限那么多条消息。 |
| **Scan** | Rahdar 会读取并检查各节点队列上约 *n* 条消息。请先加一个消息头谓词缩小范围。 |
| **Index** | 查询读取 Rahdar 的索引，最多返回行数上限那么多行。不读取任何 broker。 |
| **No cost** | 没有队列匹配 `FROM` 模式，所以什么都不读。 |
| **Estimating** | 文本在请求执行计划之后又改动过。 |
| **Unavailable** | 无法估算，代价行会说明原因：编辑器为空、你无权在此读取消息、查询有语法错误，或执行计划失败。无法获得的估算永远不会显示为零。 |

代价行不会在你输入时朗读。编辑器和 **Run** 都以它作为说明文字，所以焦点落到其中任何一个时，屏幕阅读器才会读出它。

::: tip 一个值得单独说明的陷阱
单独使用时免费的谓词，放进与消息体谓词的 `OR` 里就不再免费。只下推 `OR` 的一侧，会缩小另一侧能看到的消息集合，所以含有 scan 的析取式会整体按 scan 处理。在这方面，这是唯一一种会悄无声息地给出*错误*结果（而不只是变慢）的失误。
:::

## 编写、运行与取消 {#writing-running-and-cancelling}

编辑器位于结果上方，二者在同一个工作区里。拖动两者之间的分隔条，或者聚焦分隔条后按 **↑** 或 **↓**（每次 5%，按住 **Shift** 为 10%），也可以按 **Home** 和 **End** 得到最小和最大的编辑器。最小的编辑器仍显示三行文本和下面的代价行。Rahdar 会在当前浏览器中记住这个比例。

**Run** 和 **Cancel** 并排放在工作区上方的 Query 工具栏里，所以无论编辑器多小都能看到。**Ctrl .**（Mac 上是 **⌘ .**）可以在编辑器内或页面任意位置取消查询。取消会关闭数据流，从而释放服务端的查询并停止所有 broker 读取。已经到达的行会留在屏幕上，控制台会说明查询已取消，这些行不是完整答案。取消实时 tail 只是让它停下。**Escape** 从不取消查询：它依次关闭补全、折叠选区，最后把焦点从编辑器移到 Query 工具栏。

语法错误会在编辑器中标在出错的 token 上，原因显示在旁边和代价行里。**F8** 跳到该错误，**Ctrl Shift M** 列出所有诊断信息。被拒绝或失败的查询会显示为错误，附带原因和下一步建议；被拒绝时还会给出估算值和所依据的上限。

结果使用与其他视图相同的表格。它的 **Columns** 菜单可以显示或隐藏列，并用 **Move earlier** 和 **Move later** 按钮把列前移或后移，选择会保存在当前浏览器中。用来标识一行的消息列始终排在第一位。

## 列 {#columns}

可作为选择器的列（免费）：`priority`、`durable`、`timestamp`、`expiration`、`size`、`jmsType`、`correlationId`、`groupId`、`userId`，以及任何应用属性（写作 `props.<name>`）。

Target 列（免费）：`subscription`、`destination`、`node`。

Scan 列：`body`、`messageId`、`messageType`、`replyTo`，以及仅在索引上可用的 `observedAt`、`lastSeenAt`、`origin`、`orig_destination` 和 `sourceMessageId`。

在索引上，`MATCH (body) AGAINST ('terms')` 是对已存储消息体的全文搜索，由 GIN 索引提供，不做扫描；`ORDER BY match_rank` 按每行的匹配程度排序。带引号的短语、`-exclusion` 和 `or` 的用法与搜索框一致。二进制消息体不做全文索引；消息体是文本的 bytes 消息，则与其他消息一样可以搜索。

消息体中的 JSON 字段写作 `body->>'orderId'`。方言只接受 `now()`、`lower()`、`upper()` 这几个函数，以及相对时间中的 `interval`。相对时间会按每个节点实测的时钟偏移做归一化，所以时钟有偏差的 broker 也能返回正确结果。

## 示例 {#worked-examples}

```sql
-- Cheapest possible: no predicate, the broker returns its head pages.
SELECT * FROM "ORDER.IN" ORDER BY timestamp DESC LIMIT 100;

-- Both predicates become a selector across a wildcard. Still free.
SELECT * FROM "ORDER.*" WHERE priority > 4 AND durable = true LIMIT 200;

-- Application properties are selector-eligible too.
SELECT * FROM "ORDER.IN" WHERE props.tenant = 'acme' LIMIT 200;

-- A scan. Narrow it with a header predicate first.
SELECT * FROM "ORDER.IN" WHERE body LIKE '%4471%' LIMIT 50;

-- Full-text over stored bodies, ranked. Index only.
SELECT * FROM index."ORDER.*"
WHERE MATCH (body) AGAINST ('"order 4471" -cancelled')
ORDER BY match_rank DESC LIMIT 50;

-- A time window, quantized and skew-corrected.
SELECT * FROM "ORDER.*"
WHERE timestamp > now() - interval '2 hours'
ORDER BY timestamp DESC LIMIT 500;
```

## 可选的索引 {#the-optional-index}

消息索引**按队列选择启用**，受保留期限制，并且可以随时丢弃。它的作用是让你能查询已经被消费的消息，broker 理所当然已不再保留这些消息的任何信息。就访问控制和删除而言，它按保留的消息内容处理；丢弃索引只会损失历史，不会损害事实。

索引有两种填充方式，两者的含义不同：

| 模式 | 一行代表什么 |
|---|---|
| **Sampled** | 对该队列的一次轮询看到过这条消息。在两次轮询之间到达又被消费的消息不会被记录。 |
| **Captured** | 该地址路由过这条消息。中间是否有消费者消费过，没有影响。 |

捕获会改变 broker 上的路由，因此是一个有意为之的操作，有独立的权限和独立的页面：[消息捕获](/zh/guide/message-capture)。

## 实时 tail {#the-live-tail}

tail 是**轮询**，从不消费。它不会修改任何东西，也不会与你的消费者竞争。界面上会一直标明这一点，因为把采样得到的 tail 当成完整捕获，就可能得出消息从未发送的结论。

对已捕获队列的 tail 给出更强的保证，措辞也不同：该地址路由过的每条消息都会出现，不论是否被立即消费。两种说法绝不会混用：只要有一个节点没有 tap，它就退回采样 tail，并指出缺口在哪里。

## 对结果执行操作 {#acting-on-a-result}

不能，这是有意的。对结果行执行操作，会回到普通的消息操作，它们本来就带有 dry run、批量上限和审计记录。再开一条通向破坏性动作的路径，就多了一个可能把安全约定写错的地方。

## 相关决策 {#decisions}

- [ADR-0058](/reference/adr/0058-sql-console-query-model)：方言、AST 校验、谓词拆分
- [ADR-0059](/reference/adr/0059-message-index-is-opt-in-and-disposable)：索引
- [ADR-0060](/reference/adr/0060-sampled-tail-is-not-a-capture)：采样 tail
- [ADR-0062](/reference/adr/0062-message-capture-is-a-divert-into-a-ring-bounded-queue)：捕获
- [ADR-0063](/reference/adr/0063-postgres-full-text-over-the-message-index)：全文搜索
- [ADR-0064](/reference/adr/0064-query-execution-is-post-then-stream)：查询如何执行
