# Proposal: message search spans the estate

## Why

The SQL Console answers one cluster at a time, from a page inside that cluster, and stacks up to six panels and
notices above its first result row. An operator chasing a message during an incident does not know which cluster
holds it, and has to repeat the same query cluster by cluster, reading a new layout of warnings each time. The
user chose (2026-12-19) to make the console an estate page that searches every cluster the operator may read, or
the ones the query names, with a stronger engine, and a calmer layout that gives the room to one thing at a time.
Kafka, Artemis, ActiveMQ Classic and RabbitMQ must each work well, and capture must reach RabbitMQ and Classic so
that their queues become searchable after their messages are consumed.

## What Changes

- **BREAKING (UI): the SQL Console becomes Message search**, an estate page at `/search` under the estate's
  Messaging heading, opened with `g w` from any page. The cluster sidebar entry "SQL Console" (`g s` inside a
  cluster) is removed; `/clusters/$id/sql` redirects to `/search` with the query scoped to that cluster. Queue,
  topic and stream pages get a "Search messages" link that opens the search already scoped.
- **The SQL text is the one source of truth.** Three click paths write real clauses into it: a scope bar
  (Clusters, Time), an "Add filter" popover (field, operator, value, appended), and value actions in the grid and
  the inspector ("Only this", "Exclude", "Group by"). There is no separate builder.
- **Clusters are a column.** `WHERE cluster IN ('prod-eu','prod-us')` names the clusters; with no cluster clause
  the search covers every cluster the operator may read. A `system` column names the broker kind.
- **The engine grows:** a full boolean WHERE (`OR`, `NOT`, parentheses, `BETWEEN`, `IS [NOT] NULL`), `COUNT(*)`
  with `GROUP BY`, a time histogram, errors that carry their position, a stable code and quick fixes, and completion
  of clusters, subscriptions, columns, keywords, functions, header, property and JSON-path names, and values.
- **One budget for the whole query.** The search fans out to at most four clusters at once under one total budget
  (targets, messages examined, rows, time), reads the message index where capture covers a target, states the cost
  before it runs, reports each cluster's outcome, and keeps partial results. Above the budget it is refused with
  fixes, never truncated in silence. Each cluster also takes a permit, so many operators cannot pile onto one
  production cluster.
- **Each system is searched in its own terms:** Kafka seeks to a time instead of scanning from the start and names
  its timestamp type; Classic states its browse window per queue with the capture fix; a RabbitMQ classic or quorum
  queue is refused by name with its fix; RabbitMQ rows carry their exchange and routing key.
- **Capture reaches RabbitMQ and ActiveMQ Classic.** RabbitMQ: a stream owned by this installation, bound to each
  source exchange of the queue with the queue's own binding keys and arguments. Classic: a consumer queue on the
  broker's mirror topic for the queue (`useMirroredQueues`). Both sit behind the existing capture extension, are
  armed only from cluster Settings → Message index with a dry-run preview and a held confirmation, and say what
  they cannot see (a RabbitMQ publish to the default exchange).
- **Saved queries and history move to the server.** A saved query is Private or Shared; only its owner edits or
  deletes it; running one checks every cluster for the person who runs it. History is kept per user for 30 days.
- **BREAKING (API):** `/api/v1/sql/{plan,query,stream,stop,verify,catalogue,fields,saved,history}` replaces
  `/api/v1/clusters/{id}/sql/*` except the index subscription endpoints, which stay per cluster.
- **The URL keeps no query in its request part.** The restorable address carries the query in the fragment
  (`/search#q=…`), which no request sends; a link loads the query and its cost and never runs it by itself.
- **Fixes found on the way:** a typo in the syntax help, an unknown notice kind shown raw, a CSV export that does not
  neutralise a leading `= + - @`, tab or CR, and a live-tail toggle that silently re-ran the query.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `sql-console`: the console becomes Message search across the estate: the cluster column and scope, the budget and
  per-cluster outcome, the boolean WHERE and aggregates, positioned errors and completion, server-side saved
  queries and history, the fragment URL, the four-systems behaviour and the estate page itself.
- `message-capture`: capture is offered on RabbitMQ and ActiveMQ Classic as well as Artemis, each with its own
  mechanism, blast radius, refusals and stated blind spots.

## Impact

- **Decisions:** ADR-0274 (message search spans the estate) supersedes in part ADR-0058 (single-cluster query model)
  and ADR-0086 (the unqualified source, per cluster), extends ADR-0062 (capture) to two more systems, keeps
  ADR-0064 (POST, then stream by reference) on the estate endpoints, and notes ADR-0270 (the header switcher reads
  "All clusters" here).
- **OpenBroker first:** the ActiveMQ Classic driver must report a queue's `ProducerFlowControl`, `MemoryLimit` and
  `MaxBrowsePageSize` (batched with the attributes it already reads), released before Rahdar raises
  `openbroker.version` (tasks.md group A).
- **Backend:** `feature/sql/**` (parser, planner, splitter, a new estate coordinator, executors, governance,
  properties, saved queries, history, controllers), `feature/messages/MessageFilterParser.java` and
  `ColumnCatalogue.java`, a bounded fan-out helper in `kernel/core`, `system/rabbitmq` and `system/activemq`
  capture taps, three new changesets in the sql module.
- **Frontend:** `web/src/features/sql/**` rebuilt as the estate page, `kernel/keyboard/useKeySequences.ts` (`g w`),
  links from the queue, topic and stream pages, `kernel/api/schema.d.ts` regenerated.
- **QA:** `deploy/compose/dev/compose.isolated.yaml` gains an ActiveMQ Classic broker.
- **Docs:** the user docs that name the SQL Console.
