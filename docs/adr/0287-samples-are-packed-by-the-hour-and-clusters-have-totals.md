# ADR-0287: Samples are packed by the hour, and clusters have totals

- **Status**: accepted (amends [ADR-0006](0006-metrics-in-postgres.md) and [ADR-0193](0193-partitioned-history-with-no-default-partition.md); extends [ADR-0220](0220-metric-samples-are-stored-at-a-heartbeat.md))
- **Date**: 2026-12-22

## Context

A sample was one row that repeated the names of its cluster, queue, metric and node: 278 bytes measured, index included. An
installation with 10,000 queues stored about 24 GB a day, so it kept seven days. A chart of a whole cluster added up every
queue on every read: 45 seconds for one day at that size.

## Decision

- `metric_series` names each series once, and a sample refers to it by its id.
- `metric_recent` holds the samples of the hours that are not packed, one narrow row each, in four partitions that take turns by
  the hour. Alert rules read the last minutes there.
- `metric_chunk` holds an hour of a series in one row: an array of offsets and one of values, compressed by PostgreSQL. A job
  packs an hour five minutes after it has passed and empties a slot an hour after that.
- `metric_packing` has one row, the time until which everything is packed. The packed hour and the mark are written in one
  transaction, and every read takes older samples from the chunks and newer ones from the recent rows. No sample is missed
  or counted twice while an hour moves.
- Each minute, the replica that owns a cluster stores its totals as series of their own. A chart of a cluster reads those,
  and adds up the queues only for the minutes after the last total.
- `metric_sample` is read beside them, and nothing writes to it. Its rows age out with the retention, and a later release
  drops it.

## Consequences

- 14 bytes per sample: about 1.2 GB a day for 10,000 queues. The hours that are not packed yet take about 300 MB each, and there are at most three.
- The rate read of the alert rules takes about 150 ms at 10,000 queues, against 120 ms before.
- During a rolling upgrade a replica of the previous release writes and reads only `metric_sample`, so its charts miss what new
  replicas store until it is replaced. New replicas see everything.
- Going back to an earlier release loses sight of the samples stored since the upgrade.
- A total is a sum over whole clusters, which only callers who may read every queue see. That rule does not change.

## Alternatives considered

- **TimescaleDB** does this and more. It is an extension, and an installation brings its own PostgreSQL, often a managed one
  without it.
- **A series table alone** saves two thirds: 84 bytes per sample.
- **Appending to the packed row** rewrites it on every sample.
- **Partitions by the hour** need a new partition every hour and a change to how all history is maintained. Four fixed slots
  do not.
