---
title: "Kafka ACLs and hidden topics: why lists look complete"
description: "Kafka leaves out what an account may not describe and reports no error. Each ACL removed in turn on Kafka 4.4: what vanished, what failed, what to grant."
date: 2026-12-31
author: Mahdi Amirabdollahi
tags:
  - kafka
  - acl
  - security
  - operations
image: /blog/kafka-acl-hidden-topics/lag-with-a-hidden-topic.webp
---

# Kafka ACLs and hidden topics: why lists look complete

When a Kafka account may not describe a topic, a group or a transactional ID, the broker leaves it out of the list and returns no error. The list is short, or empty, and the command exits with 0. To see everything, a monitoring account needs `Describe` on every topic, every group, every transactional ID and the cluster.

A row missing from a topic list does little harm. The same rule also shortens a consumer group's lag, and it can leave a consumer running forever with nothing to read.

I tested this on 24 December 2026 on one `apache/kafka:4.4.0` broker with the `StandardAuthorizer` and no ACL for anyone at the start. I gave each account the rights it needs, then took them away one at a time. The outputs are trimmed.

## What each client needs

| Client | Rights | Error when one is missing |
| --- | --- | --- |
| Producer | `Write` on the topic | `TopicAuthorizationException` |
| Idempotent producer, the default | The same | The same, with one exception below |
| Transactional producer | `Write` on the topic and on the transactional ID | `TransactionalIdAuthorizationException` from `initTransactions` |
| The same, committing consumer offsets | Also `Read` on the group and on the source topic | `GroupAuthorizationException`, or a plain `KafkaException` for the topic |
| Consumer group | `Read` on the topic and on the group | `TopicAuthorizationException` or `GroupAuthorizationException` |
| Share group | `Read` on the topic and on the group | The same two |
| Monitoring | `Describe` on topics, groups, transactional IDs and the cluster, `DescribeConfigs` on topics and the cluster | Often none |

`Read` and `Write` include `Describe`, so an application does not need it as well. On a group, `Describe` instead of `Read` is not enough: both the consumer and the share consumer were refused.

Three errors point the wrong way:

- An idempotent producer that has `Describe` on the topic but no `Write` on any topic fails with `ClusterAuthorizationException: Cluster authorization failed.` The fix is `Write` on the topic. Since [KIP-679](https://cwiki.apache.org/confluence/display/KAFKA/KIP-679%3A+Producer+will+enable+the+strongest+delivery+guarantee+by+default), in Kafka 2.8, the old `IdempotentWrite` right is not needed.
- A producer with `Write` on a topic that does not exist yet gets `Not authorized to access topics: [newtopic]`. It lacks `Create`.
- A transaction that commits offsets without `Read` on the source topic reports `Unexpected error in TxnOffsetCommitResponse: Topic authorization failed.` and does not name the topic.

So applications mostly fail loudly. Monitoring accounts do not.

## What a missing right hides

| Missing right | What silently disappears | Line in the broker's authorizer log |
| --- | --- | --- |
| `Describe` on a topic | The topic, in `kafka-topics.sh --list` and `kafka-get-offsets.sh` | None for the list |
| | Its rows in a consumer group's or share group's lag | Yes |
| | Its partitions in `kafka-transactions.sh describe` | Yes |
| | The topic, for a consumer that subscribes by pattern | None |
| `Describe` on a group, without `Describe` on the cluster | The group, in every group list | None |
| `Describe` on a transactional ID | The transaction, in `kafka-transactions.sh list` | One for each hidden ID |

The log column is for the logging configuration in the image, which writes denied requests to `kafka-authorizer.log`. Nothing is written when a topic or a group is dropped from a list, so searching that log will not tell you that a list was short.

The other rights fail with an error. Without `Describe` on the cluster, `kafka-acls.sh --list`, `kafka-log-dirs.sh`, `kafka-metadata-quorum.sh` and `kafka-reassign-partitions.sh --list` answer `ClusterAuthorizationException`. Without `DescribeConfigs` on a topic, `kafka-topics.sh --describe` fails as a whole, although the account may describe the topic.

## The lag that lost a row

The group `billing` reads two topics. With all the rights:

```bash
kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --command-config mon.properties --describe --group billing
```

```text
GROUP    TOPIC    PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
billing  orders   0          5               20              15
billing  payroll  0          5               11              6
```

Then I replaced `Describe` on every topic with `Describe` on `orders` only, and ran the same command:

```text
GROUP    TOPIC    PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
billing  orders   0          5               20              15
```

![The same kafka-consumer-groups command before and after the account loses Describe on the topic payroll: first two rows with a lag of 15 and 6, then one row with a lag of 15, exit code 0 both times](/blog/kafka-acl-hidden-topics/lag-with-a-hidden-topic.webp)

The total lag went from 21 to 15, with no error. Do not rely on the exit code: this tool also ends with 0 when it is refused outright. A lag exporter using the same Admin API call, `listConsumerGroupOffsets`, gets the same shortened answer. If `payroll` is the topic that is stuck, the alert stays quiet. What the number itself means is in [Kafka consumer lag is an estimate](/blog/2026-12-kafka-consumer-lag-is-an-estimate).

A share group lost its row in the same way. So did an open transaction that had written to both topics, first without `Describe` on `payroll` and then with it:

```text
TransactionalId  TransactionState  TopicPartitions
settle-1         Ongoing           orders-0
settle-1         Ongoing           payroll-0,orders-0
```

One case does fail. For a group on the newer `consumer` rebalance protocol with a live member assigned to a hidden topic, describing the group gave an error:

```text
TopicAuthorizationException: The group has described topic(s) that the client is not authorized to describe.
```

A live group on the classic protocol gave no such error. Its member still listed `payroll-0` in the assignment, while the offsets of `payroll` were missing.

## A pattern subscription that reads nothing

A consumer that names a topic it may not read stops with `TopicAuthorizationException`. A consumer that subscribes by pattern does not. This account had `Read` on the group and on `orders`, and nothing on `payroll`:

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --command-config cons.properties --include 'payr.*' \
  --group reports --from-beginning --timeout-ms 8000
```

```text
org.apache.kafka.common.errors.TimeoutException
Processed a total of 0 messages
```

The timeout is there only because I set one. A service without it keeps polling, joins its group, and looks healthy. The authorizer log had no line either. After `Read` on `payroll` was granted, the same command read 10 records.

I saw the same on the classic and the `consumer` protocol, and with the pattern evaluated by the broker. With `orders|payroll` it read `orders` and never mentioned the other. If the account has `Describe` but not `Read` on a matching topic, the consumer does fail, and names it.

## When does not exist means not allowed

Ask for a hidden topic by name and two of the tools deny that it exists:

```text
$ kafka-topics.sh ... --describe --topic payroll
Error while executing topic command : Topic 'payroll' does not exist as expected

$ kafka-configs.sh ... --describe --topic payroll
The topic 'payroll' doesn't exist and doesn't have dynamic config.
```

The broker had not said that. Through the Admin API, `describeTopics` returns `TopicAuthorizationException` for `payroll`, and exactly the same for a name that nobody uses. That is reasonable, since the broker should not confirm a name to someone who may not see it. But do not create or delete anything because a tool says a topic is missing. The same care applies to the list of groups you check [before deleting a topic](/blog/2026-12-delete-kafka-topic-safely).

## Describe on the cluster is not enough for groups

With `Describe` on the cluster, every group is listed, whatever the group rights are. The details are still refused:

```text
GroupAuthorizationException: FindCoordinator request for groupId `CoordinatorKey(idValue='billing', type=GROUP)` failed due to authorization failure
```

With `--all-groups` the command stopped at the first refusal and printed no group at all.

The reverse is the silent one. With `Describe` on the group `billing` alone and no `Describe` on the cluster, `--list` and `--all-groups` showed `billing` and no hint of the other groups.

## How to check your own account

Ask about a name that nobody uses. An account that may describe every topic learns that it does not exist. Any other account is refused.

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --command-config mon.properties --topic nobody-uses-this --partition 0 \
  --command-property allow.auto.create.topics=false --timeout-ms 3000 2>&1 \
  | grep -o 'nobody-uses-this=[A-Z_]*' | sort -u
```

| Answer | Meaning |
| --- | --- |
| `UNKNOWN_TOPIC_OR_PARTITION` | The account may describe topics in general |
| `TOPIC_AUTHORIZATION_FAILED` | The topic list may be short |

Keep `allow.auto.create.topics=false`, or the check could create the topic. For groups, run `kafka-consumer-groups.sh --describe --group nobody-uses-this` and look for `GroupIdNotFoundException` or `GroupAuthorizationException`. For transactions, `kafka-transactions.sh describe --transactional-id nobody-uses-this` says either that the ID could not be found or that authorization failed.

The check has a blind spot. With `Describe` allowed on every topic and denied on `payroll`, it still answered `UNKNOWN_TOPIC_OR_PARTITION`, and `payroll` was missing from the list.

An account with `Describe` on the cluster can also compare names. The log directories are not filtered by topic, so they showed `payroll` when the topic list did not:

```bash
kafka-log-dirs.sh --bootstrap-server localhost:9092 \
  --command-config mon.properties --describe \
  | grep -o '"partition":"[^"]*"' | cut -d'"' -f4 | sed 's/-[0-9]*$//' | sort -u
```

This works the other way too: `Describe` on the cluster reveals the names of all topics and groups. Do not give it to an account that must not know them.

## Commands to grant

For monitoring, these four gave complete lists in my test:

```bash
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --operation DescribeConfigs --topic '*'
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --group '*'
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --transactional-id '*'
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:mon --operation Describe --operation DescribeConfigs --cluster
```

None of them allows reading a message. Finding hanging transactions needs more: `describe-producers` and `find-hanging` were refused until the account had `Read` on the topics, and that does open the messages.

**Check `allow.everyone.if.no.acl.found` before you run them.** If it is `true`, topics and groups without an ACL are open to everyone, and the first rule on `'*'` ends that for all of them. I tried it on a second broker. After the topic command, a producer that had been writing to `orders` got `TopicAuthorizationException`, and another account's topic list became empty. After the group command, a consumer that had been reading got `GroupAuthorizationException`. On such a cluster, give the applications their own rules first.

For applications, the shortcuts cover the usual cases:

```bash
# producer, idempotent or not
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:app --producer --topic orders
# transactional producer
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:app --producer --topic orders --transactional-id tx1
# consumer group or share group
kafka-acls.sh --bootstrap-server localhost:9092 --command-config admin.properties \
  --add --allow-principal User:app --consumer --topic orders --group billing
```

`--producer` also grants `Create` on the topic. Use `--operation Write` if topics are created elsewhere. A transactional producer that commits consumer offsets needs the third command too. The full list of rights per request is in the [Kafka documentation](https://kafka.apache.org/44/security/authorization-and-acls/).

## What I did not test

Every test ran on a single 4.4.0 broker with SASL/PLAIN. I did not test older brokers, authorizers other than the `StandardAuthorizer`, managed services, Kafka Streams or Kafka Connect. The client results come from a small Java program on the 4.4.0 client, and other client libraries may word the errors differently.

## Where Rahdar stands

[Rahdar](https://github.com/sudoitir/rahdar) is an open-source console for Kafka, RabbitMQ, ActiveMQ Classic and Artemis. It asks the brokers about a name that nobody uses, like the check above, and puts a line over a list that may be short, with what to grant. It says "may", because an account that sees only what it was granted could still be seeing everything. The [Kafka guide](/guide/kafka#what-the-account-cannot-see) has the rights each list needs.

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
