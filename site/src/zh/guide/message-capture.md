---
title: "消息捕获"
seoTitle: "捕获 Artemis address 上的每条消息 | Rahdar"
description: "把 Artemis address 路由的每条消息捕获到 Rahdar 自有、带环形上限的队列：它在 broker 上创建什么、代价是什么，以及如何移除。"
---

# 消息捕获 {#message-capture}

消息捕获支持 Artemis、ActiveMQ Classic 和 RabbitMQ。本页介绍 Artemis，它在那里是一个 divert；各系统分别创建什么，见 [Message search](/zh/guide/message-search#capture-per-system)。另见[各系统支持的功能](/zh/guide/supported-versions#features-by-system)。

实时 tail 和消息索引回答的问题，都比它们看上去的要弱。两者都靠**轮询**：每隔几秒浏览一次队列，记录那一刻队列里恰好有什么。如果队列消费得比轮询间隔还快，这些消息就完全不可见，而大多数健康的队列在大多数时候正是如此。

消息捕获补上了这个缺口。它需要按队列主动开启，并且会改动 broker 上的路由。因此本页会写清楚它创建了什么，以及怎样把它完全撤掉。

## 它是什么 {#what-it-is}

捕获使用一个**非独占 divert**，把某个 address 路由的每条消息复制到一个由 Rahdar 持有并消费的队列。你的消费者不受影响：非独占 divert 只复制，不会拿走消息。Rahdar 只消费自己的那份副本。

```
ORDER.IN ──non-exclusive divert──► rahdar.capture.<instance>.ORDER.IN.<subscription>
   (per node)                          ring-size N · address-full-policy=DROP
                                       expiry-delay · non-durable
                                              │
                                       Core consumer
                                              │
                             live tail · message index · request-reply
```
## 它在每个存活节点上创建什么 {#what-it-creates-on-each-live-node}

| 对象 | 用途 |
|---|---|
| 从源 address 出发的 `divert`，**非独占** | 负责复制。生产路由保持不变。 |
| 一个**非持久化、带环形上限的队列** | 存放副本。`ring-size` 的含义是：队列满时 broker 丢弃最旧的消息，而不是继续增长。 |
| `rahdar.capture.#` 上的 `address-setting` | 设置 `address-full-policy=DROP`，让 broker 永远不会因为 Rahdar 而阻塞生产者或开始分页；再设置 `expiry-delay`，使被遗弃的 tap 在存活时间上也有上限，而不仅限于大小。Artemis 官方文档不建议对存放环形队列的 address 做分页，所以这一项是 tap 的一部分，不能省略。 |
| `rahdar.capture.#` 上的 `security-setting` | 只允许 Rahdar 自己的 broker 角色消费该队列。捕获队列是生产 payload 的一份完整副本，如果不加保护地创建它，就等于让 broker 授权的每个客户端都能窃听你的流量。 |

Rahdar 连接所持有的角色由配置项 `rahdar.capture.broker-role` 决定，默认是 `amq`。Rahdar 无法自行发现它，因为 broker 没有提供“我是谁”这类读取接口。

## 它不会自行消失 {#it-does-not-disappear-on-its-own}

通过管理 API 创建的 divert、address setting 和 security setting，在 **broker 重启后依然存在**。这一点在 Artemis 2.56.0 上实测过，并非假设，见 [ADR-0065](/reference/adr/0065-runtime-broker-configuration-persists-across-restarts)（English）。

因此，移除必须显式操作：

- **在 Rahdar 中删除订阅。** 它会在所有已安装的节点上移除 divert、队列、address setting 和 security setting。
- 如果 Rahdar 本身已经不在了，环形上限和过期时间会限定代价：队列最多保存 `ring-size` 条消息，每条都不会比过期时间更老，而且队列不写入 journal。这个代价固定且有界，但需要你自己动手清除。

## 它会拒绝做什么 {#what-it-will-refuse-to-do}

有两项预检，原因都是否则会静默失败：

- **源 address 上已经有独占 divert。** Artemis 会先应用独占 divert，再应用其他 divert，所以排在它后面的捕获 divert 永远收不到消息：安装顺利，却什么也记录不到，看上去与一个安静的队列毫无区别。因此 Rahdar 会拒绝捕获，并指出该 divert，以及它的流量实际去往的 address。
- **没有权限限制捕获队列的访问。** 同样拒绝，并给出能授予该权限的 `security-setting`。

## 捕获结果说明了什么 {#what-a-captured-result-claims}

捕获按 **address 划分范围**。divert 在 address 路由阶段复制，早于 multicast 扇出。所以当一个 address 绑定了多个队列时，索引中每条被路由的消息只有一行，无法确定它被哪个订阅收到。凡是适用这一点的结果，控制台都会明确说明。Anycast 不受影响，因为 address 与队列本就重合。

捕获也是**按节点**的。tap 是节点本地的对象，每个存活节点都有自己的 divert、自己的捕获队列和自己的消费者。在复制主备对中，divert 保存在 bindings journal 里，所以被提升的备份节点通常启动时就已带有它（已实测，并非假设）；如果没有，下一轮 reconcile 会把它装上。无论哪种情况，这段空档都会如实记录而不是被平均掉：订阅按节点报告状态，查询如果读取的节点没有在捕获，也会明确告知。

捕获的行可以按**原始**队列名查询。从捕获队列到源 address 的映射是 Rahdar 自己的状态，不来自 broker header。另外，`_AMQ_ORIG_MESSAGE_ID` 提供源消息 ID；如果 broker 没有复制它，界面会给出“verify on broker”并置为禁用状态，同时写明原因，不会隐藏。

## 它受哪些上限约束 {#what-bounds-it}

| 上限 | 默认值 | 到达上限时 |
|---|---|---|
| `ring-size` | 10,000 | broker 丢弃最旧的消息。丢弃数量为估算值，并按节点报告。 |
| `expiry-delay` | 24h | broker 使其过期。`auto-create-expiry-resources` 处于关闭状态，所以不会有东西堆积。 |
| 摄入速率 | 每个订阅 500/s | 超出速率的消息被丢弃并计数，因此一个高流量订阅不会饿死其他订阅。 |
| 消息体大小 | 每条消息 256 KiB | 截断后存储并加标记，绝不会整条写入 Postgres。 |
| 保留期 | 7 天 | 直接删除分区。 |
| 存储大小 | 每个订阅 5 GiB | 订阅降级运行，并明确提示。 |

还可以设置可选的**捕获过滤器**（一个 Artemis 过滤表达式），缩小 broker 复制和 Rahdar 存储的范围，两边都不增加成本。

## 权限 {#permissions}

开启和关闭捕获需要 `capture:write`。它特意没有使用 `settings:write`：捕获会按计划改动 broker 路由，并产生生产 payload 的第二份副本，这与调整 Rahdar 轮询频率是两种不同的权限。每次安装和移除都会在调用 broker 之前写入审计，并在完成后更新结果。

## 相关决策 {#decisions}

- [ADR-0062](/reference/adr/0062-message-capture-is-a-divert-into-a-ring-bounded-queue)（English）：机制
- [ADR-0066](/reference/adr/0066-a-capture-tap-must-never-block-a-producer)（English）：为什么捕获 address 会自动创建
- [ADR-0065](/reference/adr/0065-runtime-broker-configuration-persists-across-restarts)（English）：为什么移除必须显式操作
- [ADR-0059](/reference/adr/0059-message-index-is-opt-in-and-disposable)（English）：捕获写入的索引
