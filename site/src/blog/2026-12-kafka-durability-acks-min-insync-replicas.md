---
title: "Kafka acks=all and min.insync.replicas: what protects data"
description: "acks=all alone does not protect Kafka data. See the full chain, from replication.factor to idempotence, and a checklist of values."
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - kafka
  - durability
  - replication
  - operations
image: /blog/2026-12-kafka-durability-acks-min-insync-replicas/transactions-light.webp
---

# Kafka acks=all and min.insync.replicas: what protects data

`acks=all` does not protect your data on its own. It means the leader waits for every replica that is currently in sync, and that set can shrink to the leader alone. What actually protects an acknowledged write is the chain `replication.factor=3`, `min.insync.replicas=2`, `acks=all`, `unclean.leader.election.enable=false` and an idempotent producer. Break one link and the others stop meaning what you think. This post walks the chain, shows what each failure looks like in logs and metrics, and ends with a checklist of values.

## The chain: five settings that work as one

| Setting | Where | What it controls |
| --- | --- | --- |
| `replication.factor` | topic | How many brokers hold a copy of each partition |
| `min.insync.replicas` | topic or broker | The fewest in-sync replicas (leader included) that may accept a write from an `acks=all` producer |
| `acks` | producer | How many acknowledgements the producer waits for: `0`, `1` or `all` |
| `unclean.leader.election.enable` | topic or broker | Whether an out-of-sync replica may become leader |
| `enable.idempotence` | producer | Whether retries can create duplicates or reorder records |

Replication gives you copies. `min.insync.replicas` says how many must exist before a write counts. `acks` makes the producer wait for that. Election rules decide whether a stale copy may take over. Idempotence stops the resulting retries from duplicating data.

## What acks=all really waits for

With `acks=all`, the leader acknowledges a record once every replica in the in-sync replica set (the ISR) has it. The key word is "in-sync". A follower is in the ISR while it keeps up, measured by `replica.lag.time.max.ms` (30 seconds by default). A follower that falls behind, or whose broker is down, is removed from the ISR. The leader then waits for fewer replicas.

So with a replication factor of 3 and two followers down, the ISR is just the leader. `acks=all` now waits for one replica, itself. The write is acknowledged and exists on one disk. That is the same guarantee as `acks=1`, under a name that sounds stronger.

The other values are simpler. `acks=0` does not wait at all, so a failed send is invisible. `acks=1` waits for the leader's own append, so a leader that dies before a follower fetches the record loses it. Kafka also does not fsync each write by default, so durability comes from several replicas holding the record, not from one disk flush.

## min.insync.replicas is the actual guard

`min.insync.replicas` closes the hole above. If the ISR is smaller than this value, the leader rejects writes from `acks=all` producers instead of accepting them on too few copies.

For a replication factor of 3, the usual value is 2. One broker can be down for a restart or a failure and writes continue, because two replicas remain in sync. Lose a second one and writes stop, by design. You trade availability for the promise that an acknowledged write lives on at least two brokers.

With replication factor `N` and `min.insync.replicas=M`, writes keep flowing through `N - M` broker failures, and an acknowledged write survives `M - 1` failures, provided unclean election is off. For 3 and 2, that is one failure either way. Setting `min.insync.replicas=1` with `acks=all` gives up the second property entirely. Setting it equal to the replication factor means one restarted broker blocks every write to its partitions.

Two details trip people up. The setting is only enforced for producers using `acks=all`. A producer on `acks=1` ignores it. And it can be set on the broker as a default or overridden per topic, so check the topic, not just `server.properties`.

## What each failure looks like

You rarely see "durability is broken". You see one of these.

**`NotEnoughReplicasException`.** The ISR is below `min.insync.replicas` and the leader refused the write before appending it. The producer gets the error and retries. This is the system working: it chose to reject instead of risk the record. Sustained, it means a broker is down or a follower cannot keep up.

**`NotEnoughReplicasAfterAppendException`.** The leader appended the record, then the ISR shrank before the followers confirmed it. The record may or may not survive. The producer treats it as retriable, which is exactly why you need idempotence (below): the retry can create a duplicate of a record that did survive.

**Under-replicated partitions.** A partition whose ISR is smaller than its replica list. Brokers expose it as the `UnderReplicatedPartitions` metric, and the topic describe output shows the ISR column lagging the Replicas column. It is the early warning. A few seconds during a rolling restart is normal. A number that stays above zero means redundancy is gone and you are now one failure away from refusing writes.

**A leader with ISR=1.** The partition still works for `acks=1` producers and for `acks=all` producers when `min.insync.replicas=1`. Nothing errors. Every acknowledged write sits on one disk. If you only alert on errors, you will not see this state at all.

**No leader.** If every replica in the ISR is gone, the partition is offline. What happens next depends on the election setting.

## Unclean leader election: choosing between loss and downtime

When the whole ISR is lost but an out-of-sync replica is alive, the controller has two options. Wait for an ISR member to return, or promote the stale replica.

`unclean.leader.election.enable=false` (the default for years now) waits. The partition is unavailable, and no acknowledged data is lost. Setting it to `true` promotes the stale replica. The partition comes back immediately, and every record the old leader acknowledged and the stale replica never fetched is gone. Producers got a success for them.

For data you care about, leave it `false`. Turn it on only where availability beats completeness.

## Idempotence and transactions: the retries you just enabled

Everything above makes writes fail and retry more often under stress. Retries cause two problems: a record can be written twice, or two batches can land out of order.

The **idempotent producer** fixes both. The broker tracks a producer id and a sequence number per partition and drops a batch it has already seen. You need `acks=all`, `retries` above zero and no more than 5 in-flight requests per connection. Since Kafka 3.0 the Java client enables it by default, but clients on older versions, and some non-Java clients, do not, so set `enable.idempotence=true` explicitly.

**Transactions** go one step further: atomic writes across several partitions, plus consumer offsets in the same unit. A producer sets a `transactional.id`, and consumers set `isolation.level=read_committed` to skip records of aborted or still-open transactions.

Be precise about what "exactly-once" means here. It holds inside Kafka: read from topics, process, write to topics and commit offsets in one transaction. It does not cover a side effect outside Kafka, such as a database write or an HTTP call, which can still happen twice. The transaction state lives in its own internal topic, whose durability follows `transaction.state.log.replication.factor` and `transaction.state.log.min.isr`. Brokers default those to 3 and 2, and a development cluster of one broker needs them lowered.

One operational cost to know about: an open transaction holds back `read_committed` consumers at the last stable offset. A producer that hangs mid-transaction blocks readers of those partitions until the coordinator aborts it after `transaction.timeout.ms`.

## The checklist

For a topic that must not lose acknowledged data, on a cluster of at least three brokers:

| Where | Setting | Value |
| --- | --- | --- |
| Topic | `replication.factor` | `3` |
| Topic or broker | `min.insync.replicas` | `2` |
| Topic or broker | `unclean.leader.election.enable` | `false` |
| Broker | `broker.rack` | set, so replicas spread across racks or zones |
| Broker | `offsets.topic.replication.factor` | `3` |
| Broker | `transaction.state.log.replication.factor` and `transaction.state.log.min.isr` | `3` and `2` |
| Producer | `acks` | `all` |
| Producer | `enable.idempotence` | `true` |
| Producer | `delivery.timeout.ms` | long enough to ride out a leader election (the default is 120000) |
| Consumer of transactional data | `isolation.level` | `read_committed` |
| Alerting | under-replicated partitions | page when above zero for longer than a restart takes |

Keep `min.insync.replicas` strictly below `replication.factor`, or a single restart halts writes. Check each topic: one created before you changed the broker default keeps its old value.

## Durability is a number you must watch

Look at the chain again. Every link is configuration, and every link can be silently defeated by a runtime fact: the size of the ISR. `acks=all` with `min.insync.replicas=1` and an ISR of one is `acks=1`. Nothing in your producer logs says so.

Rahdar shows this per partition on one screen: replicas in broker order, which are in sync, and which partitions are under-replicated. It is open source, and a star on [GitHub](https://github.com/sudoitir/rahdar) helps other operators find it.

## What Rahdar shows for this on a Kafka cluster

Rahdar is an open-source operations console for Kafka, RabbitMQ, ActiveMQ Classic and ActiveMQ Artemis. For Kafka it reads the cluster through the Admin API only. According to the [Kafka guide](/guide/kafka), these are the screens that map to the chain above.

**Partition placement and replication.** A topic's row has **Partitions**. The table keeps each partition's replicas in the broker's order, and the first replica is the preferred leader. Each replica shows whether it is in sync, its bytes on that broker and its offset lag as the broker reports it. **Observe → Replication** lists only the partitions that are under-replicated, have an offline replica, or are not on their preferred leader. A healthy cluster says so and shows no table.

**Topology health strip.** It states the partitions that are under-replicated and the partitions with no leader, and a broker's page shows its leaders, the replicas it holds and the replicas out of sync. A partition that needs attention is listed under **Needs attention** and links to **Observe → Replication**.

**Topic settings.** The **New topic** form asks for the partition count, the replication factor and the settings the topic kind declares, including `min.insync.replicas`. When you reassign a partition, a replication factor below the topic's `min.insync.replicas` leaves confirm disabled and names both numbers. The guide also states that Rahdar has no unclean election: it elects preferred leaders only.

**Transactions.** **Activity → Transactions** lists transactional producers with their state, timeout and the partitions a transaction holds back. One past its timeout is flagged at the top, because until the coordinator aborts it, it blocks those partitions.

![The Transactions screen of Rahdar for a Kafka cluster, listing transactional producers with their state, timeout and the partitions each open transaction holds back](/blog/2026-12-kafka-durability-acks-min-insync-replicas/transactions-light.webp)

The same screen is where **Hanging transactions** lives. It looks only when you ask, and finds an open transaction the coordinator does not know about. No timeout ends that one, so it holds back every `read_committed` consumer.

A consumer group's page shows, topic by topic, the committed offset, the end of each partition and the lag between them.

![A Kafka consumer group's page: type, state, members, and every partition with its lag, committed offset and end offset, the slowest first.](/blog/2026-12-kafka-durability-acks-min-insync-replicas/kafka-group-light.webp)

For why the lag number is labelled an estimate, see [Your Kafka consumer lag is an estimate](/blog/2026-12-kafka-consumer-lag-is-an-estimate).

Limits, stated plainly: nothing on the Replication screen writes by itself, and it does not replace broker metrics in your alerting. The supported range is on [Supported broker versions](/guide/supported-versions): Rahdar supports Kafka 2.1 and later, in KRaft and ZooKeeper mode. A cluster before 3.0 cannot list transactions, because Kafka added that in 3.0.

To try it, one compose file and a few minutes: [Quickstart](/guide/quickstart).

## FAQ

### Is acks=all enough to prevent data loss in Kafka?

No. `acks=all` waits only for the replicas currently in the ISR, which can be just the leader. Pair it with `min.insync.replicas=2`, a replication factor of 3 and `unclean.leader.election.enable=false`.

### What happens when the ISR falls below min.insync.replicas?

The leader rejects writes from `acks=all` producers with `NotEnoughReplicasException`. Reads continue. Writes resume when enough followers catch up and rejoin the ISR.

### Does the idempotent producer give exactly-once delivery?

It gives exactly-once per partition for one producer session: retries do not duplicate or reorder records. Atomic writes across partitions, with offsets committed in the same unit, need transactions and `read_committed` consumers. Neither covers side effects outside Kafka.

### Should unclean.leader.election.enable ever be true?

Only for topics where staying available matters more than keeping every record, such as telemetry that is cheap to lose. Electing an out-of-sync replica discards records the old leader acknowledged. For anything else, keep it `false`.

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
