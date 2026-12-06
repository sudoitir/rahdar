## Context

The estate Dashboard is the `/` page: `web/src/kernel/shell/HomeView.tsx`, the `estate.dashboard` slot, then `web/src/features/estate/EstateOverview.tsx` (lazy). Today it stacks a stale Notice, `AttentionStrip`, `Totals` (four `ui/Stat`), `ClusterTable` (static DataTable with a 1 h `RateSparkline`), `TopLists` and `RecentChanges`. Its data is one request, `GET /api/v1/estate/overview`, polled every 15 s: a per-caller filter over the cached digest in `EstateDigests` (ADR-0238).

The redesign makes it a Grafana-grade operations overview. A tired on-call operator answers five questions in five seconds, top to bottom: is anything wrong, where, since when, is work piling up, is traffic normal. The healthy view is near-monochrome; colour only marks what is wrong, always beside a word. A figure that cannot be read says "Unavailable", never 0, and an estimate says it is one.

### Binding sources

- **estate-view:** one bounded read (attention 50, backlogs 10, stalled 10, recent 15, clusters 200); attention and `since`; clusters grouped by system; totals exact or estimate; the sparkline requirement.
- **operator-ui:** Dashboard order and states ("a refresh SHALL NOT animate rows"); a bounded view makes its bound visible; single-key shortcuts.
- **data-freshness:** one freshness indicator in the same place on every screen; the Dashboard's own freshness requirement.
- **metrics:** an absent bucket is as visible as an absent value; absolute windows on the per-cluster view; a table view for every chart.
- **ADRs:** 0238 (estate digest: decision 1 health with first cause, decision 4 one endpoint, decision 5 withholds partial readers from sparklines), 0220 (60 s sample floor), 0157 and 0158 (three token layers, graphite plus reserved accent, no new palette), 0052 and 0118 (one global pause in the FreshnessBar), 0055 (absolute windows never advance), 0069, 0070 and 0074 (module edges), 0186, 0236.
- **Rules:** `CLAUDE.md` and `.claude/rules/20-frontend.md`: page parts from `ui/`, DataTable with `columns.ts` kinds, `--as-*` tokens only, logical properties, state in the URL, TanStack Query, tests by role, frozen SDK exports.

### Verified in the worktree (commit 333a6365)

- `web/src/kernel/time/ranges.ts:38` gives 15m a step of `PT15S`, below the ADR-0220 floor; every 15m read comes back "adjusted".
- The arrival fade still runs: `AttentionStrip.tsx:61` sets `data-new` and `Overview.module.css:76,87` animates it. This breaks the Dashboard layout requirement.
- `ui/Section` and `ui/Stat` are SDK exports (`web/src/sdk/index.ts:143-144,151,158`) and cannot change.
- `EstateOverviewService.java:118-120` sorts visible clusters by name, then cuts at `MAX_CLUSTERS = 200`: a critical cluster named "z…" can be cut silently.
- `EstateDigests.java:197` sets `healthCause = notes.getFirst()`. Kafka and RabbitMQ add degraded notes before critical ones, so the cause shown can be the less severe one.
- `kernel/metrics/axis.ts:126` `mergeByTimestamp` emits a row only for timestamps that exist; a bucket missing from every series has no row and the line is drawn across it (breaks metrics "absent bucket" rule).
- `platform/broker/QueueRow.java:106` returns `0L` for an absent metric and `MetricSampleWriter` stores it, so Kafka and RabbitMQ store messages added, acknowledged and expired as 0, and Kafka stores in-flight as 0. Their sparklines are a flat zero.
- `kernel/routing/roots.ts:23`: the index route has no `validateSearch`.
- The highest ADR was 0241 when this was written; main took 0242 to 0244 first, so this change's ADRs are 0245 to 0247.

### Figure inventory

| Figure | Status | Field / source |
|---|---|---|
| Cluster health level + first cause | AVAILABLE NOW | `ClusterRow.health`, `healthCause` |
| All health causes, most severe first | STORED, NOT EXPOSED | `ClusterHealth.notes()` is fetched in `EstateDigests.build` and discarded; the order is wrong (f1) |
| Nodes reachable / total per cluster | AVAILABLE NOW | `ClusterRow.nodes` |
| Nodes total, health counts across the estate | STORED, NOT EXPOSED | new `Totals.nodes`, `Totals.health` |
| Backlog per cluster and total, exact/estimate | AVAILABLE NOW | `ClusterRow.backlog`, `Totals.backlog` (`Measure`) |
| In-flight per cluster | AVAILABLE, wrong for Kafka (0) | `ClusterRow.inFlight: Long` becomes `Measure`, UNAVAILABLE "not reported" where the kind does not declare `IN_FLIGHT` |
| Consumers per cluster, total | AVAILABLE NOW | `ClusterRow.consumers`, `Totals.consumers` |
| Dead letters per cluster | AVAILABLE NOW | `ClusterRow.deadLetters` (Kafka: not applicable) |
| Dead letters total | STORED, NOT EXPOSED | new `Totals.deadLetters` |
| Firing alerts per cluster | AVAILABLE NOW | `ClusterRow.firingAlerts` (null = withheld), `Overview.alertingEnabled` |
| Installation-wide firing alerts | STORED, NOT EXPOSED | `AlertService.firingCounts()` entry with `clusterId == null`, dropped at `EstateOverviewService.java:440`; new `Totals.firingAlerts` |
| Attention items with `since` | AVAILABLE (null for alerts and degraded) | `Overview.attention.items[].since` |
| Freshness per cluster, environment id | AVAILABLE NOW | `ClusterRow.freshness`, `environmentId` |
| Environment names | STORED, NOT EXPOSED | new `Overview.environments` via `ClusterEnvironmentIndex.environmentNames(Set<UUID>)` |
| Rate sparkline (1 h, messages added) | AVAILABLE, false zero for Kafka and RabbitMQ | `ClusterRow.rate`; new `RateState.NOT_REPORTED` |
| Top backlogs, stalled, recent changes | AVAILABLE NOW | `Overview.topBacklogs`, `stalled`, `recentChanges` |
| Estate added/s, acked/s, backlog over a range | STORED, NOT EXPOSED | `metric_sample` ENQUEUED, ACKNOWLEDGED (rates), BACKLOG (gauge); new `GET /estate/series` |
| Previous-window baseline, top contributors | STORED, NOT EXPOSED | the same read |
| Per-system facts (Kafka offline/under-replicated partitions, quorum; Artemis split-brain; RabbitMQ alarms, partitions) | STORED AS WORDS ONLY | health notes; shown as ordered causes, no typed fields |
| Messages added for Kafka and RabbitMQ | NOT COLLECTED | drivers declare no ENQUEUED or ACKNOWLEDGED |
| De-duplicated producer rate | NOT COLLECTED | follow-up |
| In-flight, consumers, dead-letter history as an estate series | NOT COLLECTED | no sparkline on those tiles |

### Reuse map

- **Page parts:** `ui/Section` (card, h2), `ui/Stat`, `StatusBadge`, `EmptyState`, `ErrorState`, `LoadingState`, `Notice`, `Toolbar`; DataTable static with `estateClusterColumns` and `columns.ts` kinds.
- **Charts:** `kernel/metrics/ChartPanel` (its `note` slot is unused so far), `CHART_HEIGHT`, `timeAxisProps`, `yAxisProps`, `gridProps`, `labelFormatter`, `formatCount`, `formatExact`, `formatRate`.
- **Time:** `kernel/time/Ago`, `elapsedLabel`, `absoluteLabel`, `useServerNow`, `METRIC_RANGES`.
- **Estate parts:** `RateSparkline` (builds a bucket grid), `NoClusters`, `RegisterCluster`, `BacklogCell`, the `Reasoned` pattern.
- **Elsewhere:** `features/metrics/RangePicker`, the `syncId` pattern in `ThroughputChart.tsx:54`, `connectNulls={false}` in `MetricChart.tsx:65`.
- **Backend:** `EstateDigests.of` (single-flight `CompletableFuture`), `NoCaller.run`, `MetricSamples.DELTAS` and `clusterGaugeTotal`, `MetricQueryService.window`, `permissions.filter(id, SUBSCRIPTION).everything()`.

## Goals / Non-Goals

**Goals**

- Page order follows the five questions; the attention panel is first and never filtered.
- One panel chrome: title, keyboard-reachable one-line explanation, freshness, the bound, a link to the full view.
- One number, unit and time format across the page.
- Range charts with the range in the URL, a shared crosshair and tooltip, gaps as gaps, coverage notes, a previous-window baseline compared only when both windows are covered.
- Current state stays one digest read with no broker call (ADR-0238); history is one more bounded read from `metric_sample`, per caller, with the same withholding rule.
- Fix the defects the design depends on: most severe cause first, undeclared counters stored as zero, the 15m step, the gap-blind merge, the row fade, the name-ordered cap.
- Skeletons at final geometry; no layout shift or flicker on the 15 s refresh.
- Dark and light both measured, RTL-safe, reduced motion honoured. Desktop 1280 to 1920 and wider; about 1024 must not break.

**Non-Goals**

- Mobile; a free-form draggable grid; thresholds or anomaly colouring; typed per-system fact fields; a de-duplicated producer rate; a rollup table; absolute windows on the Dashboard; a second pause control; changes to the plugin SDK exports or `Contract.VERSION`; a new chart palette or token.
- No new dependency is needed. `@mantine/charts` and `recharts` cover every chart (ctx7 checks recorded in ADR-0245). If an implementer needs `syncMethod="value"` or another library, it is verified on ctx7 and added to the ADR.

## Decisions

### D1. Layout: on-call, attention first

Order: h1 header; a toolbar (range, overview freshness summary, Find); **Needs attention** (verdict sentence plus a dense findings table); **KPI band** (7 tiles); **Over time** (Throughput | Backlog, optional contributors strip); **Clusters by system** (cards or table); **Top backlogs | Stalled subscriptions**; **Recent changes** (at 1920 or wider the third column of that row).

"Over time" sits right under the totals because "is work piling up / is traffic normal" must be answered before browsing 30 to 200 clusters. Nothing is inserted above the attention panel; the stale-read message moves into the toolbar line.

Grafted from the runner-up layouts: rank clusters worst first on the server before the 200 cap with a truthful cut notice; fold healthy clusters of each system past 96; no sparkline on compact healthy tiles; system groups in a fixed order; `bucketGrid` gap-filling; a dashed previous-window ghost line in the existing `--as-chart-3`; a comparison only when both windows have at least 80% coverage; the in-progress bucket left out; small multiples on one ink and one scale instead of categorical hues.

Rejected: the "wall" order (Over time falls far below the fold at 200 clusters, its header filters narrow the attention list, and it changes `ui/Section`, an SDK export); the "trends" layout (keeps the row fade, adds a second pause control against data-freshness and ADR-0118, strips push the clusters off screen).

### D2. One panel chrome: `features/estate/Panel.tsx`

Wraps `ui/Section variant="card" headingLevel={2}`; `ui/` does not change (`Section` is an SDK export, so adding props would be a breaking SDK change). Slots: **title** (h2); **about** (an `ActionIcon` with aria-label "About <title>" opening a `Popover` with one sentence, the same sentence `VisuallyHidden` and wired by `aria-describedby`; opens on Enter or Space, closes on Escape, focus returns; the `Reasoned` pattern); **asOf** (dimmed tabular `Ago`, or "1 min buckets" for charts); **bound** ("8 of 23", "10 · 34 more"); **to/linkLabel** (text link in Section actions); **children**. Body states use only existing parts: `ErrorState` inline with retry, `EmptyState`, a skeleton or `LoadingState`, `Notice` for a partial read.

### D3. Data source of each panel

| Panel | Source | Refresh |
|---|---|---|
| Toolbar freshness summary | overview `dataUpdatedAt` (via `toServerMs`) + `ClusterRow.freshness.state` counts | 15 s |
| Needs attention | `overview.attention`, `partial`, `partialReasons`, `totals.clusters` | 15 s |
| KPI band | `overview.totals`; Backlog sparkline and change from the series BACKLOG `total` and `previous` | 15 s / per bucket |
| Over time | `GET /estate/series?range=` | `max(15 s, step)`, keyed by range |
| Clusters | `overview.systems[].clusters[]`, `clustersTruncated`, `environments` | 15 s |
| Top backlogs / Stalled / Recent changes | `overview` | 15 s |

No panel calls a broker. Two requests in all, whatever the number of clusters.

### D4. API delta

**Overview** (`GET /api/v1/estate/overview`, from the digest only; ADR-0238 decisions 1-3 and 5 stand), in `EstateViews.java`:

- `ClusterRow`: add `healthNotes: List<String>` (REQUIRED, at most 5, most severe first, empty when healthy) and `healthNotesTruncated: int`; keep `healthCause` (= `healthNotes[0]`); **`inFlight: Long` becomes `Measure`** (breaking, `!`); keep `environmentId`.
- `RateState`: add `NOT_REPORTED` (reason names the system).
- `Totals` adds: `health: HealthCounts {ok, degraded, critical, unknown, unreachable}`; `nodes: {reachable, total}` with accuracy; `deadLetters: Measure` (leaves out not-applicable systems and says so); `firingAlerts: FiringTotal {state: OK|OFF|WITHHELD, count, clusters, reason}`, including the installation's alerts when the caller holds the global `alert:read`; an in-flight reason "Excludes N clusters whose system does not report messages in flight" that does not lower the accuracy.
- `Totals.health` and `Totals.nodes` count the clusters the caller may see in the overview (the same filter as `systems[]`), over every visible cluster and not only the 200 listed. They are not withheld from partial readers, because they come from cluster-level, not subscription-level, data. ADR-0245 states this.
- `Overview` adds `environments: List<EnvironmentRef{id, name}>` (REQUIRED) for the shown clusters' environments.
- `AttentionItem.since`: alerts take the earliest open firing start (`AlertService.firingCounts` returns it); health findings take when this server first saw the current level (in-memory `healthSince` in `EstateDigests`) with `sinceKind: FIRST_SEEN` versus `EXACT` so the UI says "Seen since"; otherwise null, shown as "Since unknown".
- **The cap is ranked worst first before it cuts.** Rank: (1) unreachable / critical; (2) degraded / unknown / partly reachable; (3) stale / never contacted; (4) `firingAlerts > 0`; (5) healthy; then by name. `clustersTruncated` keeps its meaning. The UI keeps system groups and sorts within them. A shared `EstateScope.shown(visible, digest)` holds the rule so the series read considers the same 200.
- Attention sort: severity, then `since` descending, then name.
- The MCP tool `estate_overview` copies the new fields through `withoutPoints`. Read `McpToolSchemaBudgetTest` to see whether output schemas count; if the new fields exceed the budget, raise it with a comment naming `healthNotes`, the `inFlight` Measure and the new totals (20-standing-decisions).

**History** (`GET /api/v1/estate/series?range=15m|1h|6h|24h|7d`, new):

- Default `1h`. `range` is declared as an enum in the controller so `schema.d.ts` types it; any other value is a 400 problem+json `range-unknown`. There is no absolute `from`/`to`: it would defeat the shared cache, and absolute windows exist per cluster.
- `feature/estate/EstateRange` fixes window and step:

| range | window | step | points |
|---|---|---|---|
| 15m | 15 min | 60 s | 15 |
| 1h | 1 h | 60 s | 60 |
| 6h | 6 h | 5 min | 72 |
| 24h | 24 h | 15 min | 96 |
| 7d | 7 d | 1 h | 168 |

- `to = floor(now/step)*step`, so the in-progress bucket is left out and the newest point never looks like a dip. `from = to − window`.
- **The clamp is lifted, not copied.** `MetricQueryService.window` moves to `platform/scrape/MetricWindow.clamp(from, to, requested, retention)`: a 60 s floor, at most 500 points, `from` no earlier than `now − retention`. `MetricQueryService` calls it. `adjusted` plus `adjustedReason` are set when the step or window differs from the range's. The server's 15m default step becomes 60 s, matching the client.
- DTOs in `EstateViews.java`: `SeriesKind {RATE, GAUGE}`; `LeftOutCause {WITHHELD, NOT_REPORTED, NO_SAMPLES, UNREADABLE, BEYOND_LIMIT}`; `SeriesPoint(ts, value)` (a missing bucket is absent, never 0); `ClusterSeries(cluster, mean, points)`; `OthersSeries(clusters, points)`; `LeftOut(cluster, cause, reason)`; `EstateMetricSeries(metric, kind, unit, accuracy, reason, total, previous, coverage, previousCoverage, top, others, leftOut, leftOutTruncated)` with `top` at most 5 ranked by mean (ties by name) and `leftOut` at most 20; `EstateSeries(range, from, to, stepSeconds, adjusted, adjustedReason, clusters, metrics)`.
- **Cache** `feature/estate/EstateHistory.java`: key `(EstateRange, to)`, at most 5 live entries, each replaced when its end bucket advances; single-flight `held.compute(range, …)` with a `CompletableFuture` (the `EstateDigests.of` pattern); built under `NoCaller.run` over every registered cluster, read over `[from − window, to)` clamped to retention; two statements (one rate scan for ENQUEUED and ACKNOWLEDGED, one gauge for BACKLOG), each with a 10 s `setQueryTimeout`; a failure is held for one step and reported as `UNREADABLE`. Cost: about 2 statements a minute per replica for 15m and 1h, and 2 an hour for 7d, whatever the number of viewers.
- **Per caller** `feature/estate/EstateSeriesService.java`: takes the considered clusters (`EstateScope.shown`); withholds a cluster when `!permissions.filter(id, SUBSCRIPTION).everything()` (ADR-0238 decision 5); `NOT_REPORTED` when `!clusterKinds.reports(id, metric)`; `NO_SAMPLES` when an included cluster has no bucket; `BEYOND_LIMIT` past the 200; sums `total` and `previous`, ranks the top 5 and sums the others bucket by bucket (a bucket where no summed cluster has a value is absent). Accuracy: EXACT when nothing is left out and no included backlog is an estimate; ESTIMATE otherwise (Kafka lag always), with a reason naming the causes; UNAVAILABLE when nothing is included.
- **SQL** in `MetricSamples.java`: `rateSeriesByCluster(ids, metrics, from, to, step)` is the `DELTAS` logic partitioned by `cluster_id, metric, subject_path, node_id`, filtering `previous IS NOT NULL` before `GREATEST`, grouped by `cluster_id, metric, date_bin(step)`; `gaugeTotalByCluster(ids, metric, from, to, step)` is `clusterGaugeTotal` with `cluster_id` added. Both use `cluster_id IN (:ids)` (NamedParameterJdbcTemplate); an empty list returns empty without querying; `clusterGaugeTotal` delegates with a singleton. No new index: pruning comes from the daily `ts` partitions and the BRIN on `ts`; add an index only if the `MetricSamplesTest` EXPLAIN shows a scan across partitions.

**Defect fixes in the same change, each its own commit**

- **f1, most severe cause first** (`fix(clusters)`): a `ClusterHealth.Notes` builder with `critical/degraded/unread`; `ordered()` returns critical, then degraded, then unread, insertion order within each group; used in `KafkaHealth`, `RabbitMqHealth` and `HaStateEvaluator`. Stored jsonb keeps the order, so no schema change; the Clusters page `getFirst()` becomes correct too.
- **g, undeclared counters are not stored** (`fix(scrape)`): `KindInfo.metrics` comes from the METRIC attribute specs; `cluster_kind.metrics text[] DEFAULT '{}' NOT NULL` in the clusters baseline changeset, before `cluster_id` per the column-order rule; `ClusterKindStore` reads and writes it; `ClusterKinds.reports(clusterId, metric)` is true when any SUBSCRIPTION kind declares the metric, or when no kind is registered yet (unknown is not unavailable); `MetricSampleWriter` skips undeclared metrics. Old zero rows age out with retention.

### D5. "Since"

Alert findings carry a true, persisted start. A health finding shows the time this server first saw the level, worded "Seen since 03:41". After a restart, and on each replica separately, that is a lower bound: two replicas behind HAProxy may show different times, and the wording does not claim otherwise. `healthSince` is pruned to the digest's cluster set on each build and reset when the level changes. Persisting level transitions is open choice 2.

### D6. Per-system facts

No typed fields. The Kafka, Artemis and RabbitMQ conditions already exist as health notes. With f1 they arrive ordered and capped at 5; a card shows the first note plus "2 more causes", a disclosure listing `healthNotes`. Rejected: typed fields (new store columns for three systems and empty fields for plugin systems).

### D7. Clusters panel

- Groups by system in a fixed order; the h3 reads "Kafka · 9 clusters · 1 needs attention".
- A cluster **needs attention** when health is not OK, reachability is not REACHABLE, freshness is not LIVE, `firingAlerts > 0`, or it has a stalled subscription (the stalled criterion is dropped when consumer health is off).
- **Attention card** (`ClusterCard`, fixed block size 10rem, grid `minmax(22rem,1fr)`): system mark, name link, environment name dimmed; StatusBadge with the health word, first cause and "Seen since"; Nodes x of y; Backlog with accuracy word; In flight ("Not reported by Kafka"); Consumers; Dead letters ("Not applicable" with reason for Kafka); Alerts (Off or Withheld with reason); the existing `RateSparkline` with its gap, withheld and not-reported states; freshness (Current, Stale with age, Unavailable with reason); an inline-start rule of 0.125rem in `--as-danger` or `--as-warning`. More than 12 attention clusters: the rest become attention tiles (word plus cause on one line).
- **Healthy tile** (`ClusterTile`, `--as-row-h`, `minmax(14rem,1fr)`): name, environment, nodes, backlog (≈ when estimated), freshness word; **no sparkline** (200 recharts instances re-rendering every 15 s would jank the page; the full row is one toggle away in the table view); the accessible name carries the whole sentence.
- **Healthy fold:** when more than 96 visible clusters are healthy, or `?healthy=hide`, each system's healthy tiles fold into one line ("78 healthy Kafka clusters: all reachable and live · backlog ≈ 1.2 M (estimate)") with a [Show 78] control (`aria-expanded`). `?healthy=show` forces them open. After a Show control expands, focus stays on the control, which becomes "Hide". A newly revealed region is not announced except by `aria-expanded`. The same holds for "Show N more" on the attention panel.
- **Table view** (`?view=table`): the existing DataTable `variant="static"`, `storageKey` `estate.dashboard.clusters`, with an environment column (`text` kind) and the shared formatters.
- **Filters** (`?system=&env=&health=attention|healthy`) live in this panel's Toolbar and narrow only this panel; the Panel explanation says that attention, totals and charts cover the whole estate.

### D8. Charts

- **Library:** `@mantine/charts` 9.8.3 over `recharts` 3.11.3, both already present. ctx7 (`/mantinedev/mantine/9.0.0`) confirmed: `syncId` through `lineChartProps`/`composedChartProps`; `connectNulls` defaults to `true` and must be set to `false`; `ReferenceArea` works as a child since Mantine 8.1.0. **No new dependency**, recorded in ADR-0245.
- **Throughput** (`ChartPanel`): Added/s (`--as-chart-1`), Acked/s (`--as-chart-2`), "Added, previous 1h" (`--as-chart-3`, `strokeDasharray 4 4`). The previous series is shifted onto the current axis by +window on the client; the tooltip names both times.
- **Backlog:** the total (`--as-chart-1`) plus the dashed previous line.
- **Crosshair:** one `syncId="estate-trends"` on both charts and the contributors sparklines. Recharts syncs by index, so every series is drawn on the same `bucketGrid(from, to, stepSeconds)` built from one response, with null in empty slots. `syncMethod="value"` is not verified here; confirm it through ctx7 before using it.
- **Gaps:** add `bucketGrid` and a `fill` option to `mergeByTimestamp` in `kernel/metrics/axis.ts`, and set `connectNulls={false}`. The metrics charts (`features/metrics/*Chart.tsx`) adopt the grid too, which fixes the "absent bucket" rule there; the kernel change has two real consumers.
- **Coverage:** `ReferenceArea` in `--as-skeleton` shades the stretch before retention or the first sample; the ChartPanel `note` slot shows, always visible: "1 min buckets" or the `adjustedReason`; "Starts at the retention limit (7 days)"; "N clusters left out: 2 withheld (you read only some of their subscriptions), 3 not reported by Kafka" with a disclosure listing `leftOut`; "Counts each message once for each subscription it reaches"; "Estimate: includes Kafka lag".
- **Comparison:** "up 18% vs previous 1h" only when `coverage ≥ 0.8 && previousCoverage ≥ 0.8`; otherwise "No comparison: the previous hour is not fully sampled" or "…: retention is 7 days".
- **Split by cluster** (`?split=cluster`): a "Largest contributors" strip of two small-multiple lists ("Busiest by messages added", "Largest backlogs"): top 5 plus Others. Each row: name (link to `/clusters/:id/metrics?range=`), a sparkline in `--as-chart-1` on one shared y-domain, the mean, an arrow; Others uses `--as-chart-3`. **Colour encodes the entity measure, never rank.** With one included cluster the toggle is disabled with the reason "Only one cluster".
- **Rejected:** five or more coloured cluster lines (needs a categorical palette, forbidden by ADR-0158, plus `--as-chart-5`; crossing lines are unreadable); stacked areas (a missing bucket drops the stack top, which reads as a fall).
- **Table view:** a "Show this window as a table" disclosure under each chart, using the DataTable static renderer with `time` and `number` kinds.
- Every chart sets `isAnimationActive={false}` and `dir="ltr"` on the plot box only. Sparklines are `aria-hidden`; the tile's accessible text carries the change phrase.

### D9. Number format: `features/estate/figures.ts` over `kernel/metrics/axis.ts`

`count(n)`: exact with grouping below 100,000 (`formatExact`), compact from 100,000 (`formatCount`), exact value in `title` and the aria text. `rate(n)`: `formatRate` + " msg/s". `measure(m)`: "≈ n" plus "Estimate: <reason>" (also `VisuallyHidden`); Unavailable reads "Unavailable" plus the reason; "Not reported by <system>" and "Not applicable" are words. `change(p)`: "up 18%", "down 3%", "unchanged" (under 0.5%). `signed(n)`: "+310 k". Ages use `elapsedLabel`; absolute times `absoluteLabel` in the operator's zone. Every number, time and age uses `font-variant-numeric: tabular-nums` and is end-aligned in columns. The ad-hoc `toLocaleString` calls in `Totals`, `TopLists` and `clusterColumns` are replaced.

### D10. Skeletons and no flicker

- `OverviewSkeleton` replaces the 24rem `LoadingState` and is the `lazySlot` fallback: toolbar 2.25rem; attention title plus 3 rows × `--as-row-h`; KPI 7 tiles, each with label, xl figure, caption and a 1.5rem sparkline slot (every tile reserves it); charts title + `CHART_HEIGHT` + one note line; clusters one heading + 2 rows of tiles; lists 4 rows each.
- A healthy first paint has CLS 0; with findings only the attention panel grows, at the top.
- Overview and series use `placeholderData: prev => prev`. A range change keeps the old chart under the RefetchBar; "pending" means `isPending && !data` only.
- Stable keys: the cluster id; for attention items kind + clusterId + target.
- Nothing animates on refresh. **The `data-new` fade is removed** (own `fix(estate)` commit). A finding that arrives is announced in a polite live region and carries the word "New" until the next refresh.
- The only motion is the popover fade (`--as-duration-fast`) and the disclosure `Collapse` (base duration, `--as-ease`); both are zero under reduced motion, and the skeleton pulse stops. `LoadingState` fades in after 150 ms.

### D11. URL state

- **Kernel:** `kernel/routing/roots.ts` gives the index route a generic `validateSearch: keepScalarParams` (keeps string and number values, drops the rest; knows no estate key). Run `npm run typecheck` and grep `to: '/'` and `to="/"` callers: none may need to pass `search` afterwards.
- **Estate:** `features/estate/search.ts` `parseDashboardSearch` reads `useSearch({from:'/'})` strictly: `range ∈ METRIC_RANGES` (default 1h, omitted when default); `split = cluster`; `view = cards | table`; `system` (system id), `env` (uuid), `health = attention | healthy`; `healthy = show | hide`. Unknown values are ignored. Writes use `navigate({to:'.', search: prev => …})`, which keeps the scroll. A test asserts that the `EstateRange` values equal `METRIC_RANGES` through the generated OpenAPI enum.

### D12. RangePicker

`features/metrics/RangePicker.tsx` moves to `kernel/metrics/RangePicker.tsx` (estate has no lint edge to metrics); consumers are metrics and estate.

### D13. Freshness and pause

The global FreshnessBar stays the only live/paused indicator and the only pause control (data-freshness, ADR-0118). The toolbar shows only the Dashboard's own facts: "Read 6s ago · 22 of 24 clusters current, 2 stale"; "Refreshing paused" when paused; "The latest read failed · showing the read from 2m ago [Retry]".

### D14. Grid placement hint on `estate.dashboard`

None. No consumer needs one, and the slot props stay `object`.

### D15. Tokens

- **No new tokens.** Panels: `--as-surface-raised` + 1px `--as-border`, radius sm, flat. Text `--as-text`; captions, units, ages `--as-text-dimmed`; links `--as-link`. Status: `--as-danger` (Critical, Unreachable, Failed) and `--as-warning` (Warning, Degraded, Stale, Partly reachable, firing > 0), always with a word and an aria-hidden glyph. Charts: `--as-chart-1/2/3`, `--as-chart-grid`, `--as-chart-axis`. Focus `--as-focus-ring`; skeleton `--as-skeleton`.
- Dead letters above 0 are not coloured; a rising backlog is stated, not coloured; environment colour is not painted.
- **Contrast:** `theme.contrast.test.ts` already measures `--as-chart-3` (lines 168 and 286) and lists `--as-surface-raised` as a surface. Read `theme.contrast.test.ts:160-195,280-295` first and add only pairs that are not there yet: the dashed ghost line at its stroke width, if the test measures solid fills only, and the warning/danger text tints on `--as-surface-raised` if `TINTED_ON` does not cover them. Otherwise state that the existing pairs cover this page.
- A step change is a value change to an existing semantic token (not a new token). It is recorded in ADR-0245 with before and after ratios for both schemes, and every existing consumer of `--as-chart-3` is re-measured.

### D16. Rule, spec and ADR changes

- **ADR-0245** (`docs/adr/0245-the-estate-charts-read-history-in-one-cached-per-caller-read.md`) supersedes ADR-0238 decision 1 (ordered causes) and decision 4 (two requests), plus the ranked cap; it records undeclared metrics not stored, the per-replica "first seen" since, the health and node totals not being withheld, no new dependency with the ctx7 facts, small multiples instead of a categorical palette, and when to revisit a rollup table (past 200 clusters at 7d).
- **Spec deltas:** estate-view (ordered causes; one read for state plus one for history; since; cards or table with the healthy fold; sparkline not reported; new totals; ADDED estate over time), operator-ui (the Dashboard layout and states), metrics (15m step; full bucket grid; ADDED "A counter a system does not report is not stored"), data-freshness (the Dashboard's own summary beside the global indicator).
- **Rules:** none changed.

## Layout

```
Legend: [!] danger word+glyph  [~] warning word+glyph  ≈ estimate  ┆ gap  ┄ previous window  (i) about  → full view

=== 1440 MIXED ===
header: Dashboard / "Every cluster you may read, worst first."
toolbar: Range [15m|1h|6h|24h|7d]   Read 6s ago · 22 of 24 current, 2 stale   [Find across clusters Ctrl K]
Needs attention (i)                          4 of 4 · → Alerts
  [!] 3 clusters need attention: 1 critical, 1 unreachable, 1 warning. 1 held operation.
  SEVERITY    CLUSTER               CAUSE                          SINCE
  [!]Critical kafka-prod-eu  prod   2 partitions have no leader    Seen 12m · 03:41
  [!]Unreach. artemis-pay    prod   No broker answers              Seen 4m · 03:49
  [~]Warning  rabbit-orders  stg    3 alerts firing                38m · 03:15
  Notice      Installation          Purge on orders.dlq waits      1h · 02:51
KPI: Clusters | Nodes | Backlog (≈, sparkline, change) | In flight | Consumers | Dead letters | Firing alerts
Throughput (i) 1 min buckets  → | Backlog (i) 1 min buckets  →     (notes under each; [ ] Split by cluster)
Clusters (i)  System Environment Health  [Cards|Table]
  Artemis · 11 clusters · 1 needs attention: one card, then tiles
  Kafka · 9 · RabbitMQ · 4 ...
Top backlogs (i) 10 · 34 more → | Stalled subscriptions (i) 3 →
Recent changes (i) 15 newest → Audit

=== 1440 HEALTHY ===
Needs attention: "Nothing needs attention across 24 clusters." (one line, text colour)
KPI all neutral; both charts above the fold; tiles only, 3 per row. No amber, no red, no badge fill.

=== 1920 ===  toolbar one row; KPI 7 in a row; charts 2 cols; cards 4 per row; Top | Stalled | Recent in 3 columns (DOM order unchanged).
=== 212 CLUSTERS === "200 of 212"; per-system healthy fold with [Show 44]; Notice: "12 clusters are not listed. The 200 that most need attention are kept, so every cluster not listed was ranked healthy."
=== 1280 === freshness summary on its own reserved line; KPI 4 + 3; charts 2 cols; cards 2, tiles 3; Recent full width.
=== ~1024 === KPI 4+3; charts 1 col; cards 2; tiles 2; lists stacked; no page-level sideways scroll.
=== FIRST LOAD === real toolbar controls; 3 skeleton attention rows; 7 KPI skeleton tiles; 2 ChartPanels at CHART_HEIGHT; 1 heading + 2 rows of skeleton tiles; 4 rows per list.
```

Grid: `Overview.module.css`, `container-type: inline-size` on the root; container breakpoints at roughly 100rem, 70rem, 58rem and 50rem; logical properties only.

## States

| Panel | Loading | Empty estate | Filtered-empty | Error | Partial read | Unreachable cluster |
|---|---|---|---|---|---|---|
| Toolbar | "Reading the estate…" | "No clusters yet" | n/a | "The latest read failed · showing the read from 2m ago [Retry]"; with no data the page is one ErrorState | "22 of 24 current, 1 stale, 1 unavailable" | counted as unavailable |
| Attention | 3 skeleton rows | not rendered; NoClusters below | never filtered | ErrorState (page) | "Nothing reported needs attention, but the read is incomplete: <reasons>" | a row "Unreachable · No broker answers" |
| KPI | 7 Stat skeletons | not rendered | not filtered | last figures + toolbar line | "≈" + "Estimate: <reason>" | left out of totals and named; never 0 |
| Over time | ChartFrame LoadingState | not rendered | not filtered | inline ErrorState + Retry, rest intact | notes name withheld / not reported / no samples | NO_SAMPLES or UNREADABLE named |
| Clusters | heading + skeleton tiles | NoClusters + RegisterCluster | EmptyState filtered + Clear filters | last data | Unavailable or Stale on that card | "Unreachable · last seen 4m ago"; every figure "Unavailable: <reason>" |
| Lists | 4 rows | not rendered | n/a | n/a | empty text + "(the read is incomplete)" | its subscriptions absent; the partial line says why |
| Recent changes | 4 rows | "No change has been audited recently." | n/a | UNAVAILABLE Notice | n/a | n/a |

Special cases: **alerting off** (tile "Off: Alerting is turned off in this installation", no alert rows); **alerts withheld** (tile "Withheld" + reason); **consumer health off** (Stalled reads "Consumer health is turned off in this installation", never "none"); **audit restricted** (RESTRICTED Notice); **partial member** (the cluster is withheld from every series and named; its sparkline reads Withheld); **more than 200 clusters** ("200 of 212" plus the cut Notice, truthful because of the ranked cap; series BEYOND_LIMIT "12 more clusters are not shown"); **Kafka** (backlog "≈" + "Estimate: Kafka lag from committed offsets"; dead letters Not applicable; in-flight, added, acked "Not reported by Kafka"); **RabbitMQ** (added and acked "Not reported by RabbitMQ", no zero line); **paused** (toolbar "Refreshing paused", neither query refetches); **hidden tab** (no requests); **series all withheld** (EmptyState "Withheld: you read only some subscriptions on every cluster"); **series empty** ("Nothing to plot in this window. A newly registered cluster has no history yet; rates need two samples."); **comparison not covered** ("No comparison: …").

## Scale

- **1 cluster:** attention 0 to 4 rows; KPI "1 cluster · All healthy"; charts equal that cluster, split disabled; one group with one card or tile.
- **20 to 30 clusters:** attention shows 8 rows plus "Show N more"; healthy tiles 3 per row at 1440 and 4 at 1920, about one screen.
- **200 or more:** attention 8 shown, "Show more" up to the server's 50, then "N not listed → Alerts"; attention cards capped at 12; more than 96 healthy folds per system with no sparklines on tiles; the ranked cap with a truthful notice; series show the total plus at most 5 plus Others and at most 20 left-out entries; DB cost is fixed per bucket, not per viewer. A 7d build scans a week of samples for up to 200 clusters, accepted up to the bound, with the rollup table recorded as the next step.

## Risks / Trade-offs

- The second read supersedes ADR-0238 decision 4. It is bounded per bucket and per range, not per viewer; a slow database fails history alone.
- The undeclared-metrics fix touches the scrape write path and the `cluster_kind` schema (baseline edit; the database is recreated, allowed before stable). Kafka and RabbitMQ throughput charts become empty with a reason instead of a false zero. Honest, but visibly emptier for estates without Artemis. The baseline edit collides with parallel changes: rebase onto the latest main before the PR, re-apply the edit if another change touched `0001-baseline.sql`, and delete stale `target/classes/db/changelog` copies (30-lessons) before the narrow tests.
- `ClusterRow.inFlight` becomes a `Measure`: breaking (`!`); oasdiff flags it, and the Java and TS clients regenerate.
- The "first seen" since differs per replica and resets on restart; it is worded as such (D5).
- Index-based crosshair sync relies on the identical grid; a test asserts every series length equals the grid length.
- The healthy fold threshold of 96 is a judgement call; the URL overrides it.
- Health counts cover every visible cluster while cards cover 200; the bound says so.
- Previous-window reads double the scan window. At 7d with 7d retention there is never a comparison, and the note says so.
- Moving RangePicker touches the metrics feature (import path only). The f1 builder changes three evaluators; their tests assert critical-first ordering.

## Critic corrections

All applied (chart-3 contrast task narrowed; non-goal/token contradiction resolved in D15; server 15m step; baseline rebase; contract check task; MCP budget task; range enum guard; withholding rule for totals; focus after Show; cap test; healthSince pruning; sweep states; index-route typecheck; dependency non-goal reworded) except one:


## Open choices for the user

1. **Pause control in the Dashboard header** versus the one global FreshnessBar control. Recommendation: global only; the toolbar says "Refreshing paused". Moving it would amend ADR-0118 for every screen.
2. **Persist health-level transitions** (a `level_since` column per health store, plus Artemis) versus in-memory "Seen since". Recommendation: in-memory now, worded honestly.
3. **Messages added counts fan-out** per subscription versus a de-duplicated producer rate (needs per-destination counters and an OpenBroker change). Recommendation: label it now, producer rate as a follow-up.
4. **Environment names for viewers without `environment:read`.** Recommendation: yes; it is only the name of where a visible cluster lives.
5. **Healthy fold threshold** (96). Recommendation: 96, with `?healthy=show|hide` as the override.
