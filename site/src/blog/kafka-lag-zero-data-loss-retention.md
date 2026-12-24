---
title: "Kafka lag is zero but messages are gone: retention tested"
description: "Retention can delete messages before a consumer reads them, and lag still returns to zero. Tested on Kafka 4.4: each reset policy, and how to detect the loss."
date: 2027-01-05
author: Mahdi Amirabdollahi
tags:
  - kafka
  - consumer-lag
  - retention
  - operations
image: /blog/kafka-lag-zero-data-loss-retention/lag-returns-to-zero.webp
---

# Kafka lag is zero and messages are gone: retention passing a consumer

Yes, a consumer group can show zero lag after losing messages. Lag is the end offset minus the committed offset, and neither number says whether the group read what lies between. When retention deletes records the group has not reached, the consumer jumps forward, commits the new position, and lag drops as if it had caught up. In my first test the group read 0 of 1,300 waiting messages and its lag went from 1,300 to 0.

I ran this on `apache/kafka:4.4.0` with a single broker on 24 December 2026. Retention was a minute or two and the broker checked it every 10 seconds instead of the default five minutes, so that a week's accident fits in a few minutes. Output is trimmed.

## What lag says before, during and after

A topic with two minutes of retention, and a group that reads with the console consumer:

```bash
kafka-topics.sh --bootstrap-server localhost:9092 --create --topic invoices \
  --partitions 1 --config retention.ms=120000 --config segment.ms=20000

kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic invoices --group mailer --timeout-ms 8000
```

The group had read 200 messages (that first run had `--from-beginning`) and stopped. I wrote 1,000 more, and 300 more about a minute later. Then retention took the first 1,200 records.

| Moment | Committed | Log start | Log end | LAG shown | Unread and still there |
| --- | --- | --- | --- | --- | --- |
| Before the deletion | 200 | 0 | 1500 | 1300 | 1300 |
| After the deletion, consumer still stopped | 200 | 1200 | 1500 | 1300 | 300 |
| After the consumer started again | 1500 | 1200 | 1500 | 0 | 300 |

Look at the second row. `kafka-consumer-groups.sh --describe` printed exactly the same line before and after the deletion. It has no column for the start of the log, so 1,000 messages that no longer existed still counted as lag.

Then I started the consumer again with the same command:

```text
Processed a total of 0 messages

GROUP   TOPIC     PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
mailer  invoices  0          1500            1500            0
```

The console consumer uses `auto.offset.reset=latest` unless told otherwise, which is also the default of the Java client. So the 1,000 deleted messages were not the only loss. The 300 that were still in the topic were skipped too. No warning about it appeared on the console.

## What auto.offset.reset does with the gap

Many people know this setting as "where a new group starts". It also decides what happens when the committed offset has been deleted. I put four groups at offset 500 of another topic, let retention move the log start to 1500 with the end at 1800, and started each with its own policy.

| `auto.offset.reset` | Messages read | Never read | Lag afterwards |
| --- | --- | --- | --- |
| `earliest` | 300 | 1000 | 0 |
| `latest` | 0 | 1300 | 0 |
| `by_duration:PT1H` | 300 | 1000 | 0 |
| `none` | 0, it stops with an exception | nothing skipped yet | 1300 |

`earliest` keeps what is left. It cannot bring back what was deleted, and its lag ends at the same zero. `by_duration` came in Kafka 4.0 and matched `earliest` here only because everything left was younger than an hour.

`none` is the only one that told anybody. The offset stays at 500, and a person decides what to do. The price is that a brand new group fails as well, with `NoOffsetForPartitionException`, until you set its first offset yourself.

## What the consumer logs

Two lines, both at `INFO`:

```text
09:43:41 INFO [Consumer clientId=g-latest, groupId=g-latest] Fetch position FetchPosition{offset=500, ...} is out of range for partition orders-0, resetting offset
09:43:41 INFO [Consumer clientId=g-latest, groupId=g-latest] Resetting offset for partition orders-0 to position FetchPosition{offset=1800, ...}.
```

The two offsets are the size of the jump: 1800 minus 500. If your application sets `org.apache.kafka` to `WARN` to quiet the client, you will not see them. One of my consumers jumped 11 times in a row and its log had no line at `WARN` or `ERROR`. I got the same messages with `group.protocol=classic` and `group.protocol=consumer`.

With `none` the poll throws:

```text
org.apache.kafka.clients.consumer.OffsetOutOfRangeException: Fetch position FetchPosition{offset=500, ...} is out of range for partition orders-0
```

## A running consumer loses messages too

A consumer does not have to be stopped for this. I produced 200 messages a second into a topic with one minute of retention and gave each group a consumer that took 20 ms per message, so it managed about 49 a second. After four minutes the producer stopped.

![Two charts over almost six minutes. The lag of the earliest group climbs to about 16 thousand, moves between 14 and 17 thousand, then falls to zero after the producer stops. The lag of the latest group climbs to the same height, drops to almost zero, climbs again and drops again. Below, the messages never read rise in steps to 32,675 for earliest and 33,158 for latest](/blog/kafka-lag-zero-data-loss-retention/lag-returns-to-zero.webp)

Both groups ended at lag 0. Of 48,010 messages, `earliest` read 15,335 and `latest` 14,852.

The two lag curves look nothing alike:

- **`earliest`: lag stops growing.** It moved between about 14,400 and 16,800 for two minutes. That looks like a consumer that is slow but holding on. It was losing about 3,000 messages every 20 seconds, because retention removed them as fast as the backlog grew.
- **`latest`: lag falls off a cliff.** From 16,603 to 814 between two samples five seconds apart. On a dashboard this is a consumer that recovered.

For `latest`, an alert on high lag would have cleared itself at the very moment 16,580 messages were skipped.

## How to see it coming

Compare the group's position with time, not with the end of the log. `kafka-get-offsets.sh` accepts a timestamp and answers with the first offset at or after it. Ask for the point that retention will reach in a minute:

```bash
retention=120000   # retention.ms of the topic
notice=60000       # warn this long before deletion
cutoff=$(( $(date +%s) * 1000 - retention + notice ))

kafka-get-offsets.sh --bootstrap-server localhost:9092 --topic invoices --time $cutoff
kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group mailer
```

```text
invoices:0:1200

GROUP   TOPIC     PARTITION  CURRENT-OFFSET  LOG-END-OFFSET  LAG
mailer  invoices  0          200             1500            1300
```

Everything below offset 1200 was due within a minute and the group stood at 200, so 1,000 messages were about to go. In production, use a notice of hours or a day. Run it for all partitions, and mind three things:

- If the first command prints no line for a partition, no record is newer than the cutoff. Then the whole backlog is due.
- Kafka deletes a whole segment once its newest record is too old, so the real deletion comes later than this says. The active segment is not safe either. On a quiet topic with a single segment, Kafka rolled it and deleted all 100 records.
- It knows nothing about `retention.bytes`. A size limit can delete much younger records.

A running Java consumer has a metric for this: `records-lead`, the distance to the start of the log, with `records-lead-min` for the smallest. Do not rely on it alone. The client refreshes the distance to the log start only when it fetches, and in between the number climbs as the consumer reads. In the slow test it fell from 4,173 to 150, 17 seconds before the first jump. In a second run, with 30 seconds of retention, it still said 1,950 one second before the jump, when the log start had already passed the consumer.

## How to find it afterwards

**The consumer has not started again yet.** The committed offset is below the log start, and the difference is the loss. Do this within `offsets.retention.minutes`, seven days by default: a group that has been empty for longer loses its committed offset, and then there is nothing to compare.

```bash
b="--bootstrap-server localhost:9092"
kafka-get-offsets.sh $b --topic invoices --time earliest > /tmp/start
kafka-consumer-groups.sh $b --describe --group mailer 2>/dev/null |
awk 'NR==FNR { split($0, s, ":"); start[s[1] ":" s[2]] = s[3]; next }
  ($2 ":" $3) in start && $4 ~ /^[0-9]+$/ {
    gone = start[$2 ":" $3] - $4
    print $1, $2 ":" $3, "committed", $4, "log start", start[$2 ":" $3], "deleted unread", (gone > 0 ? gone : 0)
  }' /tmp/start -
```

```text
mailer invoices:0 committed 200 log start 1200 deleted unread 1000
```

Do not start the consumer now. Raise the retention first, so that the remaining records stay, then move the group to the first one that exists:

```bash
kafka-configs.sh --bootstrap-server localhost:9092 --alter \
  --entity-type topics --entity-name invoices --add-config retention.ms=604800000

kafka-consumer-groups.sh --bootstrap-server localhost:9092 \
  --group mailer --topic invoices:0 --reset-offsets --to-earliest --execute
```

I repeated the accident and did this. The same `latest` consumer then read the 300 remaining messages instead of none. Name only the partitions that lost messages, as `invoices:0` does here. In a dry run on a topic with two partitions, the bare topic name moved both back to the start, so a healthy partition would be read again. Set the retention back when it is done, and see [how to reset offsets safely](/blog/2026-12-reset-kafka-consumer-group-offsets-safely) for a group that matters.

For a running consumer, the same number is an upper bound. The client can still hold deleted records in its buffer, and mine kept reading for some seconds after the log start had passed its committed offset.

**The consumer has already moved on.** Lag and the current offsets say nothing any more. Three traces are left:

- The two `INFO` lines in the consumer log, if they were kept.
- The commit history in `__consumer_offsets`, until compaction removes it.
- The broker log, which names each deletion.

The commit history, for an account that may read that topic:

```bash
kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic __consumer_offsets --from-beginning --timeout-ms 8000 \
  --formatter org.apache.kafka.tools.consumer.OffsetsMessageFormatter 2>/dev/null \
| sed 's/}{"key"/}\n{"key"/g' | grep '"group":"mailer","topic":"invoices"'
```

```text
... "offset":200, ... "commitTimestamp":1798105966391 ...
... "offset":1500, ... "commitTimestamp":1798106130807 ...
```

From 200 to 1500 in one step, with 164 seconds between the commits. A fast consumer can make such a step honestly, so compare it with the broker log. These lines are from a second test topic:

```text
[2026-12-24 09:56:37,186] INFO [UnifiedLog partition=orders-0, dir=/tmp/kafka-logs] Incremented log start offset to 1000 due to segment deletion
[2026-12-24 09:56:37,195] INFO [UnifiedLog partition=orders-0, dir=/tmp/kafka-logs] Deleting segment LogSegment(baseOffset=0, ...) due to log retention time 20000ms breach based on the largest record timestamp in the segment
```

If the log start passed the old commit before the new one was made, those records were never read by this group. A gap check in your own code is weaker than it sounds: mine reported 29,970 missing messages, but 2,705 more went at the very end and no later message arrived to reveal them. Compaction and transaction markers also leave gaps that are no loss.

## What I would set

- `auto.offset.reset=none` where a skipped message costs money, with a runbook for the exception. Otherwise `earliest`, if the consumer can handle a message twice. Choose `latest` only where old messages have no value.
- Retention longer than your longest realistic outage plus the time to catch up. A long weekend is a good test.
- `INFO` for `org.apache.kafka.clients.consumer.internals`, and an alert on `is out of range`.
- An alert on time left before deletion, next to the one on lag.

Apart from that dry run and the quiet topic, all of this is one broker, one partition and short retention. I did not test tiered storage, compacted topics, share groups or clients other than Java.

## Where Rahdar stands

[Rahdar](https://github.com/sudoitir/rahdar) is an open-source console for Kafka, RabbitMQ, ActiveMQ Classic and Artemis. Since release 2026.12.29 its Outlook page lists the groups whose unread messages retention has deleted, and those that will lose some within a day, or within a quarter of the retention when that is shorter. It asks about groups that are behind or losing messages once an hour, at most 200 per cluster each time, and about the others once a day. Kafka Streams groups are not checked, and a group that lost messages and moved on between two reads is not listed. [Why lag is only an estimate](/blog/2026-12-kafka-consumer-lag-is-an-estimate) covers the number itself, and the [Kafka guide](/guide/kafka) the rest.

<small>Apache Kafka, Apache ActiveMQ Artemis and RabbitMQ are trademarks of their respective owners. Rahdar is not affiliated with or endorsed by them.</small>
