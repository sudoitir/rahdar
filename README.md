<div align="center">

<img src="web/public/favicon.svg" alt="" width="96" height="96">

# Rahdar

<sub><em>Rahdar</em> (Persian راهدار, "road-keeper") is <em>rah</em> (route) + <em>dar</em> (keeper): it keeps every route your messages travel open and safe.</sub>

**One open-source console for your Apache ActiveMQ® Artemis, Apache Kafka® and RabbitMQ clusters.**

Every cluster you run in one estate, lag shown as the estimate it is, a preview before
anything destructive, and an approval gate that holds people and assistants alike.

<a href="https://rahdar.dev/"><img src="https://img.shields.io/badge/Play%20the%20story-One%20night%20on%20call%20across%20Artemis%20and%20Kafka-0b7285?style=for-the-badge&labelColor=0b1418&logo=data:image/svg%2Bxml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHZpZXdCb3g9IjAgMCAyNDAgMjQwIiByb2xlPSJpbWciIGFyaWEtbGFiZWw9IlJhaGRhciI+PHBhdGggZmlsbD0iIzBjODU5OSIgZD0iTTAgOTAgQTkwIDkwIDAgMCAxIDkwIDAgSDI0MCBWNjAgSDE1MCBBOTAgOTAgMCAwIDAgNjAgMTUwIFYyNDAgSDAgWiBNMTA1IDI0MCBWMTUwIEE0NSA0NSAwIDAgMSAxNTAgMTA1IEgyNDAgVjE1MCBBOTAgOTAgMCAwIDEgMTUwIDI0MCBIMTA1IFoiLz48L3N2Zz4K" alt="Play the story: one night on call across Artemis and Kafka" height="36"></a><br>
<sub>An interactive on-call night · about 2 minutes · runs in your browser</sub>

**English** · [简体中文](README.zh.md) · [فارسی](README.fa.md)

[![CI](https://github.com/sudoitir/rahdar/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/sudoitir/rahdar/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/sudoitir/rahdar?sort=semver&label=release)](https://github.com/sudoitir/rahdar/releases)
[![Docker pulls](https://img.shields.io/docker/pulls/sudoit1/rahdar?logo=docker&label=pulls)](https://hub.docker.com/r/sudoit1/rahdar)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/sudoitir/rahdar/badge)](https://scorecard.dev/viewer/?uri=github.com/sudoitir/rahdar)
[![Quality Gate](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=coverage)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Maintainability](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=sqale_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Reliability](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=reliability_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Security](https://sonarcloud.io/api/project_badges/measure?project=sudoitir_rahdar&metric=security_rating)](https://sonarcloud.io/summary/new_code?id=sudoitir_rahdar)
[![Licence](https://img.shields.io/badge/licence-Apache--2.0-blue)](LICENSE)

[Docs](https://rahdar.dev/guide/) ·
[Quickstart](#quickstart) ·
[Kafka](https://rahdar.dev/guide/kafka) ·
[RabbitMQ](https://rahdar.dev/guide/rabbitmq) ·
[Flow](https://rahdar.dev/guide/flow) ·
[SQL Console](https://rahdar.dev/guide/sql-console) ·
[MCP](https://rahdar.dev/guide/mcp) ·
[Discussions](https://github.com/sudoitir/rahdar/discussions)

</div>

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/estate-dark.webp"><img src="docs/img/readme/estate-light.webp" alt="The estate with an Apache Artemis cluster and an Apache Kafka cluster and their health, above one table of subscriptions sorted by backlog, where Kafka lag is marked as an estimate."></picture>

<sub>Every cluster in one estate: Artemis and Kafka side by side, the worst backlog first.</sub>

## Quickstart

Rahdar and its Postgres, from the published image. Your brokers stay as they are: you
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
  sudoit1/rahdar:dev
```

</details>

Rahdar runs on a managed or highly available PostgreSQL 18 too, in a schema of your choosing and as a role that
is not a superuser: see [Running Rahdar on an external PostgreSQL](docs/external-database.md).

Every variable, what a reverse proxy needs for the SSE stream, and how to recover a lost
first login are in the [configuration guide](https://rahdar.dev/guide/configuration).

## Hardware requirements

Measured with a load test on a 4 vCPU / 8 GB machine, Postgres on the same host ([sizing guide](docs/sizing.md),
which also lists what each size carries and what degrades first). Sizes per host:

| | Minimum | Recommended |
| --- | --- | --- |
| **Rahdar node** (single instance, or each replica of a replicated deployment) | 2 vCPU, 2 GB | 4 vCPU, 4 GB |
| **PostgreSQL 18** (single instance, or the shared server of a replicated deployment) | 2 vCPU, 2 GB, SSD | 4 vCPU, 4 GB, SSD |

A replicated deployment runs two or more Rahdar nodes of that size on one Postgres of that size. The minimum is the observed peak (a Rahdar
replica 1.3 GiB and about 1.2 cores, Postgres 0.6 GB and one core) with little headroom, derived from the runs on the
reference machine rather than measured on a smaller one. It carries a few clusters of up to four nodes with around a thousand queues per node, a few dozen browsers and
about a hundred event-stream subscribers; the recommended size keeps interactive reads under a second
at 3,000 queues per node and absorbs a burst of sign-ins. CPU is what runs out first, not memory. Postgres
needs about 0.6 GB of its memory for the shipped configuration (`deploy/postgres/postgresql.conf`); how much
disk depends on how long you keep history. The server requirements and settings of an existing PostgreSQL are in
[Running Rahdar on an external PostgreSQL](docs/external-database.md).

## Why

It's 02:51 and two things page you at once: a Kafka consumer group is falling behind on
`payments`, and `ORDERS.DLQ` is backing up somewhere on an Artemis pair. Without Rahdar
that is a management console tab per Artemis broker, `kafka-consumer-groups.sh` and
`kafka-transactions.sh` in a terminal, and your own arithmetic in between.

Rahdar puts **every cluster you run in one estate**, whatever the broker. Health is judged
on one scale, and every backlog is in one table, sorted worst first: Artemis queues and
Kafka groups side by side, each under its own name. A number says how sure it is: an
Artemis queue's depth is exact, a Kafka group's lag is an estimate with its per-partition
breakdown, and a number Rahdar cannot read says so instead of showing zero. Nothing
destructive runs before you have seen what it will do, and where the approval gate is on,
a second person approves it.

<a href="https://rahdar.dev/"><img src="docs/img/story.webp" width="1600" height="900" alt="The story opens at 02:51 with two alerts: a Kafka consumer group falling behind on payments, and ORDERS.DLQ rising on an Artemis pair. Play it in your browser."></a>

**[▶ Play the story](https://rahdar.dev/)**: find the hanging transaction behind the lag,
abort it, reset a group with a held approval, and clear the Artemis dead-letter queue, all in
one estate.

## What it does

| | |
|---|---|
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/subscriptions-dark.webp"><img src="docs/img/readme/subscriptions-light.webp" alt="The subscriptions table on a Kafka cluster with a group's backlog breakdown open: each partition's committed offset, end offset and lag, slowest first, with the sample's age."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/kafka-group-dark.webp"><img src="docs/img/readme/kafka-group-light.webp" alt="A Kafka consumer group's page: its type and state, lag per partition topic by topic, and its members."></picture> |
| Kafka lag is an estimate, and opens to every partition, slowest first. | A consumer group's lag per partition and its members. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/offset-reset-dark.webp"><img src="docs/img/readme/offset-reset-light.webp" alt="The reset-offsets preview: each partition's current and new offset and the records skipped, with a press-and-hold button that names the partition count."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/transactions-dark.webp"><img src="docs/img/readme/transactions-light.webp" alt="The transactions page with a hanging transaction flagged, and its abort preview naming the partitions it unblocks and that the producer is fenced."></picture> |
| An offset reset is previewed per partition before it is held to confirm. | A hanging transaction, found and aborted with its reach stated first. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/register-kafka-dark.webp"><img src="docs/img/readme/register-kafka-light.webp" alt="The Kafka registration page after a passed check: the version and mode, every broker with its advertised address reached, and the controller quorum."></picture> | <picture><source media="(prefers-color-scheme: dark)" srcset="docs/img/readme/artemis-topology-dark.webp"><img src="docs/img/readme/artemis-topology-light.webp" alt="The Artemis topology: live and backup pairs with their replication state, one node stopped."></picture> |
| Registration checks every broker on the address it advertises. | Artemis topology, with HA roles polled from every node. |

Rahdar talks to brokers through [OpenBroker](https://github.com/sudoitir/openbroker), an
open-source broker SDK with a driver per system. The screens every system shares (the
estate, subscriptions and destinations, browsing, purge, the audit trail, the API and MCP)
work on each, in that system's own words, and an action a system cannot do stays visible,
disabled, with the reason.

| System | Supported | Guide |
| --- | --- | --- |
| Apache ActiveMQ® Artemis | 2.33.0 and later | [Guide](https://rahdar.dev/guide/) |
| Apache Kafka® | 2.8 and later, KRaft and ZooKeeper mode | [Kafka](https://rahdar.dev/guide/kafka) |
| RabbitMQ | 3.13 and later (4.x tested) | [RabbitMQ](https://rahdar.dev/guide/rabbitmq) |

Details and what happens outside those ranges: [supported broker versions](https://rahdar.dev/guide/supported-versions).

### Apache Kafka

- **[Consumer groups](https://rahdar.dev/guide/kafka#consumer-groups)** — classic, consumer and
  share groups with their state, members and lag. Lag is an estimate and is marked as one: open it
  for every partition, slowest first, with the committed offset, the end and the sample's age.
- **[Reset offsets](https://rahdar.dev/guide/kafka#reset-offsets)** — to the earliest, the latest, a
  time or an offset, previewed per partition with what the group would skip or read again. A group
  with members is refused, naming them; the reset runs against the state it previewed, is confirmed
  by holding, waits for approval where the gate is on, and is audited with the offsets before and after.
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
- **[SQL Console](https://rahdar.dev/guide/sql-console)** —
  Artemis cannot tell you *where order 4471 went*. Its only server-side filter is a
  JMS selector: headers only, never the body, one queue on one node at a time.
  Rahdar can:

  ```sql
  SELECT * FROM "ORDER.*"
  WHERE body->>'orderId' = '4471'
  LIMIT 50
  ```

  The dialect is read-only `SELECT`, checked against a fixed column catalogue, so a
  query cannot change anything. Header predicates become a JMS selector and cost
  nothing; body predicates scan, and **the cost line under the editor tells you which before the
  query runs**. A query over the cost ceiling is refused with its estimate rather
  than quietly truncated. Add a live tail, or turn on
  [complete capture](https://rahdar.dev/guide/message-capture)
  for a queue: a broker-bounded copy that Rahdar drains, so a message consumed
  between two polls can still be found.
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
  wherever the approval gate is on; six `rabbitmq_*` tools read a RabbitMQ cluster.
- **[Plugins](https://rahdar.dev/guide/plugins)** — install a
  plugin's `.jar` from the UI: screens, API, assistant tools and data of its own, with
  everything it can do shown before you confirm, and no restart unless it needs one.
  Updates show what changes and roll back; a failing plugin never stops Rahdar. Start
  a plugin from [the template](examples/plugin-template).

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
- **Honest capability gating.** An unavailable feature says so and shows the exact
  `broker.xml` that enables it. Nothing silently disappears.

Java 25 · Spring Boot 4.1 · PostgreSQL with Liquibase · React 19 + Vite + Mantine 9 ·
TanStack Router/Query/Table · React Flow · the [OpenBroker](https://github.com/sudoitir/openbroker)
SDK and its Artemis, Kafka and RabbitMQ drivers · SSE · one container image. Read the
[architecture](https://rahdar.dev/reference/architecture) and
[every recorded decision](https://rahdar.dev/reference/adr/).

## Contributing

Questions and ideas go to [Discussions](https://github.com/sudoitir/rahdar/discussions),
bugs to [issues](https://github.com/sudoitir/rahdar/issues/new/choose), and
vulnerabilities to [private reporting](https://github.com/sudoitir/rahdar/security/advisories/new)
([SECURITY.md](SECURITY.md)). To build it, you need JDK 25, Node 24, Docker and
[`just`](https://github.com/casey/just#packages); a dev container is included.

```bash
just dev-up          # Postgres + a real Artemis primary/backup pair + a Kafka node + Rahdar, from source
just dev             # or: backend :8080 + Vite :5173 together, with live reload
just verify          # everything CI runs
```

`ADMIN_PASSWORD=… just demo` (the first run also needs `NEW_ADMIN_PASSWORD=…`, and later ones `ADMIN_TOTP_SECRET=…`) adds two more live/backup pairs and fills all six nodes
with realistic traffic: diverts, a bridge, cluster hops, a growing backlog with no
consumer, a real dead-letter backlog and one stopped node. It also registers a
three-broker Kafka cluster, `events`, with groups that keep up and fall behind, a
compacted topic, ACLs and a hanging transaction. The screenshots above are
recorded from that estate; nothing is staged.

Every feature goes through **OpenSpec** and significant decisions are recorded as
[**ADRs**](docs/adr/). Start with [`CONTRIBUTING.md`](CONTRIBUTING.md).

## Releases

A merge to `main` that changes the application publishes `sudoit1/rahdar:dev`, the moving
build. A stable release is cut by hand: Actions → Release, or
`gh workflow run release.yml -f ref=main`. That run tags the commit with CalVer
`YYYY.MM.PATCH` and pushes one image under four names: `2026.11.0` (immutable), `2026.11`
(that month's stable), `latest` and `stable` (the same image). The runnable jar and its
`.sha256` are attached to the [GitHub Release](https://github.com/sudoitir/rahdar/releases),
and the notes are generated from the commit messages
([changelog](https://rahdar.dev/reference/changelog/)). npm publishes `@rahdar/plugin-sdk`
when a stable release changes it, and `@rahdar/client` with every stable release. The plugin
API and the Java client reach Maven Central when a maintainer publishes that release there.

| Tag | What it is |
| --- | --- |
| `:dev` | the newest build from `main`; it moves when the application changes |
| `:latest`, `:stable` | the current stable release; both names are the same image |
| `:YYYY.MM` | the newest stable release of that month |
| `:YYYY.MM.N` | one stable release; immutable, never republished |

Pin a version tag for an install that must not move. A release's breaking changes are listed at the top of its notes.

## Licence

[Apache-2.0](LICENSE), the same licence as Artemis and Kafka themselves.

Apache, Apache Kafka, Kafka, Apache ActiveMQ, ActiveMQ and Artemis are trademarks of the
Apache Software Foundation; RabbitMQ is a trademark of its owner. Rahdar is not affiliated
with or endorsed by them. The names are used only to describe the brokers Rahdar works with.

---

<div align="center">

If this saved you time, a ⭐ helps others find it.

</div>
