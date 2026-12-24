---
title: The Dashboard
seoTitle: "Message broker dashboard across clusters | Rahdar"
description: See what needs attention across every broker, compare clusters side by side, and find any topic, address, queue or group by name, without loading the brokers.
---

# The Dashboard

The Dashboard is the first page. It tells you which cluster to open first, whether you run one broker or twenty. It is read from what Rahdar's scrape already stored, so opening it never sends a request to a broker. It refreshes every 15 seconds while the tab is visible.

Everything on it is limited to what you may see. A cluster you have no access to is not named anywhere on the page. The totals and lists count only the subscriptions and destinations you may read.

## What it opens with

One sentence names the worst thing first: a critical cluster such as a split brain, then a node that does not answer, then a subscription. "artemis-b2 has not answered for 7 min" is exact. "for at least 7 min" means Rahdar found the node silent and did not see it begin. The name opens the place to look.

"All 4 clusters are healthy." appears only after every cluster was read and found well. What could not be read, is withheld from you or was left out is said in small words under the sentence.

## The lanes

Every row is a lane: messages arrive at its start, wait in the middle and leave at its end. The middle is a scale of powers of ten, so each step is ten times the one before it.

- The large lane is the troubled subscription that grows fastest.
- The rows under it are the others that need you: an alert fires on them, or messages wait and nobody takes them.
- **New dead letters** stand below those: something arrived in the last 24 hours in a queue that Artemis or ActiveMQ Classic sends dead letters to. At rest such a queue needs nobody, and neither does one with expired messages. Above [100,000 messages](./configuration.md#consumer-health) it is trouble again. You can [set that number for one queue](./configuration.md#consumer-health), on any system.
- **Clusters** has a lane for each cluster, with what comes in and goes out a second, what waits, and how many nodes answer. Dots in place of a rate mean that the system reports none.

In a narrow window, or at 200% zoom, a row takes two lines and keeps every figure.

## How sure a figure is

| It reads | It means |
| --- | --- |
| **12,400** | Exact. |
| **≈ 12,400** | An estimate, such as Kafka lag. |
| **≥ 12,400** | At least this many: a node that does not answer is left out. |
| **Unavailable**, **Unknown** | It could not be read. It is never written as 0. |
| **Withheld** | Your account may not read all of it. |

A figure with a dotted line under it opens its reason.

## Over time

**Messages a second** and **Messages waiting** cover the range you choose, from 15 minutes to 7 days. "3 of 4 clusters" opens the names of the clusters left out, each with its reason. The line of waiting messages ends on the current total only when both count the same clusters. A hatched stretch has no samples.

## Also waiting, and what happened

- **Also waiting** lists the largest backlogs that no lane above shows, and how each stands: growing, clearing, paused or steady, **Dead letters** or **Expired**.
- **What happened** lists alerts, silent nodes and people's changes, newest first. A change opens in its cluster's audit.

## Find across clusters

Press **⌘ K** / **Ctrl K** on any page and type at least two characters. The search covers every destination (topics, addresses, exchanges) and subscription (queues, groups) on the clusters you can see. New names appear within a minute of being created.

## The estate's Subscriptions

The table of every subscription across clusters is now its own page: **Subscriptions**, under Messaging in the estate sidebar. Its filter, cluster, sort and page are kept in its address, `/subscriptions?q=…`.

## The Catalog

**Catalog**, under Messaging, lists every topic, queue, exchange and group you may read, with what each is for, its tags and the team that owns it. Narrow it by text, owner, tag or cluster. **No owner** under Owner finds what no team is responsible for.

Open a name and choose **Describe** to write what it is for, add a link and tag it. That needs `destination:update` or `subscription:update` on it, and it is audited. Rahdar keeps the description, so the broker is not changed. The owner is the team whose [name pattern](./teams-and-permissions.md) covers it.

A description belongs to the name on that cluster. It stays when the topic or queue is deleted, and is there again when one of the same name is created.

## For the API and the assistant

`GET /api/v1/estate/overview` returns the whole page in one bounded response. `GET /api/v1/estate/find?q=…` is the search, and `GET /api/v1/estate/catalog` the Catalog. The assistant reads the same overview through the `estate_overview` tool. See [the API](./api.md) and [the assistant](./mcp.md).

## Related posts

- [Kafka consumer lag](/blog/2026-12-kafka-consumer-lag-is-an-estimate): what it measures, and why it carries a ≈.
- [Kafka dashboard](/blog/2026-12-kafka-dashboard): what to watch, and what Kafka cannot tell you.
- [ActiveMQ Artemis dashboard](/blog/2026-12-artemis-dashboard): live, backup and split brain.
- [ActiveMQ Classic dashboard](/blog/2026-12-activemq-classic-dashboard): how a few dead letters fill a store.
