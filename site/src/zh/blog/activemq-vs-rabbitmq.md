---
title: "ActiveMQ 与 RabbitMQ 对比：Classic 和 Artemis 分开实测"
description: "ActiveMQ 与 RabbitMQ 怎么选？把 Classic 和 Artemis 分开，用同一条毒消息实测三个 broker 的重试次数、死信去向和默认配置，并给出选型建议。"
date: 2027-01-12
author: Mahdi Amirabdollahi
tags:
  - activemq
  - artemis
  - rabbitmq
  - dead-letter-queue
  - comparison
image: /blog/activemq-vs-rabbitmq/same-poison-message.webp
---

# ActiveMQ 与 RabbitMQ 对比：Classic 和 Artemis 分开看 {#activemq-vs-rabbitmq}

应用使用 JMS，或者需要一个 broker 支持多种协议，选 Artemis。需要灵活的路由、多语言客户端，以及在节点间复制的队列，选 RabbitMQ。ActiveMQ Classic 如果已经在用而且够用，可以继续用，但新项目我不会选它。“ActiveMQ”可能指两个代码完全独立的 broker，它们彼此的差别不比和 RabbitMQ 的差别小。

有一个区别，大多数对比文章都没有提到：消费者永远处理不了的消息，最后会怎样。我给三个 broker 发了同一条这样的消息。在默认配置下，它分别被投递了 7 次、10 次、21 次，或者没完没了；其中一种情况下，消息最后被直接删除。

测试时间是 2026 年 12 月 24 日，都是单个 broker，镜像为 `apache/activemq:6.4.0`、`apache/artemis:2.57.0` 和 `rabbitmq:4.4.0-management`。

## 同一条毒消息，三个 broker {#the-same-poison-message}

这条消息是一个订单，金额写成了单词“twelve”。在两个 ActiveMQ broker 上，消费者都是下面这个 JMS 循环，只换了客户端库：

```java
Session session = connection.createSession(true, Session.SESSION_TRANSACTED);
MessageConsumer consumer = session.createConsumer(session.createQueue("orders"));
while (consumer.receive(8000) != null) {
    session.rollback();
}
```

在 RabbitMQ 上用的是 Java 客户端，通过 `basic.reject` 或 `basic.nack` 加 `requeue=true` 把消息退回。

![同一条失败消息的投递次数。ActiveMQ Classic：OpenWire 客户端 7 次后进入 ActiveMQ.DLQ；AMQP 1.0 客户端 10 秒内 170 次，仍在继续。Artemis：两种客户端都是 10 次后进入 DLQ。RabbitMQ：quorum 队列用 basic.reject 时 21 次后被丢弃；用 basic.nack 时 20 秒内 1,978 次，classic 队列 10 秒内 4,264 次，都仍在继续](/blog/activemq-vs-rabbitmq/same-poison-message.webp)

没有尽头的那几行是我手动停止的，这些数字只说明“没有上限”，不代表速度。

两次尝试之间的间隔和次数一样重要。Classic 客户端每次等一秒，七次大约用了六秒。Artemis 和 RabbitMQ 默认不等待：Artemis 的十次大约 0.3 秒就用完了，quorum 队列的 21 次大约 0.2 秒。数据库只要中断五秒，正常的消息在这两个 broker 上就会变成死信。

## 由谁来计数 {#who-counts}

**ActiveMQ Classic 由客户端计数。** [重投策略](https://activemq.apache.org/components/classic/documentation/message-redelivery-and-dlq-handling)在 OpenWire 客户端里：重投六次之后，客户端告诉 broker 这是一条毒消息。我在客户端 URL 里设置 `maximumRedeliveries=-1`，同样的循环十秒内投递了 2,639 次，broker 没有干预。AMQP 1.0 客户端默认没有这个策略，图中 170 次的那一行就是这样来的。在 Qpid JMS 的连接 URL 上加 `jms.redeliveryPolicy.maxRedeliveries=6` 之后，次数回到七次，消息进入 `ActiveMQ.DLQ`。

**Artemis 由 broker 计数。** `max-delivery-attempts` 默认是 10，Core 和 AMQP 客户端的结果相同。

**RabbitMQ 取决于队列类型。** quorum 队列的投递上限是 20。classic 队列没有上限，只把消息标记为重投，然后再发出去。

## quorum 队列上的 basic.nack 不再计数 {#nack-does-not-count}

如果你已经把 RabbitMQ 升级到 4.3 或更高版本，请检查这一点。下面是消费者看到的计数器：

```text
basic.reject, requeue=true    delivery 21     x-acquired-count=20   x-delivery-count=20
basic.nack,   requeue=true    delivery 1000   x-acquired-count=999
```

从 4.3 开始，用 `basic.nack` 退回的消息[不计入投递上限](https://www.rabbitmq.com/docs/quorum-queues#when-is-delivery-count-incremented)，之前是计入的。如果消费者依赖这个上限，又使用 `basic.nack`，现在就会无限循环，而且没有任何报错。官方文档建议改用 `basic.reject`。

## 消费者崩溃时 {#when-the-consumer-crashes}

我还在消费者持有消息时反复杀掉它的进程：

| Broker | 反复崩溃之后 |
| --- | --- |
| Classic，事务会话 | 7 次后进入死信队列 |
| Classic，`CLIENT_ACKNOWLEDGE` | 25 次后仍在投递，我停止了测试 |
| Artemis，`CLIENT_ACKNOWLEDGE` | 10 次后进入死信队列 |
| RabbitMQ，quorum 队列 | 21 次后被丢弃 |
| RabbitMQ，classic 队列 | 4 次后仍在，没有计数器 |

也就是说，在 Classic 上，一条会让消费者崩溃的消息可能一直循环下去，这取决于会话模式。

## 在哪里都会循环的 AMQP 监听器 {#amqp-listener}

有一种情况在三个 broker 上都没有上限。我用 Qpid JMS 客户端，在 `AUTO_ACKNOWLEDGE` 模式下注册了一个会抛出异常的 `MessageListener`。每次的投递计数都停在 1。运行 8 到 15 秒后我停止了它：Classic 上投递了 6,292 次，Artemis 上 4,367 次，RabbitMQ 的 quorum 队列上 1,196 次。这个表现符合 AMQP 的 `released` 结果，意思是“不是我处理失败，请交给别人”。在 Classic 上，`maxRedeliveries` 选项对它不起作用。

同样的监听器换成 broker 自己的 JMS 客户端，在 Classic 上 7 次后停止，在 Artemis 上 10 次后停止。如果使用 AMQP 1.0，不要让异常从监听器里抛出去。在 Artemis 上，使用事务会话并回滚，计数是正确的。

## 死信里有什么信息 {#what-the-dead-letter-tells-you}

RabbitMQ 不配置死信交换机就什么都不会留下，所以这一部分我加了一个。输出有删减：

```text
ActiveMQ Classic   original destination queue://orders (an OpenWire field)
                   dlqDeliveryFailureCause=java.lang.Throwable: Delivery[7] exceeds redelivery policy limit:
                   RedeliveryPolicy {..., maximumRedeliveries = 6, ...},
                   cause:java.lang.IllegalArgumentException: cannot parse amount: twelve

Artemis            _AMQ_ORIG_ADDRESS=orders  _AMQ_ORIG_QUEUE=orders  _AMQ_ORIG_MESSAGE_ID=117

RabbitMQ           x-death=[{reason=delivery_limit, count=1, queue=q.quorum, routing-keys=[q.quorum], time=...}]
                   x-delivery-count=21
```

只有 Classic 保留了监听器抛出的异常。这是客户端报告的，而且仅限监听器：回滚之后，这段文字的结尾是 `cause:null`。Artemis 会说明消息从哪里来，但不说明为什么失败。RabbitMQ 给出了原因，不过 `delivery_limit` 是 broker 的原因，不是你的程序的原因。

Classic 还有一个陷阱：一条非持久化消息失败七次之后就没有了，`ActiveMQ.DLQ` 里什么也没有。这是[文档中写明的默认行为](https://activemq.apache.org/components/classic/documentation/message-redelivery-and-dlq-handling)。同样的消息，Artemis 把它移到了 `DLQ`。

## 我会先改的配置 {#settings}

**Classic：** 每个队列使用自己的死信队列，而不是所有队列共用一个；非持久化消息也要保留；并在客户端 URL 里设置上限。两处都改之后，我的消息投递三次就进入了 `DLQ.orders`。

```xml
<policyEntry queue=">">
  <deadLetterStrategy>
    <individualDeadLetterStrategy queuePrefix="DLQ." processNonPersistent="true"/>
  </deadLetterStrategy>
</policyEntry>
```

```text
tcp://localhost:61616?jms.redeliveryPolicy.maximumRedeliveries=2
```

**Artemis：** 在两次尝试之间加上间隔。在 `broker.xml` 里加上这段之后，第五次尝试在第一次之后八秒，然后消息进入 `DLQ`：

```xml
<address-setting match="orders.#">
  <dead-letter-address>DLQ</dead-letter-address>
  <max-delivery-attempts>5</max-delivery-attempts>
  <redelivery-delay>2000</redelivery-delay>
</address-setting>
```

**RabbitMQ：** 给每个重要的队列配置死信交换机。交换机和绑定到它的队列必须先建好。如果需要间隔，quorum 队列从 4.3 起支持[延迟重试](https://www.rabbitmq.com/docs/quorum-queues#delayed-retry)，默认关闭，我没有测试。

```bash
rabbitmqctl set_policy orders-dlx '^q\.' '{"dead-letter-exchange":"dlx"}' --apply-to queues
```

## 协议、高可用与管理 {#protocols-ha-management}

这张表来自官方文档和默认配置文件，不是测试结果。

| | ActiveMQ Classic | Artemis | RabbitMQ |
| --- | --- | --- | --- |
| 协议 | [OpenWire、AMQP 1.0、MQTT、STOMP](https://activemq.apache.org/components/classic/documentation/protocols)；6.4.0 的默认配置只开放 OpenWire | Core、AMQP 1.0、MQTT、STOMP、OpenWire，都在 61616 端口 | [AMQP 1.0 和 0-9-1](https://www.rabbitmq.com/docs/protocols)；MQTT、STOMP 和 stream 通过插件支持 |
| JMS | 自带客户端 | 自带客户端 | [单独的 JMS 客户端](https://www.rabbitmq.com/client-libraries/jms-client) |
| 高可用 | [共享文件系统或共享数据库](https://activemq.apache.org/components/classic/documentation/masterslave)，只有一个活动 broker | 主备，使用[共享存储或复制](https://artemis.apache.org/components/artemis/documentation/latest/ha.html) | quorum 队列在集群内复制；[classic 队列不复制](https://www.rabbitmq.com/docs/classic-queues) |
| 管理 | Web 控制台、基于 HTTP 的 Jolokia | Web 控制台、基于 HTTP 的 Jolokia | 管理界面、HTTP API、`rabbitmqctl` |

故障切换的单位也不同。两个 ActiveMQ broker 都是由另一个 broker 整体接管，而 RabbitMQ 的每个 quorum 队列都有自己的 leader。Artemis 主备会出什么问题，见 [Artemis 高可用与脑裂](/zh/blog/2026-12-artemis-high-availability-live-backup-split-brain)。

## 该选哪一个 {#which-one-to-choose}

- **Artemis** 适合 JMS 应用，适合一个 broker 支持多种协议，也适合由 broker 的运维人员统一决定重试上限的情况。
- **RabbitMQ** 适合按路由键或模式把消息分发到许多队列，适合团队使用多种语言，也适合在没有共享存储的情况下让队列在节点丢失后仍然可用。重要的数据请用 quorum 队列。
- **ActiveMQ Classic** 适合已经在运行并且满足需要的系统。

从 Classic 迁移到 Artemis，一开始可以不换客户端：在我的测试中，Classic 6.4.0 的客户端可以连接 Artemis 工作。不过它也带来了自己的策略，消息在 7 次投递后就成了死信，而不是 10 次。

如果需要重新读取旧消息，应该看 Kafka 或 RabbitMQ stream，见 [Kafka、RabbitMQ 与 ActiveMQ Artemis 对比](/zh/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate)。

我只用了一条小消息和单个 broker，没有测量吞吐量，也没有测试故障切换，大多数情况只运行了一次。

## Rahdar 目前的情况 {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) 是面向 ActiveMQ Classic、Artemis、RabbitMQ 和 Kafka 的开源控制台。它会显示两个 ActiveMQ broker 上新出现的死信，配置检查会指出没有死信地址或重投次数不限的 Artemis 地址。它还不能重放 RabbitMQ 的死信，这件事可以[用 shovel 完成](/zh/blog/rabbitmq-replay-dead-letter-queue-shovel)。详情见 [Classic](/zh/guide/activemq)、[Artemis](/zh/guide/artemis) 和 [RabbitMQ](/zh/guide/rabbitmq) 指南。

<small>Apache ActiveMQ、Apache ActiveMQ Artemis、Apache Kafka 和 RabbitMQ 是各自所有者的商标。Rahdar 与它们没有隶属关系，也未获其认可。</small>
