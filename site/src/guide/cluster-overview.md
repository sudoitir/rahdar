---
title: Cluster Overview
seoTitle: "Cluster Overview: health, attention and key figures | Rahdar"
description: "The page every cluster opens on: its health, what needs attention first, key figures that say if they are exact, recent activity and nodes, on every system."
---

# Cluster Overview

![The Overview of an Artemis cluster with one node down: the cluster's verdict and its open items as two markers, the alerts and setup-review findings that need attention, key figures read from 5 of 7 nodes and marked as floors, and the system's own figures.](/img/readme/overview-light.webp)

A cluster opens on its **Overview**, the first entry of **Observe**. It reads the same on Artemis, Kafka, RabbitMQ and
ActiveMQ Classic, and answers five questions from top to bottom: is it all right, what needs me first, how much is
moving, what just happened, and which node.

You reach it from the cluster's address, from the context switcher when the cluster has no last place, from search, or
with **g** then **g** from any view of the cluster. Opening it sends no request of its own to a broker beyond the
shared topology read, and it refreshes every 15 seconds while the tab is visible. The header says when the figures were
read ("as of 12:04").

## The sections

| Section | What it tells you |
|---|---|
| **Health** | One verdict (Healthy, Degraded, Critical, Unreachable, Not contacted yet or Unknown), how many nodes answered, since when it has been this way, and the reasons in words. At most one action, such as **Open Topology** or the connection settings when a credential was rejected. |
| **Needs attention** | The most severe things first, up to 20: firing alerts, setup review findings, stalled subscriptions and the system's own problems such as offline partitions. Each row has its severity, its source, the words, since when, and **Open**. |
| **Key figures** | A shared row (nodes answered, messages waiting, in flight, consumers, messages added per second with the last hour beside it, dead letters, firing alerts), then a row for the system, such as Kafka's topics and partitions. A figure's name links to the view behind it. |
| **Recent activity** | Console changes, alert firings and resolutions, and broker events, newest first, with who did it and whether it succeeded, failed or partly succeeded. Links lead to the full lists in Audit, Events and Alerts. |
| **Nodes** | Each node's name, role, state and version, and whether it answered. A name opens that node in Topology. |

## How a figure says how sure it is

A figure is never 0 just because it could not be read. Each one says which of these it is:

| It reads | It means |
|---|---|
| **12,400** | Exact: read from the cluster. |
| **at least 12,400** | An estimate, with the reason under it: for example only some subscriptions reported. |
| **Not reported** | The system does not expose it, with the reason: for example RabbitMQ does not report messages in flight. |
| **Withheld** | You may not see it, and the permission it needs is named: for example **Needs alert:read on this cluster**. |
| **Unavailable** | It could not be read now, with the reason: for example no node has answered yet. |

## Partial and withheld sections

Every source is read with its own time limit, so one slow source never holds the page. A section that is short says
so where you read it, in one sentence: "Alerts did not answer within 1.5 s." When the attention list is empty but a
source is missing, it says "Nothing reported needs attention, but this list is incomplete." instead of "Nothing needs
attention." A source you may not read is named in the same way ("Not shown: Alerts need alert:read on this cluster")
and is never counted as zero. A feature the cluster does not have, such as setup review on Kafka, is simply absent.

When no node answers, Health says **Unreachable** with when one last did, and every figure reads **Unavailable**; the
attention list still shows alerts and findings Rahdar already holds. A cluster Rahdar has not reached since it was
registered reads **Not contacted yet** and points to the connection settings.

## How it relates to Topology, Metrics and Setup review

The Overview summarises; the other three are where you work.

- **Topology** shows where things are: the diagram, the panel and the table. It uses the same Health card, key figures
  and attention list, so a verdict reads the same on both. When a cluster is degraded, **Open Topology** leads there.
- **Metrics** shows how figures move over a range. Its current values use the same figure band, with the same words
  for a figure that is not reported.
- **Setup review** (Artemis) keeps its findings, acceptances and the `broker.xml` fixes. Its top is the same Health
  card, titled **Review**, with the open counts. The Overview shows its findings in **Needs attention** and links to it.

The degraded and split-brain notices in the cluster header are not repeated on the Overview or Topology, because the
Health card says the same; they stay on every other view of the cluster.

The design is recorded in
[ADR-0272](/reference/adr/0272-a-cluster-opens-on-one-overview-assembled-from-neutral-sources).
