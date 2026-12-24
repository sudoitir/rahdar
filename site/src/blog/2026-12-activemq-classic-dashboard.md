---
title: "ActiveMQ Classic dashboard: a full store with empty queues"
description: "Twelve dead letters filled an ActiveMQ Classic store and stopped every producer in our test. Which numbers show it early, how to clear it and how to prevent it."
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-activemq-classic-dashboard/overview-light.webp
tags:
  - activemq
  - dashboard
  - monitoring
  - operations
---

# ActiveMQ Classic dashboard: a full store with empty queues {#activemq-classic-dashboard-a-full-store-with-empty-queues}

Producers hang on every queue of an ActiveMQ Classic broker. The consumers are healthy, the queues are empty, and the web console shows nothing waiting except a few messages in `ActiveMQ.DLQ`. Those few messages are the cause.

We reproduced this on ActiveMQ Classic 6.4.0. It is a test and not a customer's outage, and to get there in minutes we lowered the store limit from the 100 GB of the default configuration to 256 MB. The rest of the storage configuration was the default.

## What happened in the test {#what-happened-in-the-test}

One producer sent persistent messages of 10 KB to `INVOICES`, and one consumer read them. One message in 2,000 always failed, so after six redeliveries it went to `ActiveMQ.DLQ`. After 170 seconds the sends stopped.

| When the sends stopped | Value |
| --- | --- |
| Messages sent to and read from `INVOICES` | 24,014 and 24,014 |
| Waiting in `INVOICES` | 0 |
| Waiting in `ActiveMQ.DLQ` | 12 messages, 132 KB |
| Store used | 101% of 256 MB |
| Memory used | 0% |

An unrelated queue, `ORDERS`, could not be sent to either. The broker's log says why it blocks, but it names the queue that is blocked and not the one that fills the store:

~~~text
WARN | Usage(default:store:queue://ORDERS:store) percentUsage=0%, usage=268443237, limit=268435456, ...
Persistent store is Full, 100% of 268435456. Stopping producer (ID:...) to prevent flooding queue://ORDERS.
See http://activemq.apache.org/producer-flow-control.html for more info (blocking for: 1s)
~~~

## Why 132 KB fill 256 MB {#why-132-kb-fill-256-mb}

KahaDB, the default store, appends every message to journal files of 32 MB. It deletes a file only when nothing in it is needed any more. [One unread message keeps the whole file](https://activemq.apache.org/components/classic/documentation/why-do-kahadb-log-files-remain-after-cleanup).

The 12 dead letters were spread over the run, so nearly every file held at least one of them. The queue sizes add up to 132 KB, and the store was full.

A durable subscriber that has been offline for weeks does the same, and so does a queue that nobody reads.

When the limit is reached, [producer flow control](https://activemq.apache.org/components/classic/documentation/producer-flow-control) stops the producer. By default the send waits without an error, so the application looks frozen and logs nothing.

## Clear it {#clear-it}

1. Read the dead letters first, and keep what you need. The property `dlqDeliveryFailureCause` says why each one failed.
2. Move them, or delete them.
3. Wait for the next clean-up. It runs every 30 seconds.

In the test the store was at 26% within 45 seconds of reading the 12 messages, and a send to `ORDERS` took 20 ms. One old file stayed, because the only message in `ORDERS` was still in it.

Expect duplicates afterwards. One send that had timed out in the client was accepted by the broker once there was room.

## Prevent it {#prevent-it}

**Give each queue its own dead letter queue.** Then you see whose messages fail. This creates `ActiveMQ.DLQ.Queue.INVOICES`:

~~~xml
<policyEntry queue=">">
  <deadLetterStrategy>
    <individualDeadLetterStrategy useQueueForQueueMessages="true"/>
  </deadLetterStrategy>
</policyEntry>
~~~

**Let a send fail instead of hanging.** With this, the client gets an exception after three seconds:

~~~xml
<systemUsage>
  <systemUsage sendFailIfNoSpaceAfterTimeout="3000">
    ...
  </systemUsage>
</systemUsage>
~~~

**Keep slow queues in their own store.** [Multi KahaDB](https://activemq.apache.org/components/classic/documentation/kahadb) gives chosen destinations a journal of their own, and since 5.15 a limit of their own, so one neglected queue does not hold everybody's files.

**Read dead letters regularly.** By default they never expire.

## The numbers a dashboard needs {#the-numbers-a-dashboard-needs}

- **Store, memory and temp store used, in percent.** The store is the one that no queue size explains.
- **Dead letters that arrived recently.** Twelve messages are easy to overlook as a total. "New since yesterday" is not.
- **Offline durable subscribers** and what waits for them.
- **Which node serves**, in a shared-store pair. Ask both brokers, because the configuration only says which one you meant.

You can read the first three from Jolokia on the broker:

~~~bash
curl -s -u admin:admin -H 'Origin: http://localhost:8161' \
  -H 'Content-Type: application/json' http://localhost:8161/api/jolokia/ -d '{
    "type": "read",
    "mbean": "org.apache.activemq:type=Broker,brokerName=localhost",
    "attribute": ["StorePercentUsage", "MemoryPercentUsage", "TempPercentUsage"]
  }'
~~~

The `Origin` header is needed because the configuration of 6.4.0 refuses requests without an allowed one. That configuration also permits reading only.

## The same signs in Rahdar {#the-same-signs-in-rahdar}

[Rahdar](https://github.com/sudoitir/rahdar) is the open-source console we build for ActiveMQ Classic, Artemis, Kafka and RabbitMQ. We did not run it against the broker in this test. From its rules, this is what it would show:

- **Store near limit** warns when the store has been above 80% for 5 minutes, and there is one rule each for memory and temp store. A node that reports no limit is marked as unavailable, not as healthy. At the speed of our test the store went from 80% to full in under a minute, so the warning would have come too late. A 100 GB store at the same rate takes most of a day.
- **New dead letters** appear on the [Dashboard](/guide/dashboard) when something reached the dead letter queue in the last 24 hours, however few there are.
- **Dead letters** lists `ActiveMQ.DLQ` and the individual `ActiveMQ.DLQ.Queue.*` queues. Messages can be read, moved or deleted there after a preview. A queue with another prefix is not recognised as a dead letter queue.
- **Split-brain** is raised when both brokers of a pair serve.

![The Overview of an Artemis cluster with one node down: at least 79,896 messages waiting, read from 5 of 6 nodes, the backlog of each live node, the standby that gives no answer, and the three queues that need someone.](/blog/2026-12-activemq-classic-dashboard/overview-light.webp)

The picture shows an Artemis cluster. A Classic cluster opens on the same page.

Rahdar supports Classic from 5.18, needs Jolokia on every node, and needs PostgreSQL for itself. For one broker that you look at now and then, the web console that comes with ActiveMQ is enough. The [ActiveMQ Classic guide](/guide/activemq) says what works and what does not, and how to [move a queue to Artemis](/guide/message-transfer).

For what other brokers do with a message that keeps failing, see [how dead letter queues differ](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis).
