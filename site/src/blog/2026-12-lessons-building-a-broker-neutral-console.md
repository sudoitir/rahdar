---
title: "Lessons from building an open-source broker console"
description: "Seven lessons from building Rahdar, an open-source operations console for message brokers: bounded reads, held confirmations, audit first, honest estimates."
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - operations
  - kafka
  - rabbitmq
  - artemis
  - openbroker
image: /blog/2026-12-lessons-building-a-broker-neutral-console/dashboard-trends-light.webp
---

# Lessons from building an open-source operations console for message brokers

The main lesson from building an operations console for message brokers is that the console is a guest on a system that someone else depends on. It must not load the broker, must not guess about state, must not hide what it does not know, and must make the irreversible step slow. We build Rahdar, an open-source (Apache-2.0) console for Apache Kafka, RabbitMQ and Apache ActiveMQ Artemis, and each rule below is a recorded decision with its reasons. Several of them replaced an earlier decision of ours, and we say where.

## The seven lessons at a glance

| Lesson | The decision | Decision record |
| --- | --- | --- |
| A console must never be the reason a broker falls over | Batched reads, one request per node, a rate limiter inside the client | [ADR-0076](/reference/adr/0076-rate-limit-every-jolokia-request-inside-the-client) |
| Every destructive action has a dry run and a hold | A preview that acts on nothing, a button you press and hold | [ADR-0186](/reference/adr/0186-destructive-actions-are-confirmed-by-press-and-hold) |
| Write the audit row before the broker call | Its own transaction, committed first | [ADR-0078](/reference/adr/0078-audit-row-commits-before-the-broker-call) |
| Never trust config for high availability state | Poll every node, and ask twice before paging | [ADR-0012](/reference/adr/0012-corroborated-split-brain) |
| An estimate is labelled, and unknown is never zero | Exact, estimate or unavailable, always with a reason | [ADR-0216](/reference/adr/0216-the-kafka-namespace-its-operations-and-permissions) |
| Hide what a cluster cannot do, and say why | A view is listed only where its system has what it shows | [ADR-0222](/reference/adr/0222-a-view-is-listed-only-where-its-system-has-what-it-shows) |
| One vocabulary for every broker | An open SDK, OpenBroker, under every feature | [ADR-0203](/reference/adr/0203-rahdar-reaches-every-broker-through-openbroker) |

## Lesson 1: a console must never be the reason a broker falls over

An operations console that polls badly takes the broker down in the hour you most need it. Our first rule, written before the first screen, was that Rahdar must never be the reason a broker falls over.

The mechanics are plain. For Artemis, management reads go to the Jolokia endpoint of each node. The scrape scheduler sends one batched request per node per tier tick, not one request per queue ([ADR-0015](/reference/adr/0015-tiered-scrape-scheduler)). Cross-node views such as consumers and sessions are read the same way, one batched POST per serving node, then merged in the console ([ADR-0017](/reference/adr/0017-cross-node-aggregation)).

The rate limiter taught us a lesson about placement. We first took a permit at each call site, once per logical operation. An audit then found callers that sent many requests per permit: a by-id message operation sent one request per id, and a capture install sent eight to ten requests under one permit. Each gap was a new caller that forgot, or one that grew a second request. [ADR-0076](/reference/adr/0076-rate-limit-every-jolokia-request-inside-the-client) moved the permit inside the client, before every HTTP request, keyed by the node's URL. A batch costs one permit per 50 operations, so batching cannot be used to exceed the ceiling. A thousand ids now cost twenty requests, not a thousand.

The same thinking decides what a screen may do. The [Dashboard](/guide/dashboard) is read from what the scrape already stored, so opening it sends nothing to a broker. Message search is read-only, and it bounds what it touches:

![The Outcome tab of a message search over ORDERS.# for one tenant: a row for each cluster with how many messages it examined and how many matched, and why the three clusters without such a queue have nothing.](/blog/2026-12-lessons-building-a-broker-neutral-console/console-query-light.webp)

Every cluster reports how many messages were examined and how many matched. Here the brokers checked the condition themselves, so four were examined and all four matched. A search that would read too much is refused before it starts, and the refusal names the limit. See the [Message search guide](/guide/message-search).

## Lesson 2: every destructive action has a dry run and a hold

Artemis has no dry-run mode: a management operation either acts or it does not. So the preview count has to be computed another way, and on a live queue it cannot be exact, because messages arrive and leave between the count and the act. [ADR-0022](/reference/adr/0022-dry-run-estimate-and-server-enforced-bulk-cap) records the answer. Every destructive operation takes `?dryRun=true` and returns an affected count without acting. The count is labelled a point-in-time estimate. The audit row of the executed operation records what the broker actually affected, and that number is the number of record. The bulk cap is enforced on the server, because a cap enforced only in the browser is not a cap.

The confirmation is where we changed our mind. We began with typing the resource's name. It failed as a pattern: names are long, operators paste them, and "delete 37 queues" has no name to type. [ADR-0186](/reference/adr/0186-destructive-actions-are-confirmed-by-press-and-hold) replaced it:

- The button fills while it is held and acts only when full, after 1.5 seconds. A click, a double click or an early release does nothing.
- The button names the action and its count, such as "Delete 37 queues".
- Focus starts on Cancel, so the held button is never the first thing a keyboard user reaches.

What the guard has to stop is a click that was not meant. A hold stops that without asking the operator to retype what they already know.

## Lesson 3: write the audit row before the broker call

Our original rule wrote the audit row in the same transaction as the command. That was wrong. A broker is not part of your database transaction. If the process stops after one node of a fan-out has changed state, the transaction rolls back and the audit row disappears. The broker is changed and the trail says nothing happened. It also held a database connection open across N nodes of broker calls.

[ADR-0078](/reference/adr/0078-audit-row-commits-before-the-broker-call) commits the pending audit row in its own transaction before any broker call, then records the outcome (success, failure, or failure with the partial count) in a second transaction. If the caller's transaction rolls back before an outcome is recorded, the row is marked failed with that reason, so a pending row never outlives an action that did not happen.

## Lesson 4: never trust config for high availability state

A live and backup pair in Artemis share one NodeID. Which of the two is serving is a fact about the running brokers, not about `broker.xml`, so Rahdar polls the `Active` attribute on every node instead of reading the configuration ([ADR-0002](/reference/adr/0002-broker-transport-and-capability-model)).

Our first version then made a second mistake. It raised a critical split-brain alert when two nodes in a pair both reported `Active=true`. Each node is read in its own HTTP call, a few seconds apart, so during a planned failover one sample can still say active while the next node's later sample also says active, though the two were never live at the same instant. The rule paged on routine maintenance, and a monitor that cries wolf gets muted.

[ADR-0012](/reference/adr/0012-corroborated-split-brain) requires corroborated evidence. Two active nodes in the same sampling cycle is *suspected*, shown as "checking". It becomes *critical* only when the suspicion holds on the current cycle and the one before. Real detection takes about two cycles. That is well inside human response time, and the alert means something when it fires. The [high availability guide](/guide/high-availability) lists every state a pair can show in words, from "Live, serving" to "Split brain" and "Unreachable".

## Lesson 5: an estimate is labelled, and unknown is never zero

A number that is wrong in the comforting direction is the worst kind. A blank cell, a dash and a 0 all tell an operator to look elsewhere. If the truth is "we could not read it", the console has sent them away from the problem.

So every count carries its accuracy: exact, estimate, or unavailable with a reason ([ADR-0216](/reference/adr/0216-the-kafka-namespace-its-operations-and-permissions)). A Kafka group's backlog is an estimate by construction, because the end offsets are read at a different moment than the committed offsets, and offsets can hold no record. We wrote that case up on its own in [Your Kafka consumer lag is an estimate](/blog/2026-12-kafka-consumer-lag-is-an-estimate).

The rule scales up. The estate Dashboard sums every cluster you may read:

![The lower half of the Dashboard: messages a second and messages waiting over the last hour, both with a mark where artemis-b2 stopped answering and the gap between what arrives and what leaves filled in, over the other backlogs and what happened when.](/blog/2026-12-lessons-building-a-broker-neutral-console/dashboard-trends-light.webp)

The backlog reads `≥ 88,616`, because one node gives no answer, and the mark beside its title says that part of it is an estimate. The chart of messages a second says "2 of 4 clusters", and the mark names the ones whose system reports no rate. A sum is only as exact as its least exact term, and the chart names those terms. Rahdar shows this on one screen. It is open source, and a star on [GitHub](https://github.com/sudoitir/rahdar) helps other operators find it.

The same rule covers previews. [ADR-0221](/reference/adr/0221-a-log-purge-preview-asks-the-driver) records that a count the driver does not report is unavailable, never zero, and the purge is then not offered.

## Lesson 6: hide what a cluster cannot do, and say why

Several of our screens were written for Artemis and listed for every cluster. On a Kafka cluster, which is reached by bootstrap servers and has no management URL, they showed Artemis wording such as "Management URL: None set", an empty page, or a link to a page that answers not-found. An operator reads an empty page as a product that cannot do the job, and a page that cannot work as a lie.

[ADR-0222](/reference/adr/0222-a-view-is-listed-only-where-its-system-has-what-it-shows) decided that a view is listed only where its system has what it shows. The rail, the command palette and the keyboard shortcuts leave it out, and the route answers not-found, as the API does. The honest half is that nothing is silently missing: the [supported versions and features](/guide/supported-versions#features-by-system) page lists each feature by system, and a cluster whose version cannot do something says why. A Kafka 2.8 cluster cannot list transactions, because that needs Kafka 3.0 (KIP-664), and the capability says so.

| Feature | Kafka | RabbitMQ | Artemis | ActiveMQ Classic |
| --- | --- | --- | --- | --- |
| Offset reset | Yes | No | No | No |
| Transactions | Yes | No | No | No |
| Message capture | No | Yes, on queues with a binding | Yes | Yes, with queue mirroring on |
| Broker configuration | No | No | Yes | No |

Two limits keep this honest. A view that applies to every system but has nothing to show on one keeps its empty state and is not hidden. A capability that the system lacks but the operator could add stays in its view, disabled, with the reason.

## Lesson 7: one vocabulary for every broker, through an open SDK

Rahdar began as an Artemis console, and Artemis reached into every layer: 18 classes imported its client, 13 modules sent raw MBean operation strings, and Rahdar ran its own connection pool and TLS factory. A second broker built that way means a second copy of each layer.

[ADR-0203](/reference/adr/0203-rahdar-reaches-every-broker-through-openbroker) moved all of it behind OpenBroker, a separate public, framework-free Java SDK with one vocabulary for every broker: resources by class and kind, standard attributes and metric keys, operations with previews, a message model, and a driver interface with a conformance kit. Architecture rules hold that no broker client package appears in Rahdar's main code. A new system is a new driver in OpenBroker plus, where it has features of its own, a module in Rahdar. The shared features, the schema and the REST surface need no change.

![The Flow page of an Artemis cluster: the layers to show, and the graph from producers through destinations to the subscriptions they route to, each route labelled with its rate and each subscription without a consumer in red.](/blog/2026-12-lessons-building-a-broker-neutral-console/flow-light.webp)

The words in this capture, Destinations and Subscriptions, are the shared vocabulary rather than the nouns of one broker. The cost is real, and the ADR lists it: Rahdar's release now depends on an OpenBroker release, so a driver bug blocks Rahdar until a patch release is published.

## Try it

Rahdar runs from one Docker Compose file in a few minutes, described in the [quickstart](/guide/quickstart). The [guide](/guide/) covers each screen, every decision above is in the [ADR reference](/reference/adr/), and [supported versions](/guide/supported-versions) says what your cluster can do.

## Questions about building a broker console

### What makes a good operations console for message brokers?

It stays inside a bounded load on the broker, labels every number by how far it can be trusted, and makes irreversible actions previewable and slow to confirm. It also records what it did before it does it. Features should match what the connected system can really do.

### How do you stop a broker console from overloading the broker?

Batch reads so that one request covers a whole node, poll in tiers instead of all at once, and enforce a rate limit inside the client that sends the requests. A limit at each call site is bypassed by the next caller that forgets it.

### Why press and hold instead of typing the resource name?

Typing guards one resource well and fails for runs such as "delete 37 queues", where there is no single name. Operators also paste names, which turns the guard into a form. A hold on a button that names the action and its count stops an unintended click without asking for more typing.

### Is Rahdar open source?

Yes. Rahdar and the OpenBroker SDK it uses are both Apache-2.0 and live under [github.com/sudoitir](https://github.com/sudoitir/rahdar).

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
