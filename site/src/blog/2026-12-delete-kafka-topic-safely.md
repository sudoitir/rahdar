---
title: "How to delete a Kafka topic safely, and what it breaks"
description: "Delete a Kafka topic without a 3 a.m. surprise: check who still reads it, estimate what you lose, stop auto-create bringing it back, then preview first."
date: 2026-12-12
author: Mahdi Amirabdollahi
image: /blog/2026-12-delete-kafka-topic-safely/kafka-group-light.webp
tags:
  - kafka
  - topics
  - operations
  - safety
---

# How to delete a Kafka topic safely, and what it breaks

Deleting a Kafka topic is one command, and that is exactly why it shows up in so many incident reviews. `kafka-topics.sh --delete` does not ask whether anyone still reads the topic, how much data is in it, or whether you meant `orders-v2` and typed `orders`. It returns almost at once, the deletion finishes in the background, and there is no undo.

This post is the checklist we wish every team had before running that command, followed by how Rahdar, an open-source console for Kafka, RabbitMQ and ActiveMQ Artemis, turns the same checks into a preview you cannot skip.

**TL;DR**

- Before deleting, find every consumer group with offsets on the topic and every producer still writing to it. A topic that looks unused often is not.
- Estimate what you lose: per partition, the end offset minus the log start offset. On compacted or transactional topics this overcounts, so call it an estimate.
- Kafka removes the groups' committed offsets for a deleted topic. If a producer keeps writing and `auto.create.topics.enable` is on (the default), the topic comes back, empty, and those consumers start again from their reset policy.
- Make the delete conditional on what you checked. In Rahdar the delete runs only against the preview's `etag`, so a topic that was recreated or grew partitions in between is refused.

## What the command does {#what-the-command-does}

The documented way is:

~~~bash
bin/kafka-topics.sh --bootstrap-server localhost:9092 --delete --topic my_topic_name
~~~

The broker accepts it when `delete.topic.enable` is `true`, which has been the default for years, and rejects it explicitly when it is `false`. That setting is your only built-in brake, and most clusters have it released. After the request, the controller removes the partitions from every broker, and the log segments go with them. The records are gone. There is no trash folder.

Two side effects are easy to miss, and both are in Kafka's own broker documentation:

- **Committed offsets go too.** The description of `offsets.retention.minutes` says that when a topic is deleted, any group's committed offsets for that topic are deleted once the metadata update propagates, without waiting for retention. That sentence is in the current docs, but the behaviour is older: on a ZooKeeper-mode 2.8 cluster the broker passes the deleted partitions from its metadata update to the group coordinator, which removes their offsets from every group (`GroupCoordinator.handleDeletedPartitions` in Kafka's source), and Kafka 3.9 does the same through `onPartitionsDeleted`. For a moment after the delete, until every broker has the update, a group can still show its old offsets.
- **Auto-create can undo your intent.** `auto.create.topics.enable` defaults to `true`. A producer or consumer that still asks for the topic can bring it back with the broker's default partition count and settings, which are rarely the ones the original had.

Put together, the 3 a.m. version goes like this: a "dead" topic is deleted, a forgotten service still produces to it, the topic reappears with default settings, and a consumer that lost its offsets starts again from `auto.offset.reset`, either reprocessing nothing or everything, depending on how it was configured years ago.

## A checklist before you delete {#a-checklist-before-you-delete}

### 1. Find who still reads it {#1-find-who-still-reads-it}

List the groups, describe each one, and keep the lines for the topic:

~~~bash
for g in $(bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --list); do
  bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group "$g"
done | grep -w my_topic_name
~~~

![A Kafka consumer group's page: type, state, members, and every partition with its lag, committed offset and end offset, the slowest first.](/blog/2026-12-delete-kafka-topic-safely/kafka-group-light.webp)

Every line is a group with a committed offset on a partition of the topic. A group with no active members can still be a batch job that runs once a week. Ask before you assume.

### 2. Find who still writes to it {#2-find-who-still-writes-to-it}

Kafka has no "list producers of a topic" command that covers every case. Look at whether the end offsets still move, at the broker's per-topic messages-in rate if you scrape broker metrics, and at your service catalogue. If the end offsets moved in the last hour, somebody is writing.

### 3. Estimate what you lose {#3-estimate-what-you-lose}

For each partition, the records still held are roughly the end offset minus the log start offset. Sum them. On a compacted topic, or one that carries transaction markers, offsets are not records, so the sum is an upper bound. Write it down anyway: "about 4.2 million records" in a change request is a very different conversation from "a topic".

### 4. Stop it coming back {#4-stop-it-coming-back}

Stop the producers first. If you cannot be sure you found them all, deny writes with an ACL before you delete, so a straggler fails loudly instead of recreating the topic. If your clusters still allow auto-create, this is a good week to decide whether they should.

### 5. Delete the topic you checked, not its successor {#5-delete-the-topic-you-checked-not-its-successor}

Between your checks and the delete, the world can change: someone recreates the topic for a test, or adds partitions. A plain delete does not care. The fix is to make the delete conditional on what you saw, which the CLI cannot do and an API can.

## The same checklist as a preview {#the-same-checklist-as-a-preview}

In Rahdar, **Delete topic** sits in a topic's row menu and needs the `destination:delete` permission. Without it, the entry stays visible and disabled, with the reason. Choosing it opens a preview before any button can be pressed. The preview comes from the broker, through [OpenBroker](/blog/2026-12-one-java-api-for-kafka-rabbitmq-and-artemis)'s Kafka driver, and says three things in words:

- the groups that still have offsets on the topic, by name (or that there are none), and that Kafka deletes those offsets with the topic, so each group starts from its reset policy if the topic comes back;
- about how many records the topic holds, computed per partition as end offset minus log start and labelled an estimate;
- what the operation is about to do.

An internal topic, one whose name starts with `__` or that the cluster marks internal, is refused before anything is sent.

The confirm button names the stakes, for example **Delete orders, about 4,180,000 records**, and it is pressed and held, not clicked. A held button cannot be hit by the reflex that clears dialogs.

When you confirm, three checks run on the server, in order:

1. **The etag.** The preview's etag is the topic's id plus its partition count. A topic that was deleted and recreated under the same name, or that gained partitions, no longer matches, and the delete is refused as stale. A commit by some group does not change it, so a busy topic does not make every delete stale.
2. **The fingerprint.** If the list of groups or the record estimate changed since the preview, the delete is refused with "The groups or the record estimate changed since the preview. Preview again."
3. **The safety cap.** An estimate above the installation's bulk cap is refused unless the operator deliberately overrides it, and the button says so. The audit records the override.

Where an approval gate is on, the delete is then held until a second person approves it, and the checks run again when it is released.

### The audit row {#the-audit-row}

Every delete writes a `DELETE_TOPIC` audit event before the broker is called and finishes it with the outcome. It carries the groups that had offsets, the estimate and its accuracy, the partition count and whether the cap was overridden. Six months later, "who deleted `orders` and did they know billing still read it" has an answer.

### From a script {#from-a-script}

The UI is built on the same HTTP API you can call, so a decommissioning script gets the same protection:

~~~bash
# 1. Preview: groups, estimate, etag and fingerprint. Changes nothing.
curl -s -X POST -H "Authorization: Bearer $RAHDAR_TOKEN" \
  "https://rahdar.example.com/api/v1/clusters/$CLUSTER/kafka/topics/orders:delete-preview"

# 2. Delete, but only the topic that was previewed.
curl -s -X POST -H "Authorization: Bearer $RAHDAR_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"etag":"<etag>","fingerprint":"<fingerprint>"}' \
  "https://rahdar.example.com/api/v1/clusters/$CLUSTER/kafka/topics/orders:delete"
~~~

The full API is described in the [API guide](/guide/api). An AI assistant connected over [Rahdar's MCP server](/blog/2026-12-kafka-mcp-server-for-claude-and-cursor) is held to the same preview and gate.

## When the CLI is still the right tool {#when-the-cli-is-still-the-right-tool}

On a laptop cluster, in CI, or in a test environment you rebuild every night, all of this is ceremony and `kafka-topics.sh --delete` is fine. The checklist earns its keep on shared clusters, where the person deleting is rarely the person who knows every reader.

It is also worth knowing what no tool can do for you. A preview names groups that have committed offsets; it cannot name a consumer that reads without committing, or a producer that has not written yet today. Talk to the owners.

## Related reading {#related-reading}

- [Reset Kafka consumer group offsets safely](/blog/2026-12-reset-kafka-consumer-group-offsets-safely), the same preview and hold for moving a group.
- [Why Kafka consumer lag is an estimate](/blog/2026-12-kafka-consumer-lag-is-an-estimate), the arithmetic behind the record count.
- [acks=all and min.insync.replicas](/blog/2026-12-kafka-durability-acks-min-insync-replicas), what protects the records of the topics you keep.
- The [Kafka guide](/guide/kafka) for topics, groups, ACLs and transactions in Rahdar.

Rahdar is open source under Apache-2.0 and starts from one compose file: the [quickstart](/guide/quickstart) takes a few minutes. If this checklist saved you a bad night, a star on [GitHub](https://github.com/sudoitir/rahdar) helps other operators find it.
