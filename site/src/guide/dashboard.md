---
title: The Dashboard
seoTitle: "Message broker dashboard across clusters | Rahdar"
description: See what needs attention across every broker, compare clusters side by side, and find any topic, address, queue or group by name, without loading the brokers.
---

# The Dashboard

The Dashboard is the first page. It tells you which cluster to open first, whether you run one broker or twenty. It is read from what Rahdar's scrape already stored, so opening it never sends a request to a broker. It refreshes every 15 seconds while the tab is visible, and says when it was last updated.

Everything on it is limited to what you may see. A cluster you have no access to is not named anywhere on the page. The totals and lists count only the subscriptions and destinations you may read.

## Needs attention

The first list holds what needs someone now:

- **Alerts firing** on a cluster, with the count. *Open* goes to Alerts for that cluster.
- **Unreachable** clusters, where no node answers, with when they were last seen.
- **Degraded** or critical clusters that still answer, with the cause in words.
- **Approvals** waiting for you to decide. *Open* goes to the held operation.

"Nothing needs attention" appears only after every cluster was read. If a cluster could not be read, the list says which one instead.

## Totals

Seven tiles show the estate in figures:

| Tile | What it counts |
| --- | --- |
| **Clusters** | The clusters you may see, with how many are OK, Degraded, Critical, Unknown or Unreachable. |
| **Nodes reachable** | Nodes that answered, "11 of 12", and how many did not. |
| **Backlog** | Messages waiting across your subscriptions. |
| **In flight** | Messages delivered and not yet acknowledged. |
| **Consumers** | Consumers attached across the clusters. |
| **Dead letters** | Messages sitting in dead-letter destinations. |
| **Firing alerts** | Alerts firing now, and in how many clusters. It reads *Off* when alerting is turned off, and *Withheld* when you lack the `alert:read` permission. |

Each figure says whether it is **exact** or an **estimate**, and why. A total is an estimate when a cluster could not be read, or when a backlog is itself an estimate (a Kafka group with a partition that has no committed offset). An estimate is marked with ≈ and has a line under it that starts "Estimate:" with the reason. A figure that cannot be read reads *Unavailable*, never 0.

A system that does not report a figure is named under it, not counted as zero. In flight prints "Excludes N clusters whose system does not report messages in flight", and Dead letters prints "Excludes N clusters whose system keeps no default dead-letter destinations".

## Clusters

Clusters are grouped by system. Each row shows:

- health, with its cause;
- nodes reachable out of the total;
- backlog;
- messages in flight;
- consumers;
- dead letters, where the system has them;
- alerts firing;
- a one-hour sparkline of messages added.

A cluster whose last read is old keeps its figures, marked stale with their age. The sparkline leaves a gap where Rahdar has no samples. It is withheld if you may read only some of the cluster's subscriptions, because a cluster's rate cannot be split by queue.

## Top backlogs, stalled subscriptions, recent changes

The Dashboard also shows three lists:

- **Top backlogs** lists the deepest subscriptions across every cluster.
- **Stalled subscriptions** lists those whose consumers stopped taking messages, or that have messages and no consumers.
- **Recent changes** lists the latest audited operations, from the clusters whose audit you may read. Each entry opens that event in its cluster's audit.

## Find across clusters

Press **⌘ K** / **Ctrl K** on any page, or **Find across clusters** on the Dashboard, and type at least two characters. The search covers every destination (topics, addresses, exchanges) and subscription (queues, groups) on the clusters you can see. New names appear within a minute of being created.

## The estate's Subscriptions

The table of every subscription across clusters is now its own page: **Subscriptions**, under Messaging in the estate sidebar. Its filter, cluster, sort and page are kept in its address, `/subscriptions?q=…`.

## For the API and the assistant

`GET /api/v1/estate/overview` returns the whole page in one bounded response. `GET /api/v1/estate/find?q=…` is the search. The assistant reads the same overview through the `estate_overview` tool. See [the API](./api.md) and [the assistant](./mcp.md).
