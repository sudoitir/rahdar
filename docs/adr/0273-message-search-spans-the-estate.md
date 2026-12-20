# ADR-0273: Message search spans the estate

- **Status**: accepted
- **Date**: 2026-12-19
- **Deciders**: Rahdar maintainers
- **Supersedes in part**: [ADR-0058](0058-sql-console-query-model.md) (a query reads one cluster; the console is a
  cluster page) and [ADR-0086](0086-an-unqualified-query-reads-the-index-only-where-capture-covers-it.md) (the
  source of an unqualified query is chosen per cluster only)
- **Extends**: [ADR-0062](0062-message-capture-is-a-divert-into-a-ring-bounded-queue.md) (capture, until now an
  Artemis divert) to RabbitMQ and ActiveMQ Classic; keeps
  [ADR-0064](0064-query-execution-is-post-then-stream.md) (submit by POST, stream by reference) on new endpoints;
  notes [ADR-0270](0270-the-header-carries-the-place-the-sidebar-carries-the-views.md) (the context switcher)

## Context

The SQL Console was built as a page inside one cluster (ADR-0058): every layer of the engine, the API
(`/clusters/{id}/sql/*`) and the screen takes one cluster id. An operator looking for a message during an incident
rarely knows which cluster holds it, and repeated the same query cluster by cluster. The message index was already
keyed by `cluster_id`, the estate already fans out reads with bounded virtual threads, and the security kernel can
already check a list of clusters for the acting user. Capture, which makes consumed messages searchable, existed
only on Artemis (ADR-0062), so on RabbitMQ only streams and on Classic only the first page of a queue could be
searched at all. The user asked (2026-12-19) for one search across the estate, at the bar of the best log and
observability consoles, working well on Kafka, Artemis, ActiveMQ Classic and RabbitMQ, and allowed earlier ADRs
to be overruled.

## Decision

We will make message search an estate capability, written in SQL, with the clusters as a column.

1. **Place.** Message search is the estate page `/search` under Messaging, opened with `g w` from any page. The
   cluster view and its route are removed; `/clusters/{id}/sql` redirects to `/search` scoped to that cluster.
   The header's context switcher reads "All clusters" there (ADR-0270): the page's scope bar, not the switcher,
   decides which clusters are searched.
2. **The SQL text is the only state.** A `cluster` column (`=`, `IN`, `<>`, `NOT IN`) names clusters and a
   `system` column names broker kinds. With no cluster predicate the scope is every cluster the caller may read.
   The scope bar, the add-filter popover and value actions edit the text; nothing else holds a filter.
3. **Engine.** A full boolean WHERE, `BETWEEN`, `IS [NOT] NULL`, `COUNT(*)` with `GROUP BY` and a time histogram.
   Only OR-free top-level conjuncts are pushed down to a broker; everything else is evaluated by Rahdar over
   governed content. Errors carry a source position, a stable code and quick fixes.
4. **One budget per query.** The existing bounds (50 targets, 50 000 messages examined, 2 000 rows, 30 s, a
   250 000 cost ceiling) apply to the query as a whole, not per cluster, with at most four clusters read at once.
   A query takes one heavy-request permit for the user (ADR-0196) and one permit per cluster under a cluster key.
   Over the budget it is refused with fixes before any broker call; an unknown estimate is said and never refuses.
   Any raise of a default needs a measurement recorded in an amendment to this ADR.
5. **Per-cluster outcome.** Each cluster reports running, complete, partial, failed, not searched (permission,
   budget, not supported) with its cause; rows from clusters that answered are kept, and a query that hit a bound
   reads "Stopped", never complete.
6. **Who may see what.** Clusters are partitioned into readable, visible without `message:read`, and unseen. An
   unseen or unknown cluster named in the query gets the same generic "unknown cluster" error; it is never
   revealed. Index reads use only the readable ids. Predicates over masked fields are refused or evaluated on masked
   content across the whole boolean tree, including OR, so OR cannot be an existence oracle.
7. **Audit.** One parent record per query and one child per cluster touched, sharing the query id, so an auditor
   scoped to a cluster sees only that cluster's part.
8. **The URL.** The query text travels in request bodies only (ADR-0064 holds). The restorable page address keeps
   it in the fragment (`/search#q=…`), which browsers never send; a link restores the query and its cost and never
   runs it. Error telemetry (ADR-0271) never carries the fragment.
9. **Saved queries and history are server-side.** Private or Shared, owner-only edits, run under the runner's own
   permissions; history per user, 30 days, deleted with its user.
10. **Capture on RabbitMQ and Classic, behind `MessageTaps`.** RabbitMQ: a capture stream owned by this
    installation, bound to each source exchange of the queue with the queue's binding keys and arguments, read from
    a stored offset; a publish to the default exchange cannot be copied and coverage says so. Classic: the broker's
    mirrored queues (`useMirroredQueues`, a configuration change the operator makes) feed a Rahdar consumer queue
    `Consumer.<tap>.VirtualTopic.Mirror.<queue>`; Rahdar refuses to arm it unless the holding queue reports no
    producer flow control, so a slow drain can never block the queue's producers. Capture is still armed only from
    cluster Settings → Message index, after a dry-run preview, by press-and-hold (ADR-0186), audited before the
    broker call. Kafka needs no capture: its retained log is searched by time directly.

## Consequences

- An operator searches once and sees, per cluster, what answered, what did not and why.
- The cluster SQL API is gone (a breaking change, marked in the commit). A client of `/clusters/{id}/sql/plan`,
  `/query` and `/stream` moves to `/api/v1/sql/*` with a `cluster` predicate.
- The same budget now covers more clusters, so a wide query reaches its bound sooner; the cost line and the fixes
  make that visible before the run. A raise needs a measurement.
- Capture reaches two more systems, each with honest blind spots stated in the product: RabbitMQ misses default-exchange
  publishes; Classic depends on broker configuration Rahdar cannot apply, and the ActiveMQ driver must report a
  queue's `ProducerFlowControl`, `MemoryLimit` and `MaxBrowsePageSize` (an OpenBroker release first).
- A wide live tail is not offered in this version: a tail covers one cluster, or only targets the index covers.
- History and saved queries are new tables in the sql module (expand only); local browser history is dropped.

## Alternatives considered

- **A guided builder that replaces the SQL editor** (issue 133 as first written). Rejected by the user: two sources of
  truth, and a builder cannot express OR, aggregates or JSON paths without becoming a worse editor.
- **A cluster picker outside the query.** Rejected: the scope would be a second state beside the text, invisible in a
  saved or shared query; a column keeps one source of truth and is checked like any other predicate.
- **A per-cluster budget.** Rejected: twenty clusters would multiply the broker load by twenty; one total budget is
  the only bound an operator can reason about.
- **Monaco instead of CodeMirror.** Rejected: a second editor stack, and at odds with the CSP and trusted types.
- **Query text in the URL search.** Rejected: ADR-0064's reason holds; the fragment restores without transmitting.
- **RabbitMQ capture through a ring-bounded classic queue.** Rejected: a stream keeps offsets, lets the capture be
  re-read after a Rahdar restart without loss, and its truncation shows up as an offset gap Rahdar can count.
- **Classic capture through a durable topic subscriber.** Rejected: a virtual-topic consumer queue is visible and
  sized like any queue, survives Rahdar restarts, and can be removed by deleting one queue.
