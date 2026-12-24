---
title: Message search
seoTitle: "Search messages across all your clusters | Rahdar"
description: Search the messages of every Kafka, RabbitMQ, ActiveMQ Classic and Artemis cluster you may read in one SQL query, with its cost shown before it runs.
---

# Message search

Message search reads Kafka topics, RabbitMQ streams, ActiveMQ Classic queues and Artemis queues, across every cluster you may read, in one query. The message index and capture cover Artemis, ActiveMQ Classic and RabbitMQ. See [Features by system](/guide/supported-versions#features-by-system).

![Message search across every cluster: one query over everything named orders, what each cluster answered, the matches over time in a colour for each cluster, and the messages of Artemis and Kafka in one list with their text.](/img/readme/message-search-light.webp)

The question an operator arrives with is *"where did order 4471 go?"*. The brokers
cannot answer it. An Artemis or ActiveMQ selector sees message headers and application
properties, **not the body**, and works on one queue of one node at a time. Kafka and
RabbitMQ have no filter at all.

Message search answers it across every queue and topic of every cluster you may read:

```sql
SELECT * FROM * WHERE body->>'orderId' = '4471' LIMIT 50
```

## The page

Open it with **g** then **w**, or from **Message search** in the estate's menu. It is an estate page: it
is not inside one cluster. It has three zones. The query zone holds what you are asking, the results zone what
came back, and the inspector, which opens at the side, one message. While you write, the editor is large; after
you run, it folds to one line and the results fill the page.

The old address of a cluster's console, `/clusters/<id>/sql`, opens this page with that cluster named in the query.
The query is kept in the address fragment, so a link carries it. The fragment is never sent to the server. A
link opens the query for review and never runs it.

You need `message:read` on a cluster to search it. A cluster you can see and cannot read is listed in the scope bar
with the permission it needs, and is never searched. A cluster you cannot see does not exist for the query: naming it
gives the same error as a name that exists nowhere.

### Scope

The scope bar above the editor says what will be searched, from the query itself:

- **Clusters**: all of them, or the ones the query names with `cluster = 'prod-eu'`, `cluster IN (...)` or `system = 'kafka'`.
  Picking in the list writes the clause for you, and a clause you write updates the list. A `cluster` condition
  the list cannot express, such as one under `OR`, shows "Custom (set in query)".
- **Time**: a preset such as the last hour, or a range. It is written as a `timestamp` condition. Its meaning
  differs by system: the record time on Kafka, the JMS timestamp on Artemis and ActiveMQ Classic, and the stream
  time on RabbitMQ.

### Results

Each cluster reports through a chip above the grid: complete with its count, running with the number examined,
partial, failed, not searched with the cause (permission, budget, busy or revoked) or not supported. Failed and not
searched chips come first. A result is **Partial** when any cluster did not finish, and the page says which and why,
with **Retry failed**, which reads only the clusters that failed. A chip also filters the grid to its cluster.

Results use the same table as every other view. A row opens in the inspector, which can step to the next or
previous message with **j** and **k**. A `COUNT(*)` query with `GROUP BY` shows the groups, and a histogram of the
matched messages over time sits above the grid. Rows can be exported as CSV; a cell that begins with a formula
character is quoted so a spreadsheet does not run it.

## A real dialect, a small subset

`SELECT` only. One `FROM`. `WHERE`, `GROUP BY`, `ORDER BY`, `LIMIT`. No join, subquery, union or CTE, and no
mutation is expressible at all. The only aggregate is `COUNT(*)`, with a `GROUP BY` of the other columns, for example
`SELECT cluster, COUNT(*) FROM * GROUP BY cluster`.

It is real SQL on purpose, so the editor's grammar, highlighting and completion work unmodified. A query is parsed to a tree and
validated against a fixed column list, node by node, rejecting by default. A mistake is marked on the offending
token with the reason, and with a suggestion when a name is one edit away from a column, a cluster you may see or a
queue in scope. Nothing is validated by pattern-matching the query text.

Operators are `=`, `<>`, `<`, `<=`, `>`, `>=`, `IN`, `BETWEEN`, `IS NULL`, `LIKE`, `AND`, `OR` and `NOT`. The only
functions are `now()`, `lower()`, `upper()` and `now() - INTERVAL '2 hours'`.

### The FROM clause per system

`FROM` names queues or topics, and the wildcard is the system's own. Queue names are double-quoted when they hold a
dot. `FROM *` reads every subscription of every cluster in scope.

| System | Wildcards | Notes |
|---|---|---|
| Kafka | `*` any characters, `regex('...')` | Reads the topic log by partition and offset. Nothing is pushed down. |
| Artemis | `*` one word, `#` any number of words | The broker filters with a selector. |
| ActiveMQ Classic | `*` one segment, `>` the rest | The broker filters with a selector. A browse returns at most `maxBrowsePageSize` messages of a queue. |
| RabbitMQ | `*` any characters, `regex('...')` | Reads streams by offset. A classic or quorum queue cannot be read without taking its messages, so it needs capture. |

The schema qualifier says where the query reads, in the text, so a query pasted into a ticket still says so.

| | |
|---|---|
| `FROM broker."Q"` | The live brokers. Current truth. |
| `FROM index."Q"` | The message index: it still holds messages since consumed, and only covers queues you indexed. |
| `FROM "Q"` | The index when every queue named is captured on its node, the live brokers otherwise. The plan says which it picked. |

### Columns

| Kind | Columns |
|---|---|
| Target (free) | `cluster`, `system`, `subscription`, `destination`, `node` |
| Free on Artemis and ActiveMQ Classic | `priority`, `durable`, `timestamp`, `expiration`, `size`, `jmsType`, `correlationId`, `groupId`, `userId`, `props.<name>` |
| Kafka only | `key`, `partition`, `timestamp_type`, `headers.<name>` |
| Kafka and RabbitMQ streams | `offset` |
| RabbitMQ only | `exchange`, `routing_key` |
| Scan | `body`, `body->>'path'`, `messageId`, `messageType`, `replyTo`; on the index also `observedAt`, `lastSeenAt`, `origin`, `orig_destination`, `sourceMessageId` |

`key`, `partition` and `offset` work in `WHERE`, `SELECT` and `ORDER BY`. Where a cluster's messages do not have the
column (a queue, a stream's key and partition, the index) it is `NULL` there: `key = 'ORD-1'` leaves those rows out and
`key IS NULL` keeps them, and the plan says which clusters lack it. A key is compared in Rahdar, not on the broker, and
a key a masking rule covers is refused for anyone without clear access, like any masked field.

`cluster` and `system` choose which clusters are read. They are resolved before anything reaches a broker and never
become part of a selector.

Over the index, `MATCH (body) AGAINST ('terms')` is full-text search over stored bodies, served from an index
and not scanned, and `ORDER BY match_rank` ranks by how well each row matched. A JSON field of the body is
`body->>'orderId'`. Time is normalised through each node's measured clock offset.

## What a query costs, before you run it

Every top-level `AND` condition is classified:

| Class | Meaning |
|---|---|
| **Target** | Chooses which clusters and queues are read. Costs nothing. |
| **Pushdown** | Becomes a selector, so the broker filters and Rahdar never sees the non-matches. Artemis and ActiveMQ Classic only. |
| **Scan** | Rahdar examines every message the broker returned. |

A condition with an `OR` or a `NOT` over the body is never pushed down. This keeps the answer right: pushing one
side of an `OR` down would narrow the set the other side sees. A time condition on Kafka and RabbitMQ becomes a start
position instead of a scan.

The **cost line** under the editor says which your query is, in words and numbers, before it runs. It is
estimated with the first answer, so it follows your typing a moment later.

| The line says | It means |
|---|---|
| **Broker-filtered** | The brokers filter. Rahdar examines at most the row limit of messages from the queues. |
| **Scan** | Rahdar reads and examines about *n* messages across the clusters. Narrow it with a header, a cluster or a time condition. |
| **Index** | The query reads Rahdar's index, up to the row limit. No broker is read. |
| **No cost** | Nothing matches the `FROM` pattern, so nothing is read. |
| **Estimating** | The text changed since the plan was asked for. |
| **Unavailable** | The estimate cannot be made and the line says why. It is never shown as zero. |

One query across the estate runs inside a budget, shared by every cluster in it:

| Bound | Default | Setting |
|---|---|---|
| Queues and topics read | 50 | `rahdar.sql.max-targets` |
| Messages examined | 50,000 | `rahdar.sql.scan-cap` |
| Rows returned | 2,000 | `rahdar.sql.max-rows` |
| Wall clock | 30 s | `rahdar.sql.timeout` |
| Clusters read at once | 4 | `rahdar.sql.clusters-at-once` |
| Concurrent searches per cluster | 3 | `rahdar.sql.permits-per-cluster` |

A query over the budget is refused with the estimate, the ceiling and a hint, and **Run** says "Narrow the query
first". It is refused and never truncated: a truncated result looks complete. A cluster that runs out of budget while
reading is **Partial**, and one that never started is **Not searched** with the cause. A cluster whose search slots are
taken is **Not searched: busy** and the others run. **Load next** reads the next window on a fresh budget of the same
size.

[Configuration](/guide/configuration#message-search) lists these and the other `rahdar.sql.*` settings: the
completion sample cache, the history retention (30 days), the saved queries a person may keep (200), the
live tail's rate (50 rows a second) and lifetime (30 minutes), and the largest number of groups a `GROUP BY` returns.

## Worked examples

```sql
-- Every cluster and system: where did this order go?
SELECT * FROM * WHERE body->>'orderId' = '4471' LIMIT 50;

-- Cheapest possible on one cluster: no condition, the head of the queue.
SELECT * FROM "ORDER.IN" WHERE cluster = 'prod-eu' ORDER BY timestamp DESC LIMIT 100;

-- Both conditions become a selector across a wildcard on Artemis. Still free.
SELECT * FROM "ORDER.*" WHERE priority > 4 AND durable = true LIMIT 200;

-- Kafka: a time window becomes a start position on each partition.
SELECT * FROM "orders" WHERE system = 'kafka' AND timestamp > now() - INTERVAL '2 hours' LIMIT 500;

-- RabbitMQ: a stream, by routing key.
SELECT * FROM regex('^audit\\..*') WHERE routing_key = 'user.deleted' LIMIT 50;

-- Where is the traffic? Messages per cluster in the last day.
SELECT cluster, COUNT(*) FROM * WHERE timestamp > now() - INTERVAL '1 day' GROUP BY cluster;

-- Full-text over stored bodies, ranked. Index only.
SELECT * FROM index."ORDER.*"
WHERE MATCH (body) AGAINST ('"order 4471" -cancelled')
ORDER BY match_rank DESC LIMIT 50;
```

## Writing, running and stopping

**Ctrl Enter** (**⌘ Enter** on a Mac) runs, **Ctrl Shift Enter** tails, and **Ctrl .** stops. Stopping closes the
stream, which releases the search on the server and every broker read. The rows that had arrived stay, and the page
says they are not the whole answer. **Escape** never stops or discards: it closes completion, and then folds the
editor. See [Keyboard](/guide/keyboard#message-search) for every key.

The editor completes columns, functions, cluster names, queues in scope and, for a header, a property or a JSON field,
a few values sampled from the clusters in scope. The values are governed with your access first: a masked field shows
its name and never its values. A condition on a field that is masked for you is refused, naming the field and the
cluster, so a query cannot be used to guess a hidden value.

## Saved queries and history

**Queries** (key **o**) opens a drawer with three tabs.

- **Saved**: queries you keep, private or shared with everyone who can open Message search. A shared query shows its
  text to everyone, but a cluster the viewer cannot see is replaced by "(hidden cluster)" and counted. Running it
  searches only what the runner may read.
- **History**: what you ran, kept for 30 days on the server and visible only to you. You can delete one entry or all
  of them.
- **Examples**: starting points for the systems you may search, with each system's wildcards and the columns.

Loading a query places it in the editor and never runs it.

## The optional index

The message index is **opt-in per queue**, retention-bounded and disposable. It exists so a question can be asked
about a message already consumed, which the brokers no longer know. It is treated as retained payload for access
control and deletion, and dropping it costs history, never truth.

It fills in one of two ways, and they make different claims:

| Mode | What a row means |
|---|---|
| **Sampled** | A poll of this queue saw this message. A message that arrived and was consumed between two polls was never recorded. |
| **Captured** | The queue routed this message. Whether anything consumed it in between makes no difference. |

## Capture, per system

Capture closes the gap a poll leaves. It is opt-in per queue and it changes routing on your broker, so it has its
own permission and its own page: [Message capture](/guide/message-capture). What it creates depends on the system:

| System | What Rahdar creates | Not captured |
|---|---|---|
| Artemis | A non-exclusive divert into a ring-bounded queue it owns | Nothing |
| ActiveMQ Classic | A queue `Consumer.rahdar-<name>.VirtualTopic.Mirror.<queue>` that subscribes to the queue's mirror topic | Nothing, once mirroring is on |
| RabbitMQ | A stream `rahdar.capture.<installation>.<name>` bound to the same exchanges, routing keys and arguments as the queue | Messages published to the default exchange straight to the queue |
| Kafka | Nothing: the topic log is retained, so there is nothing to capture | |

ActiveMQ Classic needs the broker to mirror queues to topics, which is a broker setting Rahdar does not change. When
the mirror topic is missing, capture is refused with the snippet to add. This is the broker's `activemq.xml`:

```xml
<!-- Mirror every queue to a topic Rahdar can subscribe to. -->
<broker useMirroredQueues="true" ...>
  <!-- The holding queues never block producers, and only Rahdar reads them. -->
  <destinationPolicy><policyMap><policyEntries>
    <policyEntry queue="Consumer.*.VirtualTopic.Mirror.>" producerFlowControl="false" memoryLimit="64mb"/>
  </policyEntries></policyMap></destinationPolicy>
</broker>
<!-- Where an authorization plugin is on, one entry per holding queue, named exactly. -->
<authorizationEntry queue="Consumer.rahdar-<instance>-<subscription>.VirtualTopic.Mirror.<queue>"
                    read="<rahdar-role>" write="admins" admin="<rahdar-role>"/>
```

Where `<destinationInterceptors>` is already set explicitly, keep it and add a `mirroredQueue` interceptor with
`copyMessage="true"` and the prefix `VirtualTopic.Mirror.`; the capture page shows the exact text for your broker.
If a holding queue grows past its ring size, Rahdar removes it, marks the capture degraded and says that messages
were lost from that time, because the loss from a removal cannot be counted.

On RabbitMQ, a queue with no binding other than the default exchange is refused ("Only default-exchange publishes
reach the queue; capture cannot copy them"), and so is a vhost where another user's read permission matches the
stream's name.

## The live tail

The tail is a **poll**, never a consume. It cannot mutate anything and it does not compete with your consumers. A
tail is allowed when the scope is one cluster, or when every queue is read from the index. It shows at most 50 rows a
second and counts the ones it held back. It says permanently in the page whether it is sampled or captured:
a sampled tail that reads as a complete capture is a way to conclude a message was never sent.

A tail over captured queues makes the stronger claim: every message the queue routed appears, whether or not it was
consumed at once. One node without capture and it is a sampled tail again, with the gap named.

## Acting on a result

You cannot, deliberately. Acting on a result routes back through the ordinary message operations, which already
carry the dry run, the bulk cap and the audit record. A second path to a destructive verb would be a second place
to get the safety contract wrong.

## Audit and data governance

Every search is one audit event with the masked text, the clusters, the targets and the rows, and one event per
cluster, so an auditor of a cluster sees their part. [Data governance](/guide/data-governance) covers the masking.

## Decisions

- [ADR-0274](/reference/adr/0274-message-search-spans-the-estate): one search across the estate
- [ADR-0058](/reference/adr/0058-sql-console-query-model): the dialect, validation and the predicate split
- [ADR-0059](/reference/adr/0059-message-index-is-opt-in-and-disposable): the index
- [ADR-0060](/reference/adr/0060-sampled-tail-is-not-a-capture): the sampled tail
- [ADR-0062](/reference/adr/0062-message-capture-is-a-divert-into-a-ring-bounded-queue): capture
- [ADR-0063](/reference/adr/0063-postgres-full-text-over-the-message-index): full-text search
- [ADR-0064](/reference/adr/0064-query-execution-is-post-then-stream): how a query is executed

## Related posts

- [Dead letter queues](/blog/2026-12-dead-letter-queues-kafka-rabbitmq-artemis): how to find out why messages failed, and how to replay them.
- [Lessons from building a broker console](/blog/2026-12-lessons-building-a-broker-neutral-console): why a search states its cost before it runs.
