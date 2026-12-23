---
title: What Rahdar is
seoTitle: "Open-source console for Kafka, RabbitMQ and Artemis | Rahdar"
description: "Cluster-wide management and observability for Kafka, RabbitMQ, ActiveMQ Classic and Artemis: what it does, what it deliberately does not, how it treats brokers."
---

# What Rahdar is

Most broker consoles manage **one broker at a time** and know one system. That is fine until the question you
have spans nodes, clusters or systems, which it always does, because the interesting questions are "which node is
live", "where is the depth", and "where did that message go".

Rahdar is one instance across many clusters of **Apache Kafka, RabbitMQ, Apache ActiveMQ Classic and Apache ActiveMQ Artemis**: one estate,
one vocabulary, one set of totals that each say how exact they are, and screens that appear only where a system
can do the thing.

It works against your **existing** brokers. It asks for a management endpoint and an account, and nothing here
starts a broker.

## What it does

| | |
|---|---|
| **Topology** | One screen for every system: a health strip, a diagram, a panel and a table that state the same facts, and a list of what needs attention. Artemis draws live/backup pairs, replication state and shared-NodeID grouping; Kafka draws racks, the controller quorum and which brokers share replicas; RabbitMQ draws the cluster's nodes, their alarms and partitions, and the shovels and federation links to other brokers. Each node shows the load its broker reports, or **Not reported**. For Artemis, the HA role is polled from every node on every cycle — never inferred from configuration. Two live in a pair is a critical split-brain alert. |
| **Cross-node resources** | Subscriptions, destinations, consumers, channels, connections and producers across every node in one virtualised table, attributed per node, updating over SSE. |
| **Message operations** | Browse, send, move, retry, expire, delete, purge — with a dry run that answers with the affected count without acting, a server-enforced bulk cap, and per-node outcome reporting. |
| **[Message search](/guide/message-search)** | A restricted read-only SQL dialect over the messages of every cluster you may read, including the body, with an optional retention-bounded index and a live tail. |
| **Request-reply tracing** | Requests correlated to their replies across addresses and nodes, with latency and timeout statistics against expectations you declare. |
| **Metrics and alerting** | Depth, throughput and consumer series in partitioned Postgres, with charts and rules that fire on what they measure. |
| **Governance** | Authentication on every endpoint, a dynamic role/permission model scoped global → environment → cluster, API tokens, optional OIDC/SSO, and an audit event for every mutating call. |
| **[MCP server](/guide/mcp)** | The same capabilities exposed to an assistant, under the same grants and the same audit trail. |

## Four rules it is built on

These are not aspirations; they are constraints the code is held to.

**Broker-friendly by construction.** Reads are batched per node and tiered by how fast a thing
actually changes, behind a per-node rate limiter. On Artemis that is one Jolokia POST per node, never one per
queue. Rahdar must never be the reason a broker falls over.

**Safe by default.** Every destructive operation takes `?dryRun=true` and
returns the affected count without acting. Purge and delete are confirmed by
pressing and holding a button that names the action and its count. The audit event is written in
the same transaction as the command, *before* the broker call, and updated with
the outcome — so a crash mid-operation leaves a record that it was attempted.

**Never trust config for HA state.** Who is live is a question for the live
nodes, asked on every poll.

**Honest capability gating.** A screen shows only what the connected cluster can do. What it cannot do is left
out everywhere and listed in the cluster's Settings, under **Supported features**, with the reason and how to turn
it on: a release to upgrade to, a configuration snippet (on Artemis the exact `broker.xml`) or a broker plugin.
A permission you lack leaves the control visible and disabled with its reason. So does a feature the broker refuses
the connection's account: Supported features shows what to grant, and **Check again** there reads the brokers anew.
A feature that has not been established *yet* stays shown and enabled with the uncertainty
stated — an absence of evidence is not evidence of absence.

## What it deliberately is not

- **Not a broker installer or configurer.** It manages brokers you run.
- **Not a message-queue client.** Message search is `SELECT`-only and the live
  tail is a poll, never a consume; neither can mutate anything.

## Screenshots

| The Dashboard | Clusters by system |
|---|---|
| ![The Dashboard: the node artemis-b2 has not answered for 7 minutes, 61,218 messages wait in ledger.postings and grow by 143 a second, and four clusters on Artemis, Kafka, RabbitMQ and ActiveMQ Classic each show what arrives, waits and leaves.](/img/readme/dashboard-light.webp) | ![Every cluster on one line, on Artemis, Kafka, RabbitMQ and ActiveMQ Classic: what arrives, what waits on one scale, what leaves and how many nodes answer, with 5 of 6 in red. Below, the charts, the other backlogs and what happened.](/img/readme/dashboard-clusters-light.webp) |

## Next

- [Quickstart](/guide/quickstart): try it with sample brokers in one command, or install it
- [Configuration](/guide/configuration) — the environment it needs
- [Architecture](/reference/architecture) and the [decision records](/reference/adr/)
