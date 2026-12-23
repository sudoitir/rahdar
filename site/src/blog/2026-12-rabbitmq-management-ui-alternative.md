---
title: "RabbitMQ management UI alternative for real clusters"
description: "When the RabbitMQ management UI is enough, where it stops, and how Rahdar adds previews, approvals, audit and one view across RabbitMQ, Kafka and Artemis."
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-rabbitmq-management-ui-alternative/rabbitmq-topology-light.webp
tags:
  - rabbitmq
  - management-ui
  - comparison
  - operations
---

# RabbitMQ management UI alternative for real clusters

Every RabbitMQ operator knows port 15672. The management plugin ships with RabbitMQ, is one `rabbitmq-plugins enable` away, and lets you declare queues, read message rates, and manage users, policies and permissions from a browser. For a development box it is all you need.

The interesting part is what RabbitMQ's own documentation says about it. The [management plugin guide](https://www.rabbitmq.com/docs/management) lists its limitations plainly: the monitoring system is intertwined with the system being monitored, it has some overhead, it stores only recent data ("think hours, not days or months"), it has a basic user interface, and its design emphasises ease of use over the best possible availability. For production monitoring, the same page recommends Prometheus and Grafana.

This post is about the other half of the job: operating the cluster. Creating and deleting things, changing policies and permissions, purging queues, with more than one person and more than one cluster involved. That is where Rahdar, an open-source console for RabbitMQ, Kafka and ActiveMQ Artemis, works differently. We build Rahdar, so the last section says plainly when the built-in UI is the better choice.

**TL;DR**

- Keep the management plugin: Rahdar talks to RabbitMQ through its HTTP API, so the plugin is required either way.
- Add Rahdar when changes need a preview, a held confirmation, a second approver and an audit trail, or when you run several clusters, or RabbitMQ next to Kafka or Artemis.
- Keep Prometheus and Grafana for long-term metrics, as RabbitMQ recommends. Rahdar is an operations console, not a time-series database.

## The comparison {#the-comparison}

| | RabbitMQ management UI | Rahdar |
| --- | --- | --- |
| Install | Bundled plugin, enabled per node | One container plus PostgreSQL ([quickstart](/guide/quickstart)) |
| Scope | The cluster you opened | Every registered cluster of RabbitMQ, Kafka and Artemis in one estate |
| Access | Permission tags (`management`, `policymaker`, `monitoring`, `administrator`) or OAuth 2 scopes | Roles scoped global, environment and cluster, local users with second factors, OIDC SSO, API keys ([teams and permissions](/guide/teams-and-permissions)) |
| Policy change | Applied when saved | Preview lists the queues and exchanges the pattern matches and those a higher-priority policy already wins |
| Permission change | Applied when saved | Preview shows the user's rights before and after |
| Virtual host delete | Applied on confirm | Preview names every queue and exchange that goes, held confirmation, approval where the gate is on |
| Queue purge or delete | Applied on confirm | Preview of messages lost, consumers cut and bindings removed, held confirmation |
| Audit trail | An HTTP access log, off by default, enabled with `management.http_log_dir` | Every mutating call, written before the broker call and finished with its outcome |
| Topology | Node list and details | Graph of nodes with alarms and partitions, shovels and federation links drawn to the brokers they reach |
| AI assistants | Not part of the plugin | MCP server: RabbitMQ's own settings (virtual hosts, bindings, policies, permissions, shovels) are read-only; the shared tools browse streams, send, purge, and create or delete queues and exchanges, with the same dry runs and confirmations ([MCP guide](/guide/mcp)) |

The install, access and audit rows for the management UI come from the [management plugin guide](https://www.rabbitmq.com/docs/management); the Rahdar rows come from the [RabbitMQ guide](/guide/rabbitmq).

## Previews for the changes that hurt {#previews-for-the-changes-that-hurt}

The changes that cause RabbitMQ incidents are rarely exotic. A policy whose pattern matches more queues than intended. A permission edit that silently drops `write` for a service account. A virtual host deleted because it "looked empty".

Rahdar previews each of them in words before anything is sent:

- **Policies.** The preview lists the queues and exchanges the pattern matches now, as Rahdar matches them over the listings, and marks those that a policy of higher priority already wins. An operator policy is shown beside them and marked.
- **Permissions.** Setting or clearing a user's configure, write and read patterns shows that user's rights before and after.
- **Virtual hosts.** Deleting one destroys every queue, exchange and message in it, and the preview names them. The delete is confirmed by pressing and holding, is held for approval where the gate is on, and runs against the state the preview read. If something changed in between, it is refused as stale and you preview again.
- **Queues and exchanges.** Delete and purge state what they cost: messages lost, consumers cut, bindings removed. Purge keeps unacknowledged messages.

One honest caveat, which the confirmation itself repeats: RabbitMQ gives a resource no incarnation id. If a queue is deleted and declared again with the same configuration before your change runs, the change applies to the new one. Rahdar binds its previews to the configuration, says so, and cannot do better than the broker allows.

## Why Rahdar will not read your classic queue {#why-rahdar-will-not-read-your-classic-queue}

The most common request we hear is "just show me the messages in this queue". For a **stream**, Rahdar does: it reads from an offset and removes nothing. For a **classic or quorum queue**, it refuses, with the reason on the page. RabbitMQ can only hand a queue's messages to a consumer, and fetching them to look at changes redelivery flags, delivery counts and order for the applications that really consume that queue. Send and Purge stay available. If you need to see what is stuck, a dead-letter policy that routes to a stream is the safer design, and we wrote about [dead letter queues across RabbitMQ, Kafka and Artemis](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis).

## Messages that went nowhere {#messages-that-went-nowhere}

Publish to an exchange with a routing key that no binding matches and RabbitMQ drops the message. Rahdar publishes with `mandatory` and publisher confirms through [OpenBroker](/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis), and when nothing received the message it says so: "No queue received the message: the exchange has no binding that matches routing key 'k'. Nothing was stored." The dialog links to that exchange's bindings.

## One view across clusters {#one-view-across-clusters}

The management UI is per cluster: one browser tab per cluster, one set of credentials each. Rahdar registers each cluster once, by the name its nodes report, and checks every management URL and AMQP endpoint on its own, so "15672 on rabbit-2 refused" shows up even when rabbit-1 answered. Health is judged on one scale: a partition, a memory or disk alarm (which blocks every publisher) or a quorum queue that lost its majority is critical; a stopped node or an under-replicated quorum queue is degraded. If you also run Kafka or Artemis, those clusters sit in the same estate.

![The RabbitMQ topology of a three-node cluster in Rahdar: each node's state, memory, free disk and file descriptors, nodes in alarm, partitions, shovels and federation links, and a detail panel for one node](/blog/2026-12-rabbitmq-management-ui-alternative/rabbitmq-topology-light.webp)
 More on that in [Kafka vs RabbitMQ vs Artemis](/blog/2026-12-kafka-vs-rabbitmq-vs-artemis-mixed-estate).

## Getting started {#getting-started}

Rahdar needs the `rabbitmq_management` plugin and an account. For a read-only look, give it the `monitoring` tag and a permission on each virtual host. With the tag alone RabbitMQ answers with empty lists of queues and exchanges, without an error. `'^$'` matches no name, so the account sees what is there and may not read, write or configure any of it:

~~~bash
rabbitmqctl add_user rahdar '<a long password>'
rabbitmqctl set_user_tags rahdar monitoring
rabbitmqctl set_permissions -p / rahdar '^$' '^$' '^$'
~~~

Repeat the last line for every virtual host. If you miss one, Rahdar names it on the lists it is missing from, with the command ([what the account cannot see](/guide/rabbitmq#what-the-account-cannot-see)).

Then start Rahdar from the [quickstart](/guide/quickstart) and choose RabbitMQ under **Clusters → Register cluster**. Add AMQP endpoints if you want to browse streams and send messages; without them the cluster is managed but has no data plane. Optional plugins (event exchange, shovel, federation, stream) each unlock one view, and the registration check names any that are missing.

## When the management UI is the better choice {#when-the-management-ui-is-the-better-choice}

- One cluster, a few people, and changes made by whoever is on call: the plugin is already there and costs nothing to run.
- You manage users, definitions export and import, feature flags or other broker-level settings that Rahdar does not cover. Rahdar lists users with their tags; it does not create them.

Rahdar earns its place when several people change several clusters, when a change needs a preview and a second approver, and when someone later asks who did what.

Rahdar is open source under Apache-2.0. Run it from the [quickstart](/guide/quickstart), and if the post was useful, a star on [GitHub](https://github.com/sudoitir/rahdar) helps other operators find it.
