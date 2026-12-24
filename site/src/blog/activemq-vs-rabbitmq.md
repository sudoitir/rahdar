---
title: "ActiveMQ vs RabbitMQ: Classic and Artemis, tested"
description: "ActiveMQ vs RabbitMQ, with Classic and Artemis apart: one poison message on each broker, how often it is retried, where it ends up, and which one to choose."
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

# ActiveMQ vs RabbitMQ, with Classic and Artemis kept apart {#activemq-vs-rabbitmq}

Choose Artemis if your applications use JMS or need several protocols on one broker. Choose RabbitMQ if you want flexible routing, clients in many languages and queues replicated across nodes. Keep ActiveMQ Classic where it already works, but I would not start something new on it. "ActiveMQ" can mean either of two brokers with separate code, and they differ from each other as much as from RabbitMQ.

One difference is missing from most comparisons: what happens to a message your consumer can never process. I gave all three the same one. With default settings it was delivered 7 times, 10 times, 21 times or without end, and in one case it was then deleted.

I ran this on 24 December 2026 with single brokers from the images `apache/activemq:6.4.0`, `apache/artemis:2.57.0` and `rabbitmq:4.4.0-management`.

## The same poison message on each broker {#the-same-poison-message}

The message is an order whose amount is the word "twelve". On both ActiveMQ brokers the consumer was this JMS loop, and only the client library changed:

```java
Session session = connection.createSession(true, Session.SESSION_TRANSACTED);
MessageConsumer consumer = session.createConsumer(session.createQueue("orders"));
while (consumer.receive(8000) != null) {
    session.rollback();
}
```

On RabbitMQ it was the Java client, which gave the message back with `basic.reject` or `basic.nack` and `requeue=true`.

![Deliveries of one failing message. ActiveMQ Classic: 7 with an OpenWire client, then ActiveMQ.DLQ; 170 in 10 seconds with an AMQP 1.0 client and still going. Artemis: 10 with either client, then DLQ. RabbitMQ: 21 on a quorum queue with basic.reject, then dropped; 1,978 in 20 seconds with basic.nack and 4,264 in 10 seconds on a classic queue, both still going](/blog/activemq-vs-rabbitmq/same-poison-message.webp)

The endless rows are runs I stopped, so read those numbers as "no limit", not as speed.

The pause between attempts matters as much as the count. The Classic client waits one second, so its seven attempts took about six seconds. Artemis and RabbitMQ do not wait by default. Artemis used up its ten attempts in about 0.3 seconds and the quorum queue its 21 in about 0.2. A database that is away for five seconds is enough to turn good messages into dead letters there.

## Who counts the attempts {#who-counts}

**In ActiveMQ Classic, the client does.** The [redelivery policy](https://activemq.apache.org/components/classic/documentation/message-redelivery-and-dlq-handling) lives in the OpenWire client: six redeliveries, then it tells the broker that the message is poison. With `maximumRedeliveries=-1` in the client URL, the same loop reached 2,639 deliveries in ten seconds and the broker did not step in. An AMQP 1.0 client has no such policy by default, which is the row with 170. In Qpid JMS, `jms.redeliveryPolicy.maxRedeliveries=6` on the connection URL brought it back to seven and the message went to `ActiveMQ.DLQ`.

**In Artemis, the broker does.** `max-delivery-attempts` is 10 by default, and the Core and AMQP clients got the same result.

**In RabbitMQ, it depends on the queue type.** A quorum queue has a delivery limit of 20. A classic queue has none: it marks the message as redelivered and gives it out again.

## basic.nack no longer counts on quorum queues {#nack-does-not-count}

If you upgraded RabbitMQ to 4.3 or later, check this one. These are the counters the consumer saw:

```text
basic.reject, requeue=true    delivery 21     x-acquired-count=20   x-delivery-count=20
basic.nack,   requeue=true    delivery 1000   x-acquired-count=999
```

Since 4.3, a message returned with `basic.nack` [does not count towards the delivery limit](https://www.rabbitmq.com/docs/quorum-queues#when-is-delivery-count-incremented). Before that it did. A consumer that relied on the limit and uses `basic.nack` now loops forever, with no error. The documentation says to use `basic.reject` instead.

## When the consumer crashes {#when-the-consumer-crashes}

I also killed the consumer process while it held the message, again and again:

| Broker | After repeated crashes |
| --- | --- |
| Classic, transacted session | Dead letter queue after 7 |
| Classic, `CLIENT_ACKNOWLEDGE` | Still delivered after 25, then I stopped |
| Artemis, `CLIENT_ACKNOWLEDGE` | Dead letter queue after 10 |
| RabbitMQ, quorum queue | Dropped after 21 |
| RabbitMQ, classic queue | Still there after 4, with no counter |

So on Classic a message that kills its consumer can go round for good, depending on the session mode.

## An AMQP listener that loops everywhere {#amqp-listener}

One case had no limit on any of the three. With the Qpid JMS client, I used a `MessageListener` in `AUTO_ACKNOWLEDGE` mode that throws an exception. The delivery count stayed at 1 every time. I stopped it after 6,292 deliveries on Classic, 4,367 on Artemis and 1,196 on a RabbitMQ quorum queue, in runs of 8 to 15 seconds. The behaviour fits the AMQP outcome `released`, which means "not my failure, give it to someone". The `maxRedeliveries` option did not help here on Classic.

The same listener with the brokers' own JMS clients stopped at 7 on Classic and 10 on Artemis. If you use AMQP 1.0, do not let exceptions escape from the listener. On Artemis, a transacted session with a rollback was counted correctly.

## What the dead letter tells you {#what-the-dead-letter-tells-you}

RabbitMQ keeps nothing unless you configure a dead letter exchange, so for this part I added one. Shortened:

```text
ActiveMQ Classic   original destination queue://orders (an OpenWire field)
                   dlqDeliveryFailureCause=java.lang.Throwable: Delivery[7] exceeds redelivery policy limit:
                   RedeliveryPolicy {..., maximumRedeliveries = 6, ...},
                   cause:java.lang.IllegalArgumentException: cannot parse amount: twelve

Artemis            _AMQ_ORIG_ADDRESS=orders  _AMQ_ORIG_QUEUE=orders  _AMQ_ORIG_MESSAGE_ID=117

RabbitMQ           x-death=[{reason=delivery_limit, count=1, queue=q.quorum, routing-keys=[q.quorum], time=...}]
                   x-delivery-count=21
```

Only Classic kept the exception from my listener. That works because the client reports it, and only for a listener: after a rollback the text ends in `cause:null`. Artemis says where the message came from but not why it failed. RabbitMQ gives a reason, but `delivery_limit` is the broker's reason, not yours.

Classic has a trap of its own: a non-persistent message that failed seven times was gone, with nothing in `ActiveMQ.DLQ`. That is a [documented default](https://activemq.apache.org/components/classic/documentation/message-redelivery-and-dlq-handling). Artemis moved the same message to `DLQ`.

## Settings I would change first {#settings}

**Classic:** one dead letter queue per queue instead of one for everything, non-persistent messages included, and the limit in the client URL. With both, my message went to `DLQ.orders` after three deliveries.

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

**Artemis:** a pause between attempts. With this in `broker.xml`, the fifth attempt came eight seconds after the first and then the message went to `DLQ`:

```xml
<address-setting match="orders.#">
  <dead-letter-address>DLQ</dead-letter-address>
  <max-delivery-attempts>5</max-delivery-attempts>
  <redelivery-delay>2000</redelivery-delay>
</address-setting>
```

**RabbitMQ:** a dead letter exchange on every queue that matters. The exchange and a queue bound to it have to exist first. For a pause, quorum queues have [delayed retry](https://www.rabbitmq.com/docs/quorum-queues#delayed-retry) since 4.3, which is off by default and which I did not test.

```bash
rabbitmqctl set_policy orders-dlx '^q\.' '{"dead-letter-exchange":"dlx"}' --apply-to queues
```

## Protocols, high availability and management {#protocols-ha-management}

This table is from the documentation and the default configuration files, not from a test.

| | ActiveMQ Classic | Artemis | RabbitMQ |
| --- | --- | --- | --- |
| Protocols | [OpenWire, AMQP 1.0, MQTT, STOMP](https://activemq.apache.org/components/classic/documentation/protocols); only OpenWire is open in the 6.4.0 default file | Core, AMQP 1.0, MQTT, STOMP, OpenWire, all on port 61616 | [AMQP 1.0 and 0-9-1](https://www.rabbitmq.com/docs/protocols); MQTT, STOMP and streams through plugins |
| JMS | Its own client | Its own client | A [separate JMS client](https://www.rabbitmq.com/client-libraries/jms-client) |
| High availability | [Shared file system or shared database](https://activemq.apache.org/components/classic/documentation/masterslave), one active broker | Primary and backup, with a [shared store or replication](https://artemis.apache.org/components/artemis/documentation/latest/ha.html) | Quorum queues replicated over the cluster; [classic queues are not replicated](https://www.rabbitmq.com/docs/classic-queues) |
| Management | Web console, Jolokia over HTTP | Web console, Jolokia over HTTP | Management UI, HTTP API, `rabbitmqctl` |

The unit of failover is different. In both ActiveMQ brokers a whole broker takes over from another, and in RabbitMQ each quorum queue has its own leader. What goes wrong with an Artemis pair is in [Artemis high availability and split brain](/blog/2026-12-artemis-high-availability-live-backup-split-brain).

## Which one to choose {#which-one-to-choose}

- **Artemis** for JMS applications, for several protocols on one broker, and when the retry limit should be set by whoever runs the broker.
- **RabbitMQ** when messages are routed by key or pattern to many queues, when your teams use many languages, or when a queue has to survive the loss of a node without shared storage. Use quorum queues for data you care about.
- **ActiveMQ Classic** if you already run it and it does the job.

Moving from Classic to Artemis can start without changing the client: the Classic 6.4.0 client worked against Artemis in my test. It also brought its own policy along, so the message became a dead letter after 7 deliveries, not 10.

If you need to read old messages again, look at Kafka or RabbitMQ streams instead. That is in [Kafka vs RabbitMQ vs ActiveMQ Artemis](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate).

I used one small message and single brokers. I did not measure throughput or test failover, and I ran most cases once.

## Where Rahdar stands {#where-rahdar-stands}

[Rahdar](https://github.com/sudoitir/rahdar) is an open-source console for ActiveMQ Classic, Artemis, RabbitMQ and Kafka. It shows new dead letters on both ActiveMQ brokers, and its setup review points out Artemis addresses with no dead letter address or with unlimited redelivery. It cannot replay dead letters on RabbitMQ yet; [a shovel does that](/blog/rabbitmq-replay-dead-letter-queue-shovel). Details are in the guides for [Classic](/guide/activemq), [Artemis](/guide/artemis) and [RabbitMQ](/guide/rabbitmq).

<small>Apache ActiveMQ, Apache ActiveMQ Artemis, Apache Kafka and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
