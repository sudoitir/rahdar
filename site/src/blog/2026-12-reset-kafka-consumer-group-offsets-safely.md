---
title: "Reset Kafka consumer group offsets safely: a checklist"
description: "Reset Kafka consumer group offsets to earliest, latest, a timestamp or an offset: stop the group, dry-run every partition, then execute. With a checklist."
date: 2026-12-07
author: Mahdi Amirabdollahi
image: /blog/2026-12-reset-kafka-consumer-group-offsets-safely/offset-reset-light.webp
tags:
  - kafka
  - consumer-groups
  - offsets
  - operations
---

# Reset Kafka consumer group offsets safely: a checklist

To reset Kafka consumer group offsets safely, stop every consumer in the group, run `kafka-consumer-groups.sh --reset-offsets` with `--dry-run` and read the planned offset of each partition, and only then run it again with `--execute`. The group must be empty, because the broker refuses to change the offsets of a group that has live members. The rest of this post covers the ways to say where the group should resume, what goes wrong, and a checklist you can paste into a runbook. It ends with how Rahdar, an open-source operations console for Apache Kafka, RabbitMQ and Apache ActiveMQ Artemis, does the same thing with a per-partition preview.

## What a reset changes, and what it does not

A consumer group stores one number per partition it reads: the offset of the next record it will fetch, kept in the internal `__consumer_offsets` topic. Resetting the group rewrites those numbers. Nothing else moves. No record is deleted, no record is re-sent, and the topic's data is untouched. The consumers read from the new position the next time they start and ask the broker where to resume.

That is why a reset is cheap to run and expensive to get wrong. Moving the offset forward makes the group skip records for good, as far as that group is concerned. Moving it back makes the group process records it already processed.

## Why the group has to be empty

The group coordinator on the broker owns a group's committed offsets while the group has members. A running consumer commits its own position every few seconds, and when it rebalances it reads the committed value again. If an operator rewrote the offsets under a live consumer, the next commit would overwrite the reset, or the consumer would carry on from its in-memory position and ignore it.

So Kafka refuses. `kafka-consumer-groups.sh` fails with an error saying the assignments can only be reset if the group is inactive, and names the current state, for example `Stable`. A group in state `Empty` (no members) can be reset. A group in `Stable`, `PreparingRebalance` or `CompletingRebalance` cannot.

In practice, "empty" means you stopped the application: scaled the deployment to zero, or stopped the processes. Waiting for the group to show `Empty` is part of the procedure. A member that has crashed but not yet timed out still counts until its session timeout passes.

## The ways to choose where to resume

`--reset-offsets` takes exactly one of these. The target is picked per partition.

| Option | Where each partition moves | Typical use |
| --- | --- | --- |
| `--to-earliest` | The first offset still in the log | Reprocess everything the topic still holds |
| `--to-latest` | The end of the log | Skip a backlog you will never process |
| `--to-datetime 2026-12-07T09:30:00.000` | The earliest offset whose record timestamp is at or after that time | Replay from the start of an incident |
| `--by-duration PT2H` | Same as datetime, counted back from now | Replay the last two hours |
| `--shift-by -500` | The current offset plus or minus N | Replay or skip a fixed number of records per partition |
| `--to-offset 1200` | One exact offset on every selected partition | A known good position |

Two more exist and are used less: `--to-current` (rewrite the committed offsets as they are) and `--from-file` (a CSV of topic, partition and offset, for different targets per partition).

Some behaviours that surprise people:

- **Earliest means earliest still retained.** If retention has deleted the first million records, `--to-earliest` moves to the first record that exists today, not to offset 0.
- **A timestamp with no later record moves to the end of the log.** The lookup finds the first record at or after the time. If every record is older, there is nothing to find, and the partition lands on the end offset.
- **`--to-offset` applies one number to every selected partition.** Offsets are per partition, so one value across a multi-partition topic rarely means the same thing on each. Use it for a single partition (`--topic orders:3`) or use `--from-file`.
- **Timestamps are record timestamps.** Depending on the topic's `message.timestamp.type`, that is the producer's create time or the broker's log append time. Check which before you trust a datetime reset.

## The classic flow with kafka-consumer-groups.sh

Always preview first. Without `--execute`, the tool plans and prints the result and changes nothing, and `--dry-run` says so explicitly:

```bash
kafka-consumer-groups.sh --bootstrap-server broker1:9092 \
  --group analytics --topic orders \
  --reset-offsets --to-datetime 2026-12-07T09:30:00.000 \
  --dry-run
```

The output lists each partition with its new offset. Read it. Compare it with the current state from `--describe`. When the plan is what you meant, repeat the same command with `--execute` in place of `--dry-run`:

```bash
kafka-consumer-groups.sh --bootstrap-server broker1:9092 \
  --group analytics --topic orders \
  --reset-offsets --to-datetime 2026-12-07T09:30:00.000 \
  --execute
```

Add `--export` to the dry run to get the plan as CSV. Keep that file: it is the input for `--from-file`, and the way back if you saved the "before" state the same way.

The weakness of this flow is that the preview and the execute are two separate commands typed by a person, often at night. Nothing ties the second to the first. Between them a consumer may have restarted, or the retyped command may differ by a topic name.

## What goes wrong

**Resetting the wrong topic or the wrong group.** Omit `--topic` and use `--all-topics` by habit, and every topic the group reads moves. Reset `analytics` when you meant `analytics-eu`, and a different team's pipeline replays. The dry run catches this only if you read it.

**Skipping data without noticing.** `--to-latest` is the right tool for a poisoned backlog and the wrong tool for a slow consumer. The records between the old and new offsets are never delivered to this group. There is no record of how many were skipped unless you computed it first.

**Reprocessing side effects.** A consumer that sends an email, charges a card or calls a payment API for each record will do it again on a replay. Idempotent writes survive a replay. Everything else needs a plan before the reset, not after.

**Resetting a group that is not really stopped.** The tool refuses an active group, but a deployment that restarts the pod on failure can start the consumer again between your dry run and your execute. The execute then fails because the group is no longer empty, and the consumer has already resumed from the old position.

**Forgetting where you were.** If you do not write down the committed offsets before the reset, you cannot undo it. Retention only makes this worse: a replay from a stale position may land on records that have been deleted.

**Forgetting that committed offsets expire.** A group with no members keeps its offsets for `offsets.retention.minutes` (seven days by default in recent Kafka versions). A group that stayed empty longer has no offsets at all, and the consumers fall back to `auto.offset.reset` when they start. That setting, not your reset, decides where they begin.

## Pre-flight checklist

Copy this into the runbook.

1. **Name the group and the topics.** Write them down. Prefer `--topic` over `--all-topics`.
2. **Stop the consumers.** Confirm the group state is `Empty` with `kafka-consumer-groups.sh --describe --state`, not by trusting the deploy tool.
3. **Save the current offsets.** Run `--describe` and keep the output, or run the reset with `--export` and keep the CSV.
4. **Decide what a replay costs.** List the side effects of the consumer and whether each is idempotent.
5. **Check retention.** For a datetime or earliest reset, confirm the target is still in the log.
6. **Run `--dry-run`.** Read each partition: current, planned, and the difference.
7. **Run `--execute` with the same arguments.** Copy the command, do not retype it.
8. **Describe the group again.** Confirm the committed offsets are the planned ones before starting the consumers.
9. **Start one consumer first.** Watch it process, then scale up.

## How Rahdar does it

Rahdar is a web console, so the preview, the safety checks and the record of what happened are one flow instead of a runbook. Open the group, choose **Reset offsets…** (it needs the `subscription:seek` permission), pick the topics and where to move: the earliest offset, the latest, a time, or an offset. The full description is in the [Kafka guide](/guide/kafka#reset-offsets).

What the reset would do appears at once, and nothing has changed yet. Every partition shows where it is now, where it would move to, how many records the group would skip when the move is forward, and how many it would read again when it is backward.

![The preview of an offset reset on a Kafka consumer group: each partition with its current offset, the offset it would move to, and the records it would skip or read again](/blog/2026-12-reset-kafka-consumer-group-offsets-safely/offset-reset-light.webp)

The two columns that matter are the skipped and re-read counts. In the command line flow you subtract two offsets in your head. Here the number that tells you how much a mistake would cost is already on the screen, per partition, before anything is armed.

The rest of the flow follows from the checklist above:

- **Only an empty group can be reset.** A group that still has members, or is rebalancing, names its members, and the reset is offered once they have left. A share group has no offsets to reset, so **Reset offsets…** is disabled for it, with the reason.
- **The reset runs against the state the preview read.** If the group changed since, for example a member joined or an offset moved, nothing moves and you see what the reset would do now. That closes the gap between the dry run and the execute.
- **An out-of-range offset is refused**, and the message names the partition.
- **You confirm by pressing and holding a button** that names the number of partitions, not by clicking OK.
- **It can need a second person.** Where an [approval policy](/guide/approvals) covers it, the reset waits for approval and checks the group again when it runs.
- **Every reset is audited** with the offsets before and after, and **Put it back** on its page under **Operations** moves each partition to the offset it had.

Rahdar shows this per partition on one screen, and it is open source. A star on [GitHub](https://github.com/sudoitir/rahdar) helps other operators find it.

Before you reset, you usually want to see how far behind the group is and which partitions are slow. The group's page lists every partition with its committed offset, the end offset and the lag:

![A Kafka consumer group's page: type, state, members, and every partition with its lag, committed offset and end offset, the slowest first.](/blog/2026-12-reset-kafka-consumer-group-offsets-safely/kafka-group-light.webp)

Lag is itself a subtraction of two readings taken at different moments, so Rahdar marks it as an estimate. The reasons are in [Your Kafka consumer lag is an estimate](/blog/2026-12-kafka-consumer-lag-is-an-estimate), and they apply to the skip and re-read counts too: the end of a partition moves while you look at it.

Rahdar runs from one compose file, in a few minutes. The [quickstart](/guide/quickstart) takes you from nothing to a registered cluster.

## FAQ

### Can I reset offsets while consumers are running?

No. Kafka only resets the offsets of a group in an inactive state, one with no members. Stop the consumers first and check the group state is `Empty`. A tool that appears to allow it would be racing the consumers' own commits.

### How do I reset a consumer group to earliest or latest?

Use `--to-earliest` or `--to-latest` with `--reset-offsets`, `--group` and `--topic`, run it once with `--dry-run`, then with `--execute`. Earliest is the first offset still retained in the log, and latest is the end of the log. In Rahdar, choose the same two targets in **Reset offsets…** and read the preview.

### How do I reset a consumer group to a timestamp?

Use `--to-datetime` with a time in the form `2026-12-07T09:30:00.000`, or `--by-duration PT2H` to count back from now. Each partition moves to the earliest offset whose record timestamp is at or after that time. If a partition has no such record, it moves to the end of the log.

### How do I undo an offset reset?

Only if you saved the offsets before it. Reset again with `--from-file` and the saved CSV, or with `--to-offset` per partition. Rahdar records the offsets before and after in the audit event of every reset, and **Put it back** under **Operations** moves the group there again.

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
