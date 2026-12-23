---
title: Cluster Overview
seoTitle: "Cluster Overview: health, attention and key figures | Rahdar"
description: "The page every cluster opens on: its health, what needs attention first, key figures that say if they are exact, recent activity and nodes, on every system."
---

# Cluster Overview

A cluster opens on its **Overview**, the first entry of **Observe**. It reads the same on Artemis, Kafka, RabbitMQ and
ActiveMQ Classic, and answers five questions from top to bottom: is it all right, what needs me first, how much is
moving, what just happened, and which node.

You reach it from the cluster's address, from the context switcher when the cluster has no last place, from search, or
with **g** then **g** from any view of the cluster. Opening it sends no request of its own to a broker beyond the
shared topology read, and it refreshes every 15 seconds while the tab is visible. While
everything is well the first line says when the figures were read.

## The page

| Part | What it tells you |
|---|---|
| **The first line** | The worst thing now and for how long, such as "artemis-b2 has not answered for 7 min", and what the node is to its pair. "eu-west-artemis is healthy." appears only when everything was read and found well. Under it, in small words, is what could not be read or is withheld, and why. |
| **The cluster's lane** | What comes in a second, what waits and what goes out, on a scale of powers of ten. The part in colour is the subscription in trouble with the most waiting. |
| **The nodes** | A lane for each serving node on the same scale, with its standby under its name. The pointer brings up what a node holds, by subscription. A name opens the node in Topology. |
| **What else needs you** | Beside the lane: other silent nodes, firing alerts, stalled subscriptions, new dead letters, setup review findings and the system's own problems. |
| **Also waiting** | The largest backlogs, each with its lane and its state, such as **Clears in 55 min** or **Paused**. |
| **Messages a second** | The last hour. A system that reports no rates has **Messages waiting** here. |
| **What happened** | Alerts, broker events and console changes, newest first, with who did it and whether it failed. Links lead to Audit, Events and Alerts. |

## How a figure says how sure it is

A figure is never 0 just because it could not be read.

| It reads | It means |
|---|---|
| **12,400** | Exact. |
| **≈ 12,400** | An estimate, such as Kafka lag. |
| **≥ 12,400** | At least this many: a node did not answer, or a subscription reports no backlog. Rates carry the same sign. |
| **Not reported** | The system does not expose it. RabbitMQ, for example, reports no messages in flight. |
| **Withheld** | You may not see it. |
| **Unavailable** | It could not be read now. |

## Partial and withheld parts

Every source has its own time limit, so a slow one never holds the page. What is missing is said under the first line, in
one sentence each: "Alerts did not answer within 1.5 s.", "Not shown: Alerts need alert:read on this cluster." While
a source of what needs attention is missing, the page does not call the cluster healthy. A feature the cluster does not
have, such as setup review on RabbitMQ, is absent.

When no node answers, the first line says so and every figure reads **Unavailable**. A cluster Rahdar has not reached
since it was registered "has not been read yet", and the line opens its connection settings.

## How it relates to Topology, Metrics and Setup review

The Overview summarises; the other three are where you work.

- **Topology** shows where things are: the diagram, the panel and the table. The name of a
  node on the Overview opens it there.
- **Metrics** shows how figures move over a range.
- **Setup review** (Artemis and Kafka) keeps its findings, acceptances and fixes. The
  Overview lists its open findings and links to it.

The degraded and split-brain notices in the cluster header are not repeated on the Overview or Topology, because the
page itself says the same; they stay on every other view of the cluster.

The design is recorded in
[ADR-0272](/reference/adr/0272-a-cluster-opens-on-one-overview-assembled-from-neutral-sources).
