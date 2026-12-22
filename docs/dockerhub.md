# Rahdar

**One open-source console for your Apache ActiveMQ® Classic, Apache ActiveMQ® Artemis, Apache Kafka® and RabbitMQ clusters.**

One instance, every cluster you run, in one estate: health judged on one scale and every
backlog in one table, Artemis queues, Kafka consumer groups and RabbitMQ queues side by side. Kafka lag is
shown as the estimate it is, with its per-partition breakdown. Nothing destructive runs
before its preview, and where the approval gate is on, a second person approves it.

- **Apache ActiveMQ Classic** 5.18 and later (6.x tested): a single broker or a shared-store pair, destinations, messages,
  dead letters, store and memory alerts, and moving a backlog to Artemis.
- **Apache Artemis** 2.33.0 and later: live/backup topology with HA roles polled from every
  node, cross-node queues and addresses, message flow, safe message operations,
  request-reply tracing and SQL over your messages.
- **Apache Kafka** 2.1 and later, KRaft and ZooKeeper mode: consumer, share and classic
  groups with per-partition lag, previewed offset resets, topic configuration, ACLs,
  hanging transactions, brokers and the controller quorum.
- **RabbitMQ** 3.13 and later (4.x tested): nodes with their alarms and partitions, virtual hosts,
  bindings, policies, permissions, shovels and federation, classic, quorum and stream queues, and
  streams browsed by offset.

Try it with sample brokers, already registered and with messages moving:

```bash
curl -fsSL https://rahdar.dev/try.yaml | docker compose -p rahdar-try -f - up
```

It works against your **existing** brokers. Register an Artemis cluster from one
management URL, a Kafka cluster from its bootstrap servers, or a RabbitMQ cluster from its management URLs; nothing here starts or
reconfigures a broker.

Extend it with **plugins**, installed from the UI: screens, API, assistant tools and
data of their own, most without a restart. When a plugin needs one, Rahdar restarts
itself if the container has a restart policy — the compose file sets
`RAHDAR_PLUGINS_RESTART_SUPERVISED=true` beside `restart: unless-stopped`.

**Documentation:** [rahdar.dev](https://rahdar.dev/) ([Kafka guide](https://rahdar.dev/guide/kafka), [RabbitMQ guide](https://rahdar.dev/guide/rabbitmq))
&nbsp;·&nbsp; **Source and issues:**
[github.com/sudoitir/rahdar](https://github.com/sudoitir/rahdar)

Every image is signed by the workflow that published it and carries SLSA provenance and a
CycloneDX SBOM: [verify a release](https://rahdar.dev/guide/verify-releases).


## Screenshots

**Every cluster in one estate: what needs someone first, then totals that say how sure they are.**

[![The Dashboard: a Needs attention table naming each cluster and its cause, tiles for clusters, nodes reachable, backlog marked as an estimate, messages in flight, consumers, dead letters and firing alerts, and the throughput and backlog charts below.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/dashboard-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/dashboard-light.webp)

**Every cluster opens on its Overview: health, open items, key figures, recent activity and nodes.**

[![The Overview of an Artemis cluster with one node down: the cluster's verdict and its open items as two markers, the alerts and setup-review findings that need attention, key figures read from 5 of 7 nodes and marked as floors, and the system's own figures.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/overview-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/overview-light.webp)

**The same layout on Kafka, RabbitMQ and ActiveMQ Classic, and what a system does not report says so.**

[![The Overview of a healthy Kafka cluster in the same layout: nothing needs attention, the figures Kafka does not report named with the reason, the Kafka figures, recent changes and the three brokers.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/overview-kafka-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/overview-kafka-light.webp)

**Throughput and backlog across every cluster, saying which clusters each covers.**

[![The Over time panels: messages added and acknowledged per second and the backlog over the last 15 minutes, each stating how many clusters it covers and why the others are left out.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/dashboard-trends-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/dashboard-trends-light.webp)

**Clusters by system, the ones that need attention first, then the top backlogs and stalled subscriptions.**

[![Clusters by system: an Artemis cluster that needs attention shown in full with its cause, nodes, backlog, messages in flight, consumers, dead letters and alerts, the healthy Kafka and RabbitMQ clusters compact, and below them the top backlogs and the stalled subscriptions with their causes.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/dashboard-clusters-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/dashboard-clusters-light.webp)

**An offset reset is previewed per partition before it is held to confirm.**

[![The reset-offsets preview: each partition's current and new offset and the records skipped, with a press-and-hold button that names the partition count.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/offset-reset-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/offset-reset-light.webp)

**A hanging transaction, found and aborted with its reach stated first.**

[![The transactions page with a hanging transaction flagged, and its abort preview naming the partitions it unblocks and that the producer is fenced.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/transactions-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/transactions-light.webp)

**Dead letters re-driven to the topics they came from, previewed first.**

[![The re-drive preview of a Kafka dead-letter topic: how many records go back to which topic, how many stay because their origin is unknown, the partition rule, and a warning to acknowledge before the press-and-hold button.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/dead-letters-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/dead-letters-light.webp)

**One read-only query across Artemis, ActiveMQ Classic, Kafka and RabbitMQ, with each cluster's answer.**

[![Message search across every cluster: a query over the shop.orders queues and topics of Artemis, ActiveMQ Classic, Kafka and RabbitMQ, each cluster's answer in the strip, a histogram of the matches over time, and the rows with their cluster.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/message-search-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/message-search-light.webp)

**Artemis topology, with HA roles polled from every node.**

[![The Artemis topology: three live and backup pairs with their replication state, one backup unreachable with the reason, and a detail panel for one node.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/artemis-topology-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/artemis-topology-light.webp)

**RabbitMQ topology: nodes with their load, alarms, shovels and federation links.**

[![The RabbitMQ topology of a three-node cluster: each node's state, memory, free disk and file descriptors, counts of nodes in alarm, nodes partitioned, shovels and federation links, and a detail panel for one node; a dashed box names another broker by host and port.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/rabbitmq-topology-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/rabbitmq-topology-light.webp)

**Flow: from producers through destinations and routes to subscriptions and consumers.**

[![The Flow page of an Artemis cluster: totals across every path, the layers to show, and the graph of destinations and the subscriptions they route to, each route labelled with its rate.](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/flow-light.webp)](https://raw.githubusercontent.com/sudoitir/rahdar/main/docs/img/readme/flow-light.webp)

---

## Run it

Rahdar and its Postgres. Your ActiveMQ Classic, Artemis, Kafka and RabbitMQ clusters already exist and are registered
through the UI — nothing here starts a broker.

```bash
base=https://raw.githubusercontent.com/sudoitir/rahdar/main/deploy/compose
mkdir -p rahdar/compose rahdar/postgres && cd rahdar/compose   # the compose file mounts ../postgres
curl -sO "$base/compose.prod.yaml"
for f in postgresql.conf 10-pg-stat-statements.sql; do curl -s "${base%/compose}/postgres/$f" -o "../postgres/$f"; done
curl -s "$base/.env.example" | sed \
  -e "s|^SECRET_KEY=.*|SECRET_KEY=$(openssl rand -base64 32)|" \
  -e "s|^DB_PASSWORD=.*|DB_PASSWORD=$(openssl rand -hex 24)|" > .env
docker compose -f compose.prod.yaml --env-file .env up -d
```

The `sed` fills in a fresh secret key and database password; every other setting in
`.env` has a working default. The table below lists what the container reads.

Or a bare container against your own Postgres:

```bash
docker run -p 8080:8080 \
  -e RAHDAR_DB_URL=jdbc:postgresql://db:5432/rahdar \
  -e RAHDAR_DB_USER=rahdar \
  -e RAHDAR_DB_PASSWORD=... \
  -e RAHDAR_SECRET_KEY="$(openssl rand -base64 32)" \
  sudoit1/rahdar:latest
```

| Variable | Required | Notes |
|---|---|---|
| `RAHDAR_DB_URL` | yes | `jdbc:postgresql://host:5432/rahdar` |
| `RAHDAR_DB_USER` / `_DB_PASSWORD` | yes | — |
| `RAHDAR_SECRET_KEY` | with the default `env` key provider | Protects every stored secret. Base64 of **exactly 32 bytes** or the app will not start (`openssl rand -base64 32`), or `1=<b64>,2=<b64>` to hold several versions for key rotation. Other key providers (file, Vault, Kubernetes) and rotation: [configuration guide](https://rahdar.dev/guide/configuration#secrets-and-key-rotation) |
| `RAHDAR_CONFIG_ENCRYPT_KEY` | no | Decrypts `{cipher}` values in `rahdar_config_property`. A **different** key from `RAHDAR_SECRET_KEY` — do not reuse it |
| `JAVA_OPTS` | no | Defaults to `-XX:MaxRAMPercentage=50` |

**First login.** Username `admin`. The first run against an empty database
generates the password and prints it **once** to the container log:

```bash
docker compose -f compose.prod.yaml logs rahdar | grep -A4 'Created administrator'
```

At the first sign-in you choose your own password and set up two-step verification,
which the admin role requires. An administrator who has lost both their device and their
recovery codes is recovered with the break-glass `RAHDAR_IDENTITY_LOCAL_RECOVER`
([configuration guide](https://rahdar.dev/guide/configuration)).

**Reverse proxy.** The live UI stream is SSE at `GET /api/v1/stream`; a proxy in
front of Rahdar **must not buffer it** (nginx `proxy_buffering off;`, Apache no
output buffering on that path; Traefik works as-is). Without this the topology
graph and queue grid only update on the 5-second poll.

## Tags

| Tag | What it is |
|---|---|
| `:latest` | the current stable release |
| `:YYYY.MM` | the newest stable release of that calendar month |
| `:YYYY.MM.N` | one stable release; **immutable**, never republished |
| `:nightly` | `main` as it stood last night; not a release, for trying what is next |

`linux/amd64` and `linux/arm64`. `:nightly` is rebuilt each night that `main` changed the
application. A stable release is cut by hand and moves `:latest` and the month tag.
Versioning is CalVer and the number carries no compatibility promise — a release's breaking
changes are listed at the top of its [release notes](https://github.com/sudoitir/rahdar/releases).

## Licence

Apache-2.0.

Apache, Apache Kafka, Kafka, Apache ActiveMQ, ActiveMQ and Artemis are trademarks of
the Apache Software Foundation; RabbitMQ is a trademark of its owner. Rahdar is not
affiliated with or endorsed by them; the names describe what the software works with.
