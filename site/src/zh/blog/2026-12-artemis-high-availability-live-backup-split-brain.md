---
title: "Artemis 高可用与脑裂：live/backup 主备怎么选主"
description: "Artemis 的 live/backup 主备如何决定谁来服务，复制模式为什么会脑裂，仲裁投票怎样防止脑裂，以及 Rahdar 如何标出两个 live 节点。"
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - artemis
  - high-availability
  - split-brain
  - operations
image: /blog/2026-12-artemis-high-availability-live-backup-split-brain/artemis-topology-light.webp
---

# Artemis 高可用与脑裂：live/backup 主备怎么选主 {#activemq-artemis-high-availability-and-split-brain}

ActiveMQ Artemis 的高可用主备由两个共用同一身份的 broker 组成：live 节点对外服务，backup 节点等待接管。共享存储模式下，两者靠一份共同挂载的 journal 上的文件锁来区分。复制模式下，backup 持有自己的 journal 副本，由仲裁投票加网络检查决定它能不能自行升主。判断出错时，复制模式可能脑裂（split brain），共享存储则几乎不会。无论哪种模式，你都应该向 broker 本身读取真实状态，而不是看配置。

## live/backup 主备如何决定谁是 live {#how-a-live-backup-pair-decides-who-is-live}

一对主备包含一个 live broker（新版 Artemis 称 primary，旧版称 master）和一个配置为接替它的 backup。两者使用相同的 node ID，控制台因此能把它们认作一对。任一时刻只有一个节点接受客户端连接。backup 启动后会加入集群并保持被动：在决定成为 live 之前，它不会为客户端打开任何 acceptor。

两种模式的区别在于：backup 如何得知 live 已经消失，又如何证明自己有权接管。

| | 复制 | 共享存储 |
| --- | --- | --- |
| journal 在哪里 | 在各 broker 自己的磁盘上，由 live 复制给 backup | 在两个 broker 共同挂载的一个共享卷上 |
| 靠什么防止出现两个 live | 仲裁投票，可再加网络检查 | 共享 journal 上的文件锁 |
| backup 会不会丢消息 | 会，如果 live 宕机时 backup 尚未同步 | 不会，它读的是同一份 journal |
| 你需要提供什么 | 能承受网络分区的网络，以及足够多可以投票的集群节点 | 锁语义正确的共享文件系统 |
| 主要故障模式 | 脑裂 | 锁失效，或共享卷太慢 |

两种模式都谈不上绝对安全，只是把风险放在了不同的地方。

## 共享存储：一份 journal，一把锁 {#shared-store-one-journal-one-lock}

共享存储模式下，两个 broker 的 journal 目录指向同一份存储（SAN，或支持正确加锁的网络文件系统）。live 启动时在 journal 上加锁，backup 则不断尝试获取同一把锁。live 宕机后锁被释放，backup 拿到锁，加载 journal 并开始服务。

安全性来自这把锁，所以整个设计都取决于锁是否可信。Artemis 的文档要求共享文件系统必须提供跨机器有效的锁。如果某个卷让两个 broker 都以为自己持有锁，就会出现两个 live 节点，这是存储故障，不是 broker 的故障。

除非存储本身有冗余，共享卷就是单点故障，而且每次 journal 写入都要承担它的延迟。

## 复制：backup 有自己的一份副本 {#replication-the-backup-has-its-own-copy}

复制模式下，live 把 journal 的变更流式发送给 backup，持久消息要等 backup 也收到后，才会向生产者确认。主备健康时，backup 会报告自己正在复制且已同步。此时发生故障转移（failover），已确认的消息一条都不会丢。

有两点要注意：

- 刚启动的 backup 要先复制现有的 journal。完成之前它没有同步，这段时间内发生故障转移可能丢消息。控制台应该把这个状态显示出来。
- backup 消失后，live 会继续服务，但此时它的 journal 没有任何副本。`vote-on-replication-failure` 设置决定它是否询问集群自己该不该继续运行。

难点不在复制，而在升主的决定。

## 复制模式为什么会脑裂 {#why-replication-can-split-brain}

backup 只知道一件事：它收不到 live 的消息了。这件事有两种原因。可能 live 真的宕机了，backup 必须接管；也可能只是两者之间的网络断了，live 好好的，还在服务自己的客户端，这时升主就会多出第二个 live。

如果 backup 在第二种情况下升主，同一个 node ID 上就有了两个 live 节点。它们各自把消息写进自己的 journal，两份 journal 从此分叉，合并只能靠人工。这就是脑裂，比它本想避免的那次中断更糟。

集群里只有这一对主备时，没有任何办法区分这两种原因。Rahdar 的 setup review 把这种配置称为经典配置：一个 primary 加一个 backup，使用仲裁投票，而只有一个 primary 时没有人可以投票。Artemis 会记录 `AMQ221083: ignoring quorum vote as max cluster size is 1`，之后只要 backup 联系不上 primary 就会升主。

## 仲裁投票：问问别人 {#quorum-voting-ask-the-others}

仲裁投票让 backup 在升主前先问一圈。联系不上 live 时，它会询问集群里其他 live 节点是否还能看到它。多数节点说 live 还在，backup 就保持被动；多数节点同意它已经消失，backup 才接管。

只有存在投票者，投票才有意义。三对或更多的 primary/backup 才能形成真正的多数。只有两个 primary 时，剩下的那个 primary 说了算，比没有强，但仍然脆弱。只有一对时，根本没有投票。

投票之外还有其他缓解措施：

- **网络检查。** 设置 `network-check-list` 后，broker 会拿到一组必须能连通的地址。如果这些地址全部连不上，broker 就判定问题出在自己这一侧并停止运行，不再对客户端服务，也不会在孤立状态下自行升主。对于单独的一对主备，这是最常用的缓解办法。
- **分布式锁管理器。** 较新的 Artemis 版本支持可插拔的锁管理器（文档中的实现是 ZooKeeper），由外部锁决定谁来升主，做法和共享存储的文件锁类似，但 journal 是复制的。

只有复制而没有以上任何一项的主备，就是在等一次网络分区来引发脑裂。要检查集群是否存在这个问题，可以看 [Setup review](/zh/guide/setup-review)：它会把单个复制主备标为 critical，并给出修复所需的 `broker.xml` 改动。它看不到是否配置了 pinger，因为管理 API 没有暴露这项设置，检查结果里也会如实说明。

## 故障转移与回切，客户端会看到什么 {#what-failover-and-failback-look-like-for-clients}

对客户端来说，故障转移就是一次重连。配置了 HA 的 Core 客户端会从集群获取拓扑，其中包含 backup。与 live 的连接断开后，它会重试，等 backup 升主后再连上去。重试行为由 `reconnect-attempts` 和 `retry-interval` 这类连接参数控制，重试次数配得太少，客户端会在 backup 就绪之前就放弃。

有三点值得了解：

- 会话会在新 broker 上重建。如果主备当时是同步的，旧 broker 已确认的持久消息都在。
- 故障发生时尚未结束的事务，不能假定已经提交，应用必须能够重试。
- 非持久订阅和临时队列不会保留，因为它们从未写入 journal。

回切（failback）是反方向的一趟。原来的 live 重启后，如果 backup 配置了 `allow-failback`，它可以拿回自己的角色。重启的 broker 要先追上 backup 在服务期间写入的数据，然后客户端再切回来。

## 要从 broker 读取 Artemis 的 HA 角色，不要看 broker.xml {#read-artemis-ha-roles-from-the-brokers-not-broker-xml}

这是控制台和监控面板的一个陷阱。`broker.xml` 写明了哪个 broker 是 primary，哪个是 backup，但那只是 broker 启动时被告知要做的事。故障转移之后，backup 成了 live，primary 可能已经停止，或者以 backup 身份在运行，而配置文件并没有变。从配置读角色的控制台，会在最关键的时候给出错误的画面。

Rahdar 从不根据配置推断 HA 角色。每个周期它都会询问每个节点自己是否处于 active，Topology 页面显示的就是这个答案。同一对主备共用一个 node ID，正在服务的节点画在轴线上方，backup 画在下方，每种状态都用文字写明，颜色只用来强调。

![Rahdar Topology 页面中的 Artemis 高可用：live 与 backup 主备，每个节点的角色都取自节点本身](/blog/2026-12-artemis-high-availability-live-backup-split-brain/artemis-topology-light.webp)

一对主备可能显示的状态包括：live 且正在服务、backup 正在复制且已同步、backup 尚未追上（页面会提示此时故障转移可能丢消息）、standby、stopped、unreachable 和 split brain。

## Rahdar 如何检测到两个 live 节点 {#how-rahdar-detects-two-live-nodes}

如果同一对主备里的两个节点都报告自己是 active，就是脑裂，Rahdar 会发出 critical 告警。Topology 页面会给两个节点标上方块，并把这对主备的轴线变成红色。

最朴素的检查方式有个缺陷。Rahdar 逐个节点读取状态，每次调用相隔几秒。在计划内的故障转移期间，一个节点的读数可能还是 active，稍后另一个节点的读数也是 active，但两者其实从未在同一时刻同时是 live。只要读到一次双 active 就报警的检查，会在例行维护时发出 critical 告警，而总是虚报的告警迟早会被静音。

所以 Rahdar 要求交叉印证，这记录在 ADR-0012 中。同一周期里一对主备的两个节点都是 active，只算疑似；下一周期仍是同样的结果，才算 critical，只有 critical 才会发出告警。没有重复出现的读数被视为采样偏差，疑似状态随之清除。检测大约需要 HA 层的两个周期，默认一个周期 5 秒，所以约 10 秒。ADR 接受这一个周期的延迟，因为真正的脑裂会一直持续，直到有人处理。

Rahdar 在一个屏幕上显示整个环境中所有集群的这些状态。它是开源的，如果它对你有用，欢迎在 [GitHub](https://github.com/sudoitir/rahdar) 上点个 Star，让更多运维同行找到它。用一个 compose 文件，几分钟就能跑起来，见[快速开始](/zh/guide/quickstart)。

Rahdar 在这方面也有局限。它报告的是节点自己说的状态，所以能告诉你有两个节点都是 live，却看不到管理 API 没有暴露的设置，例如 `network-check-list`，遇到这类情况它会明说，不会猜。[Artemis 指南](/zh/guide/artemis)介绍了 Rahdar 向每个节点询问的 live 与 backup 角色，[高可用指南](/zh/guide/high-availability#broker-pairs-in-topology)列出了 Topology 页面上的每一种状态。日常该盯着什么，见 [ActiveMQ Artemis 仪表盘](/zh/blog/2026-12-artemis-dashboard)。

## 信任一对主备之前的检查清单 {#a-checklist-before-you-trust-a-pair}

- 弄清楚你用的是复制还是共享存储，以及为什么。
- 用复制时，运行三对或更多主备，让投票能形成多数，或者加上网络检查和锁管理器。
- 用共享存储时，测试两台机器争抢时文件系统锁是否有效。
- 留意尚未追上的 backup，此时发生故障转移可能丢消息。
- 设置客户端的 `reconnect-attempts` 和 `retry-interval`，让客户端能撑过一次升主。
- 从节点读取 live 和 backup 角色，不要看配置文件。

## 常见问题 {#faq}

### Artemis 的复制和共享存储有什么区别？ {#what-is-the-difference-between-replication-and-shared-store-in-artemis}

共享存储下，live 和 backup 使用共享卷上的同一份 journal，由文件锁决定谁是 live。复制模式下，每个 broker 有自己的 journal，live 把变更复制给 backup。共享存储靠锁避免脑裂，需要可靠的共享存储；复制不需要共享存储，但要靠仲裁投票或网络检查来避免脑裂。

### ActiveMQ Artemis 里的脑裂是什么？ {#what-is-split-brain-in-activemq-artemis}

脑裂是指同一对主备的两个 broker 同时对客户端提供服务：live 还在运行时，backup 却升主了，通常发生在两者之间的网络分区之后。两个节点各自把消息写进自己的 journal，journal 因此分叉，只能手工对账。

### 仲裁投票如何防止脑裂？ {#how-does-quorum-voting-prevent-split-brain}

backup 联系不上 live 时，会询问集群里其他 live 节点是否还能看到它，只有多数节点确认 live 已经消失才会升主。这需要足够多的 broker 参与投票，所以单独一对 live/backup 得不到任何保护，需要网络检查或锁管理器。

### 故障转移后，客户端会丢消息吗？ {#does-a-failed-over-client-lose-messages}

如果主备当时是同步的，旧 broker 已确认的持久消息都在 backup 上，不会丢失。故障发生时尚未结束的事务可能没有提交，非持久订阅也不会保留，所以应用应该准备好重试。

<small>Apache ActiveMQ Artemis 是 Apache Software Foundation 的商标。Rahdar 与其无隶属关系，也未获其认可。</small>
