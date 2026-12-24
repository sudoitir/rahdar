---
title: "Kafka consumer lag: what it measures and why it is an estimate"
description: "How to check Kafka consumer lag, what growing, flat and skewed lag mean, and why the number is an estimate: a tested case shows a lag of 1,010 for 1,000 records."
date: 2026-12-05
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp
tags:
  - kafka
  - consumer-lag
  - openbroker
  - operations
---

# Kafka consumer lag: what it measures and why it is an estimate

Consumer lag is how far a consumer group is behind the end of a topic. For one partition it is the end offset minus the offset the group has committed. For the group it is the sum over the partitions.

It counts offsets, not messages, and that is why it is an estimate. First, how to read it.

## How to check consumer lag

~~~bash
kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --describe --group billing
~~~

~~~text
GROUP    TOPIC   PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
billing  orders  0          98              98              0
billing  orders  1          96              96              0
billing  orders  2          6               106             100
~~~

That is the output of a test on Kafka 4.4.0, with the empty client columns removed. Offset 6 is the next record `billing` will read on partition 2, and 106 is the next one a producer will write. A `-` instead of a number means that the group has no committed offset on that partition. It does not mean 0.

## Growing, flat or skewed

One reading tells you little. Take a few, a minute apart, and look at each partition.

| What you see | What it usually means | Look at |
| --- | --- | --- |
| Grows on every partition | Records arrive faster than the group handles them | Processing time for each record, slow calls to other systems, number of members |
| Grows, and committed offsets stand still | The group is stuck, or keeps rebalancing | Group state, `max.poll.interval.ms`, a record that fails every time |
| High but flat | The group keeps up, but never catches up on an old backlog | Whether the delay is acceptable; more capacity for a while |
| High on one partition | One key gets most of the records, or one member is slow | The producer's key, the member that owns the partition |
| Goes up and down regularly | Batch producers, or a long commit interval | Nothing, if it returns to near 0 |

The output above is the skewed case: a total of 100, all of it on partition 2. Another member would not help, because one member already has that partition to itself. The total alone hides this.

Members beyond the number of partitions stay idle in a consumer group. If work for one partition has to be shared, that is what [share groups](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate#does-a-kafka-share-group-make-kafka-a-queue) are for.

If the backlog is not worth processing, you can [move the group's offsets](/blog/2026-12-reset-kafka-consumer-group-offsets-safely). That skips the records for good.

## Why the number is an estimate

**Some offsets hold no record.** A transaction ends with a marker in the log, and the marker takes an offset. We wrote 1,000 records in 10 transactions to one partition. The end offset was 1,010, and a group at offset 0 had a lag of 1,010. A consumer with `read_committed` read exactly 1,000 records. Compaction leaves the same kind of gap when it removes records.

**The two offsets are read at different moments.** They come from separate requests, and a busy topic moves in between.

**The start of the log moves too.** When retention deletes records the group had not read, the group can no longer be behind by them. A plain subtraction still counts them.

For an alert or a scaling decision, none of this matters much. It matters when somebody waits for a lag of exactly 0, or reads the lag as a number of lost orders.

## A partition with no answer is not a partition with zero lag

Some partitions have no lag to add: the group never committed there, or the end offset could not be read. The easy code is `getOrDefault(partition, 0L)`, and it reports those partitions as fully caught up.

A total of 12,400 over five of six partitions is not the same fact as 12,400 over six. Whoever is on call needs to know which one it is. A blank cell, a dash and a 0 all say "look somewhere else" at three in the morning.

## How the code keeps the difference

[OpenBroker](https://github.com/sudoitir/openbroker) is the open-source Java SDK we wrote to read brokers. Its Kafka driver computes the lag of a partition in one line:

```java
long lag = at.lag().orElse(Math.max(0, last - Math.max(at.offset(), first)));
```

It takes the lag the cluster reports, if there is one. Otherwise it is the end offset `last` minus the group's position, which is never taken as earlier than the log start `first`. The result is never below 0.

A partition without an answer goes into its own map with the reason, and stays out of the sum:

```java
if (at == null) {
    unavailable.put(tp.partition(), "The group has no " + offsetsName() + " offset on this partition.");
} else if (last == null || first == null) {
    unavailable.put(tp.partition(), "The partition's end offset could not be read.");
} else {
    // ... lag computed, added to the breakdown and the total
}
```

Counts that somebody acts on, such as the number of messages a purge would delete, use [a type that cannot hide the difference](https://github.com/sudoitir/openbroker/blob/main/openbroker-api/src/main/java/io/github/sudoitir/openbroker/messaging/Count.java):

```java
/** A number that says how much it can be trusted. */
public sealed interface Count {

    record Exact(long value) implements Count {}

    /** Derived, such as a backlog computed from offset distances. Never shown as exact. */
    record Estimate(long value) implements Count {}

    /** The system cannot say, and why. An unavailable count is never zero. */
    record Unavailable(String reason) implements Count {
        public Unavailable {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
```

`Unavailable` has no `value`, so there is nothing to read as 0. The interface is sealed, so a `switch` that forgets a case does not compile. The cost is three branches where a `long` would have been one line.

## What Rahdar shows

[Rahdar](/guide/), the console we build on OpenBroker, marks a Kafka lag with `≈`. The figure opens the reason and the partitions, slowest first.

![The backlog of one consumer group on one topic, by partition: lag, committed offset and end offset, slowest partition first, with the age of the sample](/blog/2026-12-kafka-consumer-lag-is-an-estimate/subscriptions-light.webp)

Here `analytics` is 13,200 behind on `orders`, and four of its six partitions still have a committed offset of 0. A partition that could not be read says **Unavailable** with the reason, and the total says how many it leaves out.

The group's page has the same table with its state and members, which is what you need for the diagnosis above:

![A Kafka consumer group's page: type, state, members, and every partition with its lag, committed offset and end offset, the slowest first.](/blog/2026-12-kafka-consumer-lag-is-an-estimate/kafka-group-light.webp)

## The same rule on previews

A preview has the same problem: the log moves between the preview and the change. To purge a group's backlog, Rahdar moves the group to the last offset it can read. The preview once used the lag for that number, and the lag also counts records that an open transaction still holds. So the confirmation named a move the broker would not make.

Now [the preview asks the driver](https://github.com/sudoitir/rahdar/blob/main/docs/adr/0221-a-log-purge-preview-asks-the-driver.md) for each selected group. If the driver cannot say, the count is unavailable and the purge is not offered. The audit entry records what was really affected.

The [Kafka dashboard](/blog/2026-12-kafka-dashboard) post covers the other numbers to watch beside lag, and the [quickstart](/guide/quickstart) runs Rahdar with a sample cluster. The lag code is in [`Subscriptions.java`](https://github.com/sudoitir/openbroker/blob/main/openbroker-kafka/src/main/java/io/github/sudoitir/openbroker/kafka/admin/Subscriptions.java).

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
