<div align="center">

<img src="web/public/favicon.svg" alt="" width="96" height="96">

# Rahdar

**Open-source web UI and operations console for Apache Kafka®, RabbitMQ, Apache ActiveMQ® Classic and Apache ActiveMQ® Artemis.**

Every cluster you run in one estate, lag shown as the estimate it is, a preview before
anything destructive, and an approval gate that holds people and assistants alike.

**[Try it](#try-it)** · **[Quickstart](#quickstart)** · **[Website](https://rahdar.dev/)** · **[Docs](https://rahdar.dev/guide/)**

**English** · [简体中文](README.zh.md) · [فارسی](README.fa.md)

[![CI](https://github.com/sudoitir/rahdar/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/sudoitir/rahdar/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/sudoitir/rahdar?sort=semver&label=release)](https://github.com/sudoitir/rahdar/releases)
[![Docker pulls](https://img.shields.io/docker/pulls/sudoit1/rahdar?logo=docker&label=pulls)](https://hub.docker.com/r/sudoit1/rahdar)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/sudoitir/rahdar/badge)](https://scorecard.dev/viewer/?uri=github.com/sudoitir/rahdar)
[![Licence](https://img.shields.io/badge/licence-Apache--2.0-blue)](LICENSE)
[![Ask DeepWiki](https://img.shields.io/badge/Ask-DeepWiki-blue)](https://deepwiki.com/sudoitir/rahdar)
[![Rahdar MCP server – quality and maintenance score on Glama](https://glama.ai/mcp/servers/sudoitir/rahdar/badges/score.svg)](https://glama.ai/mcp/servers/sudoitir/rahdar)

</div>

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dashboard-dark.webp"><img src="docs/img/readme/dashboard-light.webp" alt="The Dashboard: the node artemis-b2 has not answered for 7 minutes, 61,218 messages wait in ledger.postings and grow by 143 a second, and four clusters on Artemis, Kafka, RabbitMQ and ActiveMQ Classic each show what arrives, waits and leaves."></picture>

<sub>Every cluster in one estate: what is wrong first, then what waits where. The app is real, the clusters are sample data.</sub>

## Try it

One command starts Rahdar with small Kafka, RabbitMQ and Artemis brokers, already registered and with messages moving:

```bash
curl -fsSL https://rahdar.dev/try.yaml | docker compose -p rahdar-try -f - up
```

When it is ready it prints the address, the user name and the password. The first run downloads about 900 MB; after that
it takes about a minute. It needs Docker with Compose 2.23.1 or later and about 3 GB of memory, answers on your computer
only, and keeps nothing: press Ctrl+C to stop it, and `docker compose -p rahdar-try down -v` removes it.

## Let your coding agent install it

Paste this into Claude Code, Codex, Cursor or another agent that can run commands:

```text
Read and follow https://rahdar.dev/deploy/SKILL.md
```

It asks what you need (a trial, Docker or Kubernetes, a new database or yours), shows what it will do, and installs it. In
Claude Code you can also add it as a plugin: `/plugin marketplace add sudoitir/rahdar`, then `/plugin install rahdar@rahdar`.
To do it yourself, read on.

## Quickstart

To install it for your own brokers: Rahdar and its Postgres, from the published image. Your brokers stay as they are: you
register them in the UI, and nothing here starts one.

```bash
base=https://raw.githubusercontent.com/sudoitir/rahdar/main/deploy/compose
mkdir -p rahdar/compose rahdar/postgres && cd rahdar/compose   # the compose file mounts ../postgres
curl -sO "$base/compose.prod.yaml"
for f in postgresql.conf 10-pg-stat-statements.sql; do curl -s "${base%/compose}/postgres/$f" -o "../postgres/$f"; done
curl -s "$base/.env.example" | sed \
  -e "s|^SECRET_KEY=.*|SECRET_KEY=$(openssl rand -base64 32)|" \
  -e "s|^DB_PASSWORD=.*|DB_PASSWORD=$(openssl rand -hex 24)|" > .env
docker compose -f compose.prod.yaml --env-file .env up -d
docker compose -f compose.prod.yaml logs rahdar | grep -A4 'Created administrator'
```

Open <http://localhost:8080> and sign in as `admin` with the password the last line
prints. It is shown once: you choose your own at the first sign-in, and set up two-step verification, which the
admin role requires.

<details>
<summary>From a clone with <code>just</code>, or a bare container against your own Postgres</summary>

```bash
git clone https://github.com/sudoitir/rahdar && cd rahdar
just up          # two replicas behind HAProxy, pinned to the latest release (just up-single: one replica)
```

```bash
docker run -p 8080:8080 \
  -e RAHDAR_DB_URL=jdbc:postgresql://db:5432/rahdar \
  -e RAHDAR_DB_USER=rahdar \
  -e RAHDAR_DB_PASSWORD=... \
  -e RAHDAR_SECRET_KEY="$(openssl rand -base64 32)" \
  sudoit1/rahdar:latest
```

</details>

### On Kubernetes

In production, install the Helm chart: two replicas that share the work, a pod that passes the `restricted` Pod Security
Standard, and upgrades without downtime. You bring PostgreSQL 18 or later and two Secrets, which the
[Kubernetes guide](https://rahdar.dev/guide/kubernetes) shows how to make.

```bash
helm repo add rahdar https://rahdar.dev/charts
helm install rahdar rahdar/rahdar -n rahdar \
  --set database.url=jdbc:postgresql://postgres.example.com:5432/rahdar \
  --set database.existingSecret=rahdar-db \
  --set secretKey.existingSecret=rahdar-keys
```

Rahdar runs on a managed or highly available PostgreSQL (18 or later) too, in a schema of your choosing and as a role that
is not a superuser: see [Running Rahdar on an external PostgreSQL](docs/external-database.md).

Every variable, what a reverse proxy needs for the SSE stream, and how to recover a lost
first login are in the [configuration guide](https://rahdar.dev/guide/configuration).

## What it does

| | |
|---|---|
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/overview-dark.webp"><img src="docs/img/readme/overview-light.webp" alt="The Overview of an Artemis cluster with one node down: at least 79,896 messages waiting, read from 5 of 6 nodes, the backlog of each live node, the standby that gives no answer, and the three queues that need someone."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/overview-kafka-dark.webp"><img src="docs/img/readme/overview-kafka-light.webp" alt="The Overview of a Kafka cluster in the same layout: it opens with 3 topics that have one replica and what that risks, then what arrives, waits and leaves, the three brokers, and the groups without members."></picture> |
| Every cluster opens on its Overview: health, open items, key figures, recent activity and nodes. | The same layout on Kafka, RabbitMQ and ActiveMQ Classic, and what a system does not report says so. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dashboard-trends-dark.webp"><img src="docs/img/readme/dashboard-trends-light.webp" alt="The lower half of the Dashboard: messages a second and messages waiting over the last hour, both with a mark where artemis-b2 stopped answering and the gap between what arrives and what leaves filled in, over the other backlogs and what happened when."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dashboard-clusters-dark.webp"><img src="docs/img/readme/dashboard-clusters-light.webp" alt="Every cluster on one line, on Artemis, Kafka, RabbitMQ and ActiveMQ Classic: what arrives, what waits on one scale, what leaves and how many nodes answer, with 5 of 6 in red. Below, the charts, the other backlogs and what happened."></picture> |
| Throughput and backlog across every cluster, saying which clusters each covers. | Clusters by system, the ones that need attention first, then the top backlogs and stalled subscriptions. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/board-dark.webp"><img src="docs/img/readme/board-light.webp" alt="A board named Payments on call: messages waiting with a warning, in and out a second and the consumers of one queue as figures, two charts by subscription with marks where alerts started and people changed something, the largest queues and the alerts that fire."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/outlook-dark.webp"><img src="docs/img/readme/outlook-light.webp" alt="Outlook: what is lost or runs out unless somebody acts. A Kafka group whose records were deleted unread, one whose records may expire within 9 hours, two nodes whose storage fills up and when, and Rahdar's own database."></picture> |
| Boards of your own, or the ready one for each system, with alerts and changes marked. | Outlook: what is lost or runs out unless somebody acts. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/offset-reset-dark.webp"><img src="docs/img/readme/offset-reset-light.webp" alt="The reset-offsets preview: each partition's current and new offset and the records skipped, with a press-and-hold button that names the partition count."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/transactions-dark.webp"><img src="docs/img/readme/transactions-light.webp" alt="The transactions page with a hanging transaction flagged, and its abort preview naming the partitions it unblocks and that the producer is fenced."></picture> |
| What an offset reset skips or reads again, per partition, before you confirm it. | A hanging transaction, found and aborted with its reach stated first. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/dead-letters-dark.webp"><img src="docs/img/readme/dead-letters-light.webp" alt="The re-drive preview of a Kafka dead-letter topic: how many records go back to which topic, how many stay because their origin is unknown, the partition rule, and a warning to acknowledge before the press-and-hold button."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/message-search-dark.webp"><img src="docs/img/readme/message-search-light.webp" alt="Message search across every cluster: one query over everything named orders, what each cluster answered, the matches over time in a colour for each cluster, and the messages of Artemis and Kafka in one list with their text."></picture> |
| Dead letters re-driven to the topics they came from, previewed first. | One read-only query across Artemis, ActiveMQ Classic, Kafka and RabbitMQ, with each cluster's answer. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/rabbitmq-topology-dark.webp"><img src="docs/img/readme/rabbitmq-topology-light.webp" alt="The RabbitMQ topology of a three-node cluster: each node's state, memory, free disk and file descriptors, counts of nodes in alarm, nodes partitioned, shovels and federation links, and a detail panel for one node; a box names another broker by its host."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/artemis-topology-dark.webp"><img src="docs/img/readme/artemis-topology-light.webp" alt="The Artemis topology: three live and backup pairs with their replication state, one backup unreachable with the reason, and a detail panel for one node."></picture> |
| RabbitMQ topology: nodes with their load, alarms, shovels and federation links. | Artemis topology, with HA roles polled from every node. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/flow-dark.webp"><img src="docs/img/readme/flow-light.webp" alt="The Flow page of an Artemis cluster: the layers to show, and the graph from producers through destinations to the subscriptions they route to, each route labelled with its rate and each subscription without a consumer in red."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/messages-dark.webp"><img src="docs/img/readme/messages-light.webp" alt="The messages of a Kafka topic from offset 5: the groups that read it with their lag, one row for each record with its key, partition, offset and the fields of its JSON body, and beside the list the whole body of the open record."></picture> |
| Flow: from producers through destinations and routes to subscriptions and consumers. | Any topic's records from an offset, filtered with a SQL WHERE. |

Rahdar talks to brokers through [OpenBroker](https://github.com/sudoitir/openbroker), an
open-source broker SDK with a driver per system. The screens every system shares (the
estate, subscriptions and destinations, browsing, purge, the audit trail, the API and MCP)
work on each, in that system's own words, and what a cluster
cannot do is left out and listed in its settings with the reason.

| System | Supported | Guide |
| --- | --- | --- |
| Apache Kafka® | 2.1 and later, KRaft and ZooKeeper mode | [Kafka](https://rahdar.dev/guide/kafka) |
| RabbitMQ | 3.13 and later (4.x tested) | [RabbitMQ](https://rahdar.dev/guide/rabbitmq) |
| Apache ActiveMQ® Classic | 5.18 and later (6.x tested) | [ActiveMQ Classic](https://rahdar.dev/guide/activemq) |
| Apache ActiveMQ® Artemis | 2.33.0 and later | [Guide](https://rahdar.dev/guide/) |

Details and what happens outside those ranges: [supported broker versions](https://rahdar.dev/guide/supported-versions).

### Across every cluster

- **[Message search](https://rahdar.dev/guide/message-search)**: a broker cannot tell you *where order 4471
  went*. Its only server-side filter is a JMS selector, or none at all: headers only, never the body, one queue
  on one node at a time. Rahdar can, across every cluster you may read. Open it from **Message search** in the
  estate's menu, or with `g` then `w`:

  ```sql
  SELECT * FROM *
  WHERE body->>'orderId' = '4471'
  LIMIT 50
  ```

  `FROM *` reads every queue and topic of Kafka, RabbitMQ, ActiveMQ Classic and Artemis, and a name with a
  wildcard (`"orders.*"`) is matched by each system with its own wildcard rules. The dialect is read-only
  `SELECT`, checked against a fixed column catalogue, so a query cannot change anything, and a cluster column
  says where each row came from. **The cost line under the editor tells you what the query will cost before it
  runs**: on Artemis and ActiveMQ Classic a header predicate becomes a selector and costs nothing, while a body
  predicate scans. A query over the cost ceiling is refused with its estimate rather than quietly truncated.
  Every cluster reports its own outcome (complete, partial, failed, or not searched with the reason), and a failed
  one can be retried alone. Queries can be saved, and what you ran is kept in your history. Add a live tail, or
  turn on [complete capture](https://rahdar.dev/guide/message-capture) for a queue on Artemis, ActiveMQ Classic
  or RabbitMQ: a broker-bounded copy that Rahdar drains, so a message consumed between two polls can still be found.

### Apache Kafka

- **[Consumer groups](https://rahdar.dev/guide/kafka#consumer-groups)** — classic, consumer and
  share groups with their state, members and lag. Lag is an estimate and is marked as one: open it
  for every partition, slowest first, with the committed offset, the end and the sample's age.
- **[Reset offsets](https://rahdar.dev/guide/kafka#reset-offsets)** — to the earliest, the latest, a
  time or an offset, previewed per partition with what the group would skip or read again. A group
  with members is refused, naming them; the reset runs against the state it previewed, is confirmed
  by holding, waits for approval where the gate is on, and is audited with the offsets before and after,
  so it can be put back.
- **[Topic configuration](https://rahdar.dev/guide/kafka#topic-configuration)** — each setting with
  where its value comes from, changed through a review that the broker validates before anything applies.
- **[ACLs](https://rahdar.dev/guide/kafka#acls)** — listed, added and removed, with the effective access
  of each principal before and after the change.
- **[Transactions](https://rahdar.dev/guide/kafka#transactions)** — a hanging transaction that holds
  read-committed consumers back is flagged, and aborting it is previewed, held and audited.
- **[Topology](https://rahdar.dev/guide/kafka#topology)** — every broker by rack, whether Rahdar reached it
  on its advertised address, which brokers share replicas, and the KRaft controller quorum.
- **On the shared screens** — browse a topic by partition and offset or time, without joining a group;
  purge a group's unread records or truncate a topic with its reach stated, including every group that
  would lose records it has not read.

### RabbitMQ

- **[Registration](https://rahdar.dev/guide/rabbitmq#register-a-cluster)** — management URLs and optional
  AMQP endpoints with one account; the check reaches every endpoint on its own and names each node, its
  alarms and any partition.
- **[Topology](https://rahdar.dev/guide/rabbitmq#topology)** — the cluster's nodes with their load, a
  memory or disk alarm flagged because it blocks every publisher, a partition drawn between the nodes it
  splits, and the shovels and federation links to other brokers.
- **[Virtual hosts, bindings, policies and permissions](https://rahdar.dev/guide/rabbitmq#virtual-hosts)** —
  each change previewed first, confirmed by holding for the destructive ones, held for approval where the
  gate is on, and audited. A policy's preview lists the queues and exchanges it matches.
- **[Shovels and federation](https://rahdar.dev/guide/rabbitmq#shovels-and-federation)** — dynamic shovels
  and federation links with their state, addresses shown without credentials.
- **On the shared screens** — classic, quorum and stream queues with their backlog marked as an estimate
  (a stream has none); browse a stream by offset, without removing a message; publish through an exchange and
  be told when no queue received it. A resource recreated with the same configuration is not told apart,
  and the confirmation says so.

### Apache Artemis

- **Topology** — live/backup pairs and their replication state, with each node's memory, disk,
  connections and uptime. The HA role is polled from every node on every cycle and never read from
  configuration; two live nodes in one pair raise a split-brain alert.
- **[Flow](https://rahdar.dev/guide/flow)** — which
  application sends to which address, how that address routes through diverts,
  bridges and cluster hops into queues, and who consumes them, at what rate. Faults
  such as a backlog with no consumer are stated in words, and clients are sampled
  only while someone is watching.
- **Cross-node resources** — queues, addresses, consumers, sessions, connections
  and producers in one virtualised table, each row attributed to its node and kept
  current over SSE.
- **Message operations** — browse, send, move, retry, expire, delete and purge.
  Every mutating call accepts `?dryRun=true`, bulk operations are capped on the
  server, and outcomes are reported per node.
- **Request-reply tracing** — requests matched to their replies across addresses
  and nodes, with latency and timeout statistics against the expectations you declare.
- **[Broker configuration](https://rahdar.dev/guide/broker-configuration)**
  — declare the address settings, security settings, diverts, bridges and queues a
  cluster should run, and compose the routing between them on a canvas. Apply them
  canary-first, with every hazard stated before anything is written, or export them as
  a `broker.xml` fragment, and see where each node has drifted. On a first run Rahdar
  offers the cluster's current state as revision 1; nothing is adopted without your
  say, and a bridge is never adopted because the broker reports only part of one.
- **[Setup review](https://rahdar.dev/guide/setup-review)** — each
  cluster's HA, clustering, durability and message-safety configuration checked against
  known mistakes: a single replication pair that cannot win a quorum vote, redistribution
  left at `-1`, a connector advertising `localhost`, no dead-letter address. Every finding
  carries the evidence per node and the `broker.xml` fix, and can be accepted as a known
  risk, with a reason, on the record.
- **[Alert delivery](https://rahdar.dev/guide/alert-delivery)** —
  Slack, Microsoft Teams, PagerDuty (incidents open and resolve with the alert), email and
  signed webhooks, each tested before it is saved, with a delivery log that says why a
  notification failed.
- **[Data governance](https://rahdar.dev/guide/data-governance)**
  — sensitive headers and properties are masked, PII is classified automatically,
  and redaction follows the viewer's role.
- **Governance** — authentication everywhere, roles and permissions scoped
  global → environment → cluster, API tokens, optional OIDC/SSO, and an audit trail
  that records every change and its outcome.
- **[MCP server](https://rahdar.dev/guide/mcp)** — the same
  capabilities for an AI assistant, under the same grants and the same audit trail. Its
  `kafka_*` tools change nothing that was not previewed first, and wait for a person
  wherever the approval gate is on; five `rabbitmq_*` tools read a RabbitMQ cluster.
- **[Approvals](https://rahdar.dev/guide/approvals)** — a second person approves the changes you choose, such
  as every purge in production, before they run. Part of Rahdar, with no plugin.
- **[Legal holds](https://rahdar.dev/guide/legal-holds)**: keep chosen audit records past the retention for a dispute or
  an investigation, and see what a release deletes before you confirm it.
- **[Audit integrity](https://rahdar.dev/guide/audit-integrity)**: chain the audit trail, so that a record changed or
  deleted in the database is found, and see how far that is proven.
- **[Audit destinations](https://rahdar.dev/guide/audit-destinations)**: send every audit record to syslog over TLS, a signed
  webhook, Splunk or Elasticsearch, and see when one is behind before anything is lost.
- **[Plugins](https://rahdar.dev/guide/plugins)** — install a
  plugin's `.jar` from the UI: screens, API, assistant tools and data of its own, with
  everything it can do shown before you confirm, and no restart unless it needs one.
  Updates show what changes and roll back; a failing plugin never stops Rahdar. Start
  a plugin from [the template](examples/plugin-template).

## Why

*Rahdar* (Persian راهدار, "road-keeper") is *rah* (route) + *dar* (keeper): it keeps every route your messages travel open and safe.

Rahdar puts **every cluster you run in one estate**, whatever the broker. Health is judged
on one scale, and every backlog is in one table, sorted worst first: Artemis queues and
Kafka groups side by side, each under its own name. A number says how sure it is: an
Artemis queue's depth is exact, a Kafka group's lag is an estimate with its per-partition
breakdown, and a number Rahdar cannot read says so instead of showing zero. Nothing
destructive runs before you have seen what it will do, and where the approval gate is on,
a second person approves it.

## Hardware requirements

Measured with a load test on a 4 vCPU / 8 GB machine, Postgres on the same host ([sizing guide](docs/sizing.md),
which also lists what each size carries and what degrades first). Sizes per host:

| | Minimum | Recommended |
| --- | --- | --- |
| **Rahdar node** (single instance, or each replica of a replicated deployment) | 2 vCPU, 2 GB | 4 vCPU, 4 GB |
| **PostgreSQL 18 or 19** (single instance, or the shared server of a replicated deployment) | 2 vCPU, 2 GB, SSD | 4 vCPU, 4 GB, SSD |

A replicated deployment runs two or more Rahdar nodes of that size on one Postgres of that size. The minimum is the observed peak (a Rahdar
replica 1.3 GiB and about 1.2 cores, Postgres 0.6 GB and one core) with little headroom, derived from the runs on the
reference machine rather than measured on a smaller one. It carries a few clusters of up to four nodes with around a thousand queues per node, a few dozen browsers and
about a hundred event-stream subscribers; the recommended size keeps interactive reads under a second
at 3,000 queues per node and absorbs a burst of sign-ins. CPU is what runs out first, not memory. Postgres
needs about 0.6 GB of its memory for the shipped configuration (`deploy/postgres/postgresql.conf`); how much
disk depends on how long you keep history. The server requirements and settings of an existing PostgreSQL are in
[Running Rahdar on an external PostgreSQL](docs/external-database.md).

## How it works

Four rules hold everywhere in the product:

- **Broker-friendly by construction.** Batched reads (on Artemis, one Jolokia POST per
  node, never one per queue), tiered polling and a per-node rate limiter. Rahdar must never
  be the reason a broker falls over.
- **Safe by default.** Every destructive call can dry-run first and states its reach,
  and purge, delete, truncate and resets are confirmed by pressing and holding a button
  that names the count.
- **State comes from the brokers, not from config.** Artemis HA roles are polled from
  every node, a Kafka cluster's health is formed from its brokers and its quorum, and a RabbitMQ
  cluster's from its nodes, their alarms and its replicated queues.
- **Honest capability gating.** A screen shows only what the connected cluster can do. **Supported features**
  lists the rest with the reason and how to turn it on, on Artemis the exact `broker.xml`.

Java 25 · Spring Boot 4.2 · PostgreSQL with Liquibase · React 19 + Vite + Mantine 9 ·
TanStack Router/Query/Virtual · React Flow · the [OpenBroker](https://github.com/sudoitir/openbroker)
SDK and its ActiveMQ Classic, Artemis, Kafka and RabbitMQ drivers · SSE · one container image. Read the
[architecture](https://rahdar.dev/reference/architecture) and
[every recorded decision](https://rahdar.dev/reference/adr/).

## Contributing

[![Quality Gate](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=coverage)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Maintainability](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=sqale_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Reliability](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=reliability_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Security](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=security_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)

Questions and ideas go to [Discussions](https://github.com/sudoitir/rahdar/discussions/categories/q-a),
bugs to [issues](https://github.com/sudoitir/rahdar/issues/new/choose), and
vulnerabilities to [private reporting](https://github.com/sudoitir/rahdar/security/advisories/new)
([SECURITY.md](SECURITY.md)). To build it, you need JDK 25, Node 26, Docker and
[`just`](https://github.com/casey/just#packages); a dev container is included.

Engineering notes: <https://rahdar.dev/blog/>

```bash
just dev-up          # Postgres + a real Artemis primary/backup pair + a Kafka node + Rahdar, from source
just dev             # or: backend :8080 + Vite :5173 together, with live reload
just verify          # everything CI runs
```

`ADMIN_PASSWORD=… just demo` (the first run also needs `NEW_ADMIN_PASSWORD=…`, and later ones `ADMIN_TOTP_SECRET=…`) adds two more live/backup pairs and fills all six nodes
with realistic traffic: diverts, a bridge, cluster hops, a growing backlog with no
consumer, a real dead-letter backlog and one stopped node. It also registers a
three-broker Kafka cluster with groups that keep up and fall behind, a compacted topic, ACLs and a
hanging transaction, and a three-node RabbitMQ cluster: `eu-west-artemis`, `us-east-kafka` and
`ap-south-rabbitmq` in the console. Apart from the Dashboard and the Artemis Overview, which show
sample data, the screenshots above are recorded from such an estate.

Every feature goes through **OpenSpec** and significant decisions are recorded as
[**ADRs**](docs/adr/). Start with [`CONTRIBUTING.md`](CONTRIBUTING.md).

## Releases

Each night that `main` changed the application, `sudoit1/rahdar:nightly` is rebuilt from it:
what the next release will hold, for trying a fix before it ships. A stable release is cut by hand:
Actions → Release, or `gh workflow run release.yml -f ref=main`. That run tags the commit with
CalVer `YYYY.MM.PATCH` and pushes one image under three names: `2026.12.0` (immutable),
`2026.12` (that month's newest) and `latest`, and opens the GitHub Release "Rahdar 2026.12.0".
The runnable jar and its
`.sha256` are attached to the [GitHub Release](https://github.com/sudoitir/rahdar/releases),
and the notes are generated from the commit messages
([changelog](https://rahdar.dev/reference/changelog/)). npm publishes `@rahdar/plugin-sdk`
when a stable release changes it, and `@rahdar/client` with every stable release. The plugin
API and the Java client reach Maven Central when a maintainer publishes that release there.

| Tag | What it is |
| --- | --- |
| `:latest` | the current stable release |
| `:YYYY.MM` | the newest stable release of that month |
| `:YYYY.MM.N` | one stable release; immutable, never republished |
| `:nightly` | `main` as it stood last night; not a release, for trying what is next |

Pin a version tag for an install that must not move. A release's breaking changes are listed at the top of its notes.

## Upgrading

Read the notes of every release you skip, back up the database, then start the new version: Rahdar upgrades its
database in place, and an HA install replaces its replicas one at a time. The
[upgrade guide](https://rahdar.dev/guide/upgrading) has the steps for compose, HA and the jar, and the
[Kubernetes guide](https://rahdar.dev/guide/kubernetes#upgrade) those for the chart. Admins see a newer
release in the console's top bar; their browser reads the site's release list once a day, and the server never does.

## Licence

[Apache-2.0](LICENSE), the same licence as Artemis and Kafka themselves.

Apache, Apache Kafka, Kafka, Apache ActiveMQ, ActiveMQ and Artemis are trademarks of the
Apache Software Foundation; RabbitMQ is a trademark of its owner. Rahdar is not affiliated
with or endorsed by them. The names are used only to describe the brokers Rahdar works with.

---

<div align="center">

If this saved you time, a ⭐ helps others find it.

</div>
