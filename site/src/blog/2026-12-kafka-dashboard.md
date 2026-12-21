---
title: "Kafka dashboard: what to watch, and what Kafka cannot tell you"
description: "An open-source Kafka dashboard: cluster health, partitions at risk, the controller quorum, consumer lag as an estimate, and the figures Kafka does not report."
date: 2026-12-21
author: Mahdi Amirabdollahi
image: /blog/2026-12-kafka-dashboard/overview-kafka-light.webp
tags:
  - kafka
  - dashboard
  - monitoring
  - operations
---

# Kafka dashboard: what to watch, and what Kafka cannot tell you {#kafka-dashboard-what-to-watch-and-what-kafka-cannot-tell-you}

A Kafka dashboard is a list of answers to the questions someone asks when they are paged: is the cluster all right, which partitions are at risk, which consumer group is behind, and what changed just before it broke. Most of those answers come from Kafka's Admin API. A few do not come from it at all, and a dashboard that fills those gaps with a zero is worse than one that leaves them blank.

We build Rahdar, an open-source console for Kafka, RabbitMQ, ActiveMQ Classic and Artemis, so this post uses its Kafka screens as the example. The questions are the same whichever tool you use.

**TL;DR**

- Put four things at the top: a verdict on the cluster, the partitions with no leader or out of sync, whether the controller quorum has a majority, and the consumer groups that are behind or stalled.
- Mark every figure as exact, an estimate, or not reported. Consumer lag is an estimate more often than it looks.
- Read the brokers once and serve every viewer from that read, so opening the dashboard costs the cluster nothing.

## What a Kafka dashboard should answer first {#what-a-kafka-dashboard-should-answer-first}

**Is it all right?** One verdict for the cluster (healthy, degraded, critical or unreachable), how many brokers answered, and since when it has been this way. A count of brokers reached out of brokers known matters more than any throughput chart: a broker that stopped answering changes what every other number means.

**Which partitions are at risk?** Partitions with no leader cannot be written or read. Under-replicated partitions are one more failure away from that. Partitions not led by their preferred leader are a quieter signal: the load is no longer where you put it.

**Does the controller quorum have a majority?** On KRaft, the quorum leader and its voters decide whether the cluster can change at all. A dashboard should name the leader in words and say whether there is a majority.

**Which consumers are behind?** Lag per group and topic, the groups with no active members, and the ones whose lag keeps growing.

**What just changed?** Topic deletions, offset resets, configuration changes and who made them. When a cluster breaks right after a change, the change is the first suspect.

![The Overview of a healthy Kafka cluster in Rahdar: nothing needs attention, the figures Kafka does not report named with the reason, the Kafka figures, recent changes and the three brokers](/blog/2026-12-kafka-dashboard/overview-kafka-light.webp)

In Rahdar, each cluster opens on an [Overview](/guide/cluster-overview) that answers those questions from top to bottom: Health, Needs attention, Key figures, Recent activity and Nodes. Offline partitions appear under Needs attention with their severity and since when. The Kafka row of key figures adds topics and partitions to the shared ones.

## What Kafka does not report {#what-kafka-does-not-report}

Through the Admin API, Kafka reports no memory, disk or file descriptor figures for a broker. Rahdar manages Kafka through the Admin API, so its broker tiles show what the cluster itself says: leaders, replicas held, replicas out of sync and the quorum lag. Broker resource metrics belong in your metrics stack, next to the hosts.

A dashboard has to say that, not hide it. Rahdar marks each figure in one of five ways:

- **12,400**: exact, read from the cluster.
- **at least 12,400**: an estimate, with the reason under it.
- **Not reported**: the system does not expose it, with the reason.
- **Withheld**: you may not see it, and the permission it needs is named.
- **Unavailable**: it could not be read now, with the reason.

A figure is never 0 because it could not be read.

A few Kafka cases need the same honesty:

- **ZooKeeper mode.** The brokers and their links are shown, and the quorum section says the controller is kept in ZooKeeper and cannot be read. It is not counted as healthy. Rahdar never connects to ZooKeeper.
- **KRaft before 4.0.** A fenced broker is not listed before Kafka 4.0, so a broker that is absent is not read as healthy.
- **More than 2,000 topics.** One read describes at most 2,000 topics, so beyond that the counts read **at least** and the page says the read is incomplete.
- **The version.** Brokers report their version only as far as their protocol goes, so it is shown as a lower bound, such as **at least 3.5**.

## Consumer lag is an estimate {#consumer-lag-is-an-estimate}

A group's lag is the end of each partition minus the offset the group committed, summed. A partition the group never committed to has no lag to add, and the two numbers are read at different times. So Rahdar shows lag as **≈ 12 400** when it is an estimate, with the reason one click away and the partitions listed slowest first. A lag that cannot be read at all is **Unavailable**, never 0. The longer version is in [Your Kafka consumer lag is an estimate](/blog/2026-12-kafka-consumer-lag-is-an-estimate).

![A Kafka consumer group in Rahdar: lag per topic and partition, the committed offset and the end of each partition, and the members with their assigned partitions](/blog/2026-12-kafka-dashboard/kafka-group-light.webp)

## One dashboard for every cluster {#one-dashboard-for-every-cluster}

Above the clusters sits the [Dashboard](/guide/dashboard): alerts firing, unreachable and degraded clusters, totals for backlog, in-flight messages, consumers and dead letters, then each cluster's row with a one-hour sparkline of messages added. Below them are the deepest backlogs and the stalled subscriptions across every cluster.

![Rahdar's Dashboard: an Artemis cluster that needs attention shown in full with its cause, the healthy Kafka and RabbitMQ clusters compact, and below them the top backlogs and the stalled subscriptions](/blog/2026-12-kafka-dashboard/dashboard-clusters-light.webp)

The Dashboard is read from what Rahdar's scrape already stored, so opening it never sends a request to a broker, however many people have it open. The cluster Overview sends nothing beyond the shared topology read. Both refresh every 15 seconds while the tab is visible.

How large a cluster this covers is measured, not guessed. On one broker with 208 topics, 3,079 partitions and 311 consumer groups, the Kafka lists, a group on 40 topics, an offset-reset preview and a browse of 50 records all answered within half a second at the 95th percentile. The method and the raw figures are in the [Kafka guide](/guide/kafka#how-large-a-cluster-this-covers).

## Limits, honestly {#limits-honestly}

- Rahdar is a console, not a metrics store: broker resource metrics and long-term history still belong in Prometheus or whatever you use.
- It needs PostgreSQL next to it, which Kafka-only UIs such as Kafbat UI and AKHQ do not.
- It has no ksqlDB support.
- Kafka 2.1 and later, through the Admin API only. Older clusters are refused, because current Kafka clients cannot talk to them (KIP-896).

If you mainly want a light Kafka-only UI, the comparisons with [Kafbat UI](/blog/2026-12-kafka-ui-alternative-kafbat-ui-vs-rahdar) and [AKHQ](/blog/2026-12-akhq-alternative-akhq-vs-rahdar) say where each one is the better choice.

## Try it {#try-it}

Start Rahdar from the [quickstart](/guide/quickstart), choose Kafka under **Clusters → Register cluster**, and the cluster opens on its Overview. Rahdar is open source under Apache-2.0; the code is on [GitHub](https://github.com/sudoitir/rahdar).
