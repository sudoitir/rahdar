---
layout: home
title: "Rahdar"
titleTemplate: 一个控制台，管理 Kafka、RabbitMQ、ActiveMQ 与 Artemis
head:
  - - meta
    - name: description
      content: 看清 Apache Kafka、RabbitMQ、Apache ActiveMQ Classic 与 Apache ActiveMQ Artemis 上哪里卡住、为什么卡住，再先预览后修复。开源，运行在你自己的服务器上。

hero:
  name: Rahdar
  text: 一个控制台，管理 Kafka、RabbitMQ、ActiveMQ 与 Artemis
  tagline: 看清所有集群里哪里卡住、为什么卡住，然后先预览、再修复。开源，运行在你自己的服务器上。
  actions:
    - theme: brand
      text: 一条命令试用
      link: /zh/guide/quickstart#try-it
    - theme: alt
      text: 安装
      link: /zh/guide/quickstart#install-it
    - theme: alt
      text: GitHub
      link: https://github.com/sudoitir/rahdar

features:
  - title: 对 Broker 友好
    details: 批量读取、分级轮询、每个节点限速。Rahdar 绝不能成为 Broker 倒下的原因。
    link: /zh/guide/
  - title: 破坏性操作先预览
    details: dry run 会说明影响范围。按住按钮确认。
    link: /zh/guide/
  - title: 状态来自 Broker，而不是配置
    details: 谁是 live，每次轮询都向 live 节点询问。
    link: /zh/guide/
  - title: 只显示你的集群能做的事
    details: 其余的列在 Supported features 中，说明原因以及怎样才能启用。
    link: /zh/guide/
---

![仪表盘：节点 artemis-b2 已有 7 分钟没有应答，ledger.postings 中有 61,218 条消息在等待，每秒增加 143 条；Artemis、Kafka、RabbitMQ 与 ActiveMQ Classic 上的四个集群各自显示流入、等待与流出的消息。](/img/readme/dashboard-light.webp)

## 四个系统，各用各的话说

- **Apache Kafka®** 2.1 及以上，KRaft 与 ZooKeeper 模式。逐分区的消费者组与延迟、带预览的偏移量重置、注明每个值来源的主题配置、ACL、事务、按机架划分的 Broker。见 [Kafka 指南](/zh/guide/kafka)与[支持的 Broker 版本](/zh/guide/supported-versions)。
- **RabbitMQ** 3.13 及以上，已测试 4.x。带告警与分区的节点、虚拟主机、绑定、列出所匹配队列的策略、Shovel 与 Federation、经典队列、仲裁队列与流队列。见 [RabbitMQ 指南](/zh/guide/rabbitmq)。
- **Apache ActiveMQ® Classic** 5.18 及以上，已测试 6.x。单个 Broker 或共享存储主备对、目的地、消息、死信、存储与内存告警，以及把积压迁到 Artemis。见 [ActiveMQ Classic 指南](/zh/guide/activemq)。
- **Apache ActiveMQ® Artemis** 2.33.0 及以上。主备对、Flow、Message search、请求-应答追踪、逐节点显示漂移的 Broker 配置、配置检查。

Rahdar 通过开源的 Broker SDK [OpenBroker](https://github.com/sudoitir/openbroker) 与 Broker 通信，每个系统一个驱动。

## 正在处理故障？

- [安全重置 consumer group offset](/zh/blog/2026-12-reset-kafka-consumer-group-offsets-safely)
- [删除 Kafka topic](/zh/blog/2026-12-delete-kafka-topic-safely)
- [重投死信](/zh/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis)
- [读懂 consumer lag](/zh/blog/2026-12-kafka-consumer-lag-is-an-estimate)

## 简短的“不做”清单

- 读不到的数字，它不会显示成 0。
- 它不会提供你的集群做不到的操作。Supported features 会列出它们，并说明原因。
- 它不会移动或删除 Kafka 的单条记录。记录不可变，并由所有读者共享。
- 它不会重置仍有成员的消费者组。
- 它不会浏览 RabbitMQ 的经典队列或仲裁队列。读取会把消息从它们的消费者手中拿走。
- 它不会估算 RabbitMQ 流的积压。流没有积压。
- 它无法区分以相同配置重新创建的 RabbitMQ 资源。确认对话框会说明这一点。
- 它不会截断过大的查询。它会拒绝，并给出估算值。
- 它不会释放你的磁盘、重启你的消费者，也不会启动、停止或托管你的 Broker。
- 它不会要求你重建它的数据库。升级会就地修改数据库，并保留你的数据。

## 一条命令试用

```bash
curl -fsSL https://rahdar.dev/try.yaml | docker compose -p rahdar-try -f - up
```

它会启动 Rahdar 和 Kafka、RabbitMQ、Artemis 示例 Broker，并打印登录方式。约需 3 GB 内存和 900 MB 下载，不保留任何数据。

正式安装时，你的 Broker 本来就存在：Rahdar 只负责纳管，不会去启动它们。在界面中用 Artemis 管理 URL、Kafka 引导服务器或 RabbitMQ 管理 URL 注册集群，保存之前会检查能否连到每一个 Broker。[完整快速开始 →](/zh/guide/quickstart)

<small>Apache、Apache Kafka、Kafka、Apache ActiveMQ、ActiveMQ 与 Artemis 是 Apache 软件基金会的商标；RabbitMQ 是其所有者的商标。Rahdar 与它们没有关联，也未获得它们的认可。</small>
