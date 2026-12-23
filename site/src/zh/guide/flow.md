---
title: "Flow"
seoTitle: "消息流向图：从生产者、路由到消费者 | Rahdar"
description: "在一张图里查看哪些应用向哪些地址发送消息，消息如何经由 divert、bridge 和集群节点路由到队列，又由谁消费，速率实时可见且来源可查。"
---

# Flow {#flow}

![Artemis 集群的 Flow 页面：可显示的图层，以及从生产者经目的地到其路由到的订阅的关系图；每条路由标有速率，没有消费者的订阅以红色标出。](/img/readme/flow-light.webp)

事故处理到一半，运维人员很少问“这个队列里有什么”。真正要问的是：
*“谁在往这里发消息？消息接下来去哪？为什么在堆积？”* Artemis 把这些答案分散在不同的界面：
连接在一个列表，消费者在另一个列表，divert 写在 `broker.xml` 里，从来没有一处能看到完整路径。

Flow 把整个集群的完整路径画在一个视图里：

**生产者 → 地址 → 队列 → 消费者**，divert、bridge 以及消息在集群节点之间的转发也画在它们周围。

## 读懂这张图 {#reading-the-graph}

各列从左到右，与消息的流向一致。节点的类型由形状表示，因此不依赖颜色：

| 形状 | 含义 |
|---|---|
| 胶囊 | 客户端，按客户端 id、用户或主机分组（在工具栏里选择） |
| 标签 | 地址，并标明投递方式：*每个队列各得一份副本*（multicast）或*队列共享消息*（anycast） |
| 方框 | 队列；名称下方的条表示它的积压量，以图中最深的队列为基准 |
| 六边形 | 集群的另一个节点，或集群之外的 bridge 目标 |

连线的**粗细**和**标签**表示速率，连线上**有圆点移动**，路径越繁忙，圆点越快越密。虚线表示空闲，点线表示仍在测量。只有出现问题时才会出现颜色，问题同时也会用文字写明：*no consumer*、*new dead letters*、*stalled*、*not connected*、*on 1 of 2 nodes*。

把鼠标悬停在任意节点上，或让它获得焦点，经过该节点的完整上下游路径会保持高亮，其余部分变淡。选中节点会打开详情：它的各项数据，流入和流出它的流量（附每个速率的来源和时效），以及几个按钮，可以把视图聚焦到它，或者在 Subscriptions（订阅本身）、Destinations、Consumers、Producers 或 Connections 中打开它。选中状态是地址的一部分，所以刷新页面或分享链接都会打开同样的详情。Flow 本身从不修改 broker。

右键单击节点，或让它获得焦点后按 **Shift+F10** 或菜单键，即可打开它的菜单：在可以执行操作的页面里打开该资源，复制它的名称或链接，对客户端还可以聚焦视图或打开它的连接。菜单里不会出现任何会修改 broker 的操作。

**Table** 视图把图里画出的内容原样列成可排序的表格，方便键盘和屏幕阅读器使用，也方便复制到工单里。每一行都有同样的菜单，可以通过它的 **Actions** 按钮或同样的按键打开。

## 它在哪个节点上？Split 布局 {#which-node-is-it-on-the-split-layout}

在多节点集群里，大多数积压背后的问题是：消息堆积在*哪个节点*上。**Split** 把图和一个监控面板并排放置，面板跟随当前选中的对象：

- **队列或地址**会按 broker 节点拆分：显示每个节点上的积压量、消费者数、流入消息数和流出消息数。表格上方用文字说明哪里不均衡：
  - *92% of the backlog is on artemis-b*：积压至少 100 条消息，且其中四分之三或更多在同一个节点上；
  - *artemis-b holds 9,000 messages and has no consumer; the consumers are on artemis-a*：某个节点有消息却没有消费者，而消费者在其他节点上；
  - *artemis-a receives 90% of messages in but delivers 50% of messages out*：在 1 msg/s 或更高的速率下，某个节点接收消息的占比比它投递消息的占比高出 40 个百分点或更多。

  其余情况显示 *Balanced across N nodes*。没有应答的节点会被如实列出，它的数据显示为 *unknown*，计算百分比时把它排除在外，而不是当作 0。
- **队列**还会显示每个节点的历史曲线，时间范围由你选择：每个节点一张小图，共用同一个纵轴刻度，高度可以直接比较。这些数据来自 Metrics，启用 Metrics 功能后才会出现。
- **客户端**显示每个节点上的速率。客户端的历史数据不保留，所以没有趋势图。
- **未选中任何对象**时，面板显示每个 broker 节点的汇总数据。

拖动分隔条可以调整面板大小，也可以让它获得焦点后用方向键调整；拖过最小宽度，或在分隔条上按 **Enter**，即可收起面板。面板大小会记在当前浏览器里。只有 Split 会向服务器请求按节点拆分的数据，所以 Graph 和 Table 的开销和以前一样。队列的同一份按节点拆分也在 **Metrics** 页面：把范围限定到一个队列，再打开 *Break down by broker node*。

## 有上限，是有意为之 {#bounded-on-purpose}

生产集群有成千上万个队列。Flow 默认只显示**最繁忙的 40 条路径**，按流入消息数、流出消息数或积压量排序，并且总会说明省略了多少条：

> Showing 40 of 1,212 paths, ranked by messages in.

顶部的汇总数据涵盖所有路径，而不只是显示出来的这些。要看到其余路径，可以调高上限（服务器最多绘制 200 条），或者把视图**聚焦**到某个客户端、地址或队列上，再一跳一跳地向外扩展。聚焦、排序、分组、图层、表格排序、布局和选中状态都保存在 URL 里，所以一个链接就能还原同样的视图。

排序使用半个数量级的分档，所以速率只差百分之几的两条路径不会在每次刷新时互换位置，只改变速率的刷新也不会移动任何节点。

## 速率从哪里来 {#where-the-rates-come-from}

每个速率都会标明它的来源和时效：

| 来源 | 用于 |
|---|---|
| **Sampled clients** | 生产者 → 地址，以及队列 → 消费者，数据来自每个客户端自己的计数器 |
| **Queue metrics** | 地址 → 队列，数据来自 Rahdar 本来就在执行的抓取。只由慢速轮询刷新的队列会显示 *~5 min average* |
| **Broker keeps no count** | divert。Artemis 不统计 divert 转移了多少消息，所以 Flow 只画出 divert 并如实说明，而不是编造一个数字 |

暂时算不出的速率显示为 **measuring…**，绝不会显示 `0`，因为 0 看起来像是路径已经停止。

## Rahdar 只在你查看时采样 {#rahdar-only-samples-while-you-are-watching}

按客户端统计的速率不是 broker 保存的数据，所以 Flow 自己采样，并且**只在该集群有 Flow 视图打开时**才采样。打开的视图会不断续订一个很短的租约；最后一个视图关闭约一分钟后，采样就会停止，此后 broker 完全看不到 Flow 带来的额外流量。

视图打开期间，每轮采样会**向每个提供服务的节点发送一个请求**，其中包含 Flow 需要的全部内容：生产者、消费者、divert、bridge、store-and-forward、临时队列和带过滤器的队列，以及死信地址和过期地址。这个请求与 Rahdar 的其他调用一样，计入同一个按节点的速率限制。部署多个 Rahdar 实例时，由其中一个采样，所有实例显示同样的结果。

在特别大的节点上，每轮读取的生产者数和消费者数有上限。节点上的数量超过上限时，Flow 会说明实际有多少、读取了多少，而不是把部分结果当成完整结果展示。

## 图层 {#layers}

路由以图层的形式绘制，可以在工具栏里打开或关闭：

| 图层 | 绘制内容 | 默认 |
|---|---|---|
| Routes | 一个目的地向另一个目的地的改道（exclusive forward）或复制，以及与本 broker 或其他 broker 上某个目的地相连的订阅；连接断开时，该链接显示为 *not connected*。没有过滤器的 exclusive forward 会把其目的地自己的订阅标为 *bypassed* | 开 |
| Cluster hops | 节点通过 store-and-forward 队列转移给另一个节点的消息 | 开 |
| Dead letter & expiry | 每个已显示队列中投递失败或已过期的消息的去向 | 关 |
| Temporary queues | 每个客户端对应一个节点，汇总它所有短生命周期的回复队列 | 关 |
| Rahdar capture | Rahdar 自己的抓取探针，并标明属于 Rahdar | 关 |

绑定到**通配符**地址（例如 `orders.#`）的队列，会与它匹配到的具体地址相连。这种匹配假定使用 Artemis 默认的通配符语法，因为重新定义了该语法的 `broker.xml` 无法通过管理接口读取，所以每当视图画出这样的连接，都会声明这个假设。

## 缺少数据时，Flow 会说明原因 {#when-something-is-missing-flow-says-why}

- **没有应答**的节点会被点名，并说明它的客户端没有显示。
- **拒绝列出客户端**的节点会被点名，并给出授予该权限所需的 `management.xml` 访问配置。
- **读不到路由信息**的节点仍会显示它的客户端，并说明它的 divert 和 bridge 可能缺失。
- **不上报速率所需计数器**的 broker 显示 *rate unavailable*，而不是 0。

## 动画与无障碍 {#motion-and-accessibility}

动画可以在工具栏里暂停；标签页或图不在可见范围时会自动停止；**当系统设置要求减少动态效果时，完全不绘制动画**，此时线条粗细和标签仍然表示每个速率。每个节点都可以用键盘访问：按 Enter 打开详情，按 Escape 关闭，焦点回到原来的位置。

## 设置 {#settings}

在 **Settings → Flow** 下修改，无需重启：

| 设置 | 默认值 | |
|---|---|---|
| Sampling interval | 15s | 不会低于 10s |
| Rows read per node | 5000 | 每轮采样从一个节点读取的生产者数和消费者数的上限，二者各自计算 |
| Observation lease | 60s | 最后一个 Flow 视图关闭后，采样继续多久 |

查看 Flow 需要 `cluster:read` 权限。设计记录在 [ADR-0080](/reference/adr/0080-flow-graph-elk-layered-layout-and-svg-motion)（布局和动画，英文）和 [ADR-0081](/reference/adr/0081-demand-driven-client-sampling)（采样，英文）中，按节点拆分的设计在 [ADR-0110](/reference/adr/0110-per-node-metric-series-and-flow-breakdown)（英文）中。
