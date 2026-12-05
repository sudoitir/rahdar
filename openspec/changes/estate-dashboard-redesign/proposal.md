# Proposal

## Why

The estate Dashboard lists everything but does not rank it: a tired on-call operator cannot answer "is anything wrong, where, since when, is work piling up, is traffic normal" in five seconds. It has no history, no shared panel chrome, and some figures lie (Kafka and RabbitMQ throughput is a stored zero, a critical cluster can be cut by the name-ordered 200 cap, the first cause can be the milder one, 15m reads are always adjusted, and rows still fade on refresh).

## What Changes

- Redesign the Dashboard as an operations overview, in the order attention, totals, estate over time, clusters by system, top backlogs and stalled subscriptions, recent changes, with one panel chrome, one number format and skeletons at final geometry.
- Add `GET /api/v1/estate/series?range=`: one bounded, cached, per-caller read of stored samples for estate throughput and backlog with a previous-window baseline, coverage and named left-out clusters (ADR-0242 supersedes ADR-0238 decision 4).
- Extend the overview with ordered health causes, health, node, dead-letter and firing-alert totals (including the installation's), environment names, a worst-first cap and honest "since".
- Fix the defects the page depends on: most severe cause first, undeclared counters no longer stored as zero, the 15m step, gap-blind chart merging, the arrival fade.
- Cards or table for clusters, a healthy fold past 96 clusters, range, view and filters in the address.
- **BREAKING**: `ClusterRow.inFlight` becomes a `Measure` (so Kafka reads "not reported", not 0); `cluster_kind` gains a `metrics` column in the baseline changeset (operators recreate the database before the first stable release).
- No new dependency, no new token, no plugin SDK export change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `estate-view`: ordered health causes, the two-request read and ranked cap, since, cards or table and the healthy fold, not-reported sparklines, the new totals, and a new requirement for the estate over time.
- `operator-ui`: the Dashboard's order, panel chrome and states.
- `metrics`: one-minute 15m buckets, charts on the full bucket grid, and undeclared counters not stored.
- `data-freshness`: the Dashboard's per-cluster summary beside the global indicator, and the failed-read line.

## Impact

- Backend: `feature/estate` (views, digests, overview, scope, range, history, series, controller, MCP tool), `platform/scrape` (`MetricWindow`, `MetricSamples`, `MetricSampleWriter`), `platform/clusters` and `platform/broker` (kinds, notes, environment names), `system/kafka`, `system/rabbitmq`, `feature/alerting`, the clusters Liquibase baseline.
- API: `web/openapi.json` and `schema.d.ts` regenerated; the Java and TS clients change (breaking field).
- Web: `features/estate`, `kernel/metrics` (axis, RangePicker), `kernel/time/ranges.ts`, `kernel/routing/roots.ts`, `features/metrics` (grid, import path), sweep scripts.
- Docs: ADR-0242 (supersedes ADR-0238 decisions 1 and 4); relies on ADR-0220, 0157, 0158 and 0118.
