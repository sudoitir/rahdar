---
title: "ActiveMQ Classic 仪表盘：队列是空的，存储却满了"
description: "在我们的测试中，12 条死信就占满了 ActiveMQ Classic 的存储，让所有生产者停了下来。本文说明哪些数字能提前发现、怎样恢复，以及怎样预防。"
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-activemq-classic-dashboard/overview-light.webp
tags:
  - activemq
  - dashboard
  - monitoring
  - operations
---

# ActiveMQ Classic 仪表盘：队列是空的，存储却满了 {#activemq-classic-dashboard-a-full-store-with-empty-queues}

一个 ActiveMQ Classic broker 上，所有队列的生产者都卡住了。消费者正常，队列是空的，web 控制台里除了 `ActiveMQ.DLQ` 中的几条消息，什么都没有积压。问题恰恰出在这几条消息上。

我们在 ActiveMQ Classic 6.4.0 上重现了这个过程。这是一次测试，不是哪个客户的事故。为了几分钟内就能看到结果，我们把存储上限从默认配置的 100 GB 降到了 256 MB，其余存储配置保持默认。

## 测试中发生了什么 {#what-happened-in-the-test}

一个生产者向 `INVOICES` 发送 10 KB 的持久消息，一个消费者读取。每 2,000 条里有一条总是处理失败，重投六次后进入 `ActiveMQ.DLQ`。170 秒后，发送停住了。

| 发送停住时 | 数值 |
| --- | --- |
| `INVOICES` 发送和读取的消息数 | 24,014 和 24,014 |
| `INVOICES` 中等待的消息 | 0 |
| `ActiveMQ.DLQ` 中等待的消息 | 12 条，132 KB |
| 存储使用率 | 256 MB 的 101% |
| 内存使用率 | 0% |

另一个毫不相干的队列 `ORDERS` 也发不进去。broker 日志说明了为什么阻塞，但它写的是被阻塞的队列，而不是占满存储的队列：

~~~text
WARN | Usage(default:store:queue://ORDERS:store) percentUsage=0%, usage=268443237, limit=268435456, ...
Persistent store is Full, 100% of 268435456. Stopping producer (ID:...) to prevent flooding queue://ORDERS.
See http://activemq.apache.org/producer-flow-control.html for more info (blocking for: 1s)
~~~

## 132 KB 怎么会占满 256 MB {#why-132-kb-fill-256-mb}

默认存储 KahaDB 把每条消息追加到 32 MB 的 journal 文件里。只有当文件里的内容全都不再需要时，它才会删除这个文件。[一条没读的消息就能留住整个文件](https://activemq.apache.org/components/classic/documentation/why-do-kahadb-log-files-remain-after-cleanup)。

这 12 条死信分散在整个测试过程中，所以几乎每个文件里都至少有一条。队列大小加起来只有 132 KB，存储却满了。

离线几周的 durable subscriber，或者没人读的队列，也会造成同样的结果。

达到上限后，[生产者流控](https://activemq.apache.org/components/classic/documentation/producer-flow-control)会让生产者停下。默认情况下，发送操作只是一直等待，不报错，所以应用看起来像卡死了，日志里却什么都没有。

## 怎样恢复 {#clear-it}

1. 先读死信，把需要的留下来。属性 `dlqDeliveryFailureCause` 写明了每条消息失败的原因。
2. 把它们移走，或者删除。
3. 等待下一次清理，每 30 秒执行一次。

测试中，读走这 12 条消息后不到 45 秒，存储使用率就降到 26%，向 `ORDERS` 发送一条消息只用了 20 毫秒。有一个旧文件没有删除，因为 `ORDERS` 里唯一的那条消息还在里面。

恢复之后要留意重复消息。有一次发送在客户端已经超时，但空间释放后 broker 还是接收了它。

## 怎样预防 {#prevent-it}

**给每个队列单独的死信队列。** 这样能看出是谁的消息在失败。下面的配置会创建 `ActiveMQ.DLQ.Queue.INVOICES`：

~~~xml
<policyEntry queue=">">
  <deadLetterStrategy>
    <individualDeadLetterStrategy useQueueForQueueMessages="true"/>
  </deadLetterStrategy>
</policyEntry>
~~~

**让发送报错，而不是一直卡住。** 这样配置后，客户端等三秒就会收到异常：

~~~xml
<systemUsage>
  <systemUsage sendFailIfNoSpaceAfterTimeout="3000">
    ...
  </systemUsage>
</systemUsage>
~~~

**把消费慢的队列放进单独的存储。** [Multi KahaDB](https://activemq.apache.org/components/classic/documentation/kahadb) 可以给指定的目的地分配自己的 journal，5.15 起还能单独设置上限，这样一个没人管的队列就不会留住所有人的文件。

**定期查看死信。** 默认情况下它们永不过期。

## 仪表盘上该有哪些数字 {#the-numbers-a-dashboard-needs}

- **存储、内存和临时存储的使用率。** 其中存储使用率无法从任何队列的大小看出来。
- **最近新到的死信。** 总数 12 很容易被忽略，“昨天以来新增”就不会。
- **离线的 durable subscriber**，以及有多少消息在等它们。
- **共享存储的一对 broker 中谁在提供服务。** 要两个都问，因为配置只说明你原本想让谁来。

前三个使用率可以通过 broker 上的 Jolokia 读取：

~~~bash
curl -s -u admin:admin -H 'Origin: http://localhost:8161' \
  -H 'Content-Type: application/json' http://localhost:8161/api/jolokia/ -d '{
    "type": "read",
    "mbean": "org.apache.activemq:type=Broker,brokerName=localhost",
    "attribute": ["StorePercentUsage", "MemoryPercentUsage", "TempPercentUsage"]
  }'
~~~

需要 `Origin` header，是因为 6.4.0 自带的配置会拒绝没有合法来源的请求。这份配置也只允许读取。

## 在 Rahdar 中看到的同样迹象 {#the-same-signs-in-rahdar}

[Rahdar](https://github.com/sudoitir/rahdar) 是我们开发的开源控制台，支持 ActiveMQ Classic、Artemis、Kafka 和 RabbitMQ。这次测试没有把它接到这个 broker 上。按照它的规则，会显示这些内容：

- **Store near limit**：存储使用率超过 80% 并持续 5 分钟时发出警告，内存和临时存储也各有一条规则。不报告上限的节点会标为不可用，而不是健康。以我们测试的速度，从 80% 到写满不到一分钟，这条警告会来得太晚。同样的速度写满 100 GB 则要大半天。
- **New dead letters**：过去 24 小时内只要有消息进入死信队列，不管多少，都会出现在 [Dashboard](/zh/guide/dashboard) 上。
- **Dead letters** 列出 `ActiveMQ.DLQ` 和单独的 `ActiveMQ.DLQ.Queue.*` 队列。在那里可以读取消息，也可以在预览之后移动或删除。使用其他前缀的队列不会被识别为死信队列。
- **Split-brain**：一对 broker 同时提供服务时触发。

![一个 Artemis 集群的概览，其中一个节点宕机：至少有 79,896 条消息在等待，读取自 6 个节点中的 5 个；每个 live 节点的积压、没有应答的备用节点，以及三个需要处理的队列。](/blog/2026-12-activemq-classic-dashboard/overview-light.webp)

图中是一个 Artemis 集群，Classic 集群打开的是同样的页面。

Rahdar 支持 Classic 5.18 及以上版本，要求每个节点都开放 Jolokia，自己还需要 PostgreSQL。如果只有一个 broker，偶尔看一眼，ActiveMQ 自带的 web 控制台就够了。哪些功能可用、哪些不可用，见 [ActiveMQ Classic 指南](/zh/guide/activemq)；怎样[把队列迁到 Artemis](/zh/guide/message-transfer) 也有说明。

其他 broker 如何处理反复失败的消息，见[死信队列有什么不同](/zh/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis)。
