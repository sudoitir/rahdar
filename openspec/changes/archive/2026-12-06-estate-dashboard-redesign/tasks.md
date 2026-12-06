## 1. Backend

- [x] 1.1 `ClusterHealth.Notes` builder (critical, degraded, unread), used in `platform/clusters/HaStateEvaluator.java`, `system/kafka/KafkaHealth.java` and `system/rabbitmq/RabbitMqHealth.java`. Commit as `fix(clusters)`. Check: `./mvnw -Dtest='KafkaHealthTest,RabbitMqHealthTest,HaStateEvaluatorTest' test`.
- [x] 1.2 Declared metrics per kind: `platform/broker/KindInfo.java` gains `metrics`; `db/changelog/platform/clusters/changes/0001-baseline.sql` gets `cluster_kind.metrics text[] DEFAULT '{}' NOT NULL` before `cluster_id`; `ClusterKindStore` reads and writes it; `platform/clusters/ClusterKinds.reports()`; `platform/scrape/MetricSampleWriter.java` skips undeclared metrics. Commit as `fix(scrape)`. Rebase onto the latest main before the PR; if another change touched `0001-baseline.sql`, re-apply the edit; delete stale `target/classes/db/changelog` copies before running the narrow tests. Check: `./mvnw -Dtest='ClusterKindsTest,MetricSampleWriterTest' test`.
- [x] 1.3 `platform/scrape/MetricWindow.java`: the clamp lifted out of `feature/metrics/MetricQueryService.java`, which now calls it. Set the server's 15m default step to 60 s. Update `MetricQueryServiceTest` and `ranges.test.ts` for the new step. Check: `./mvnw -Dtest=MetricQueryServiceTest test`.
- [x] 1.4 `platform/scrape/MetricSamples.java`: `ClusterBucket`, `rateSeriesByCluster` and `gaugeTotalByCluster` (IN list, empty guard); `clusterGaugeTotal` delegates. Check: `./mvnw -Dtest=MetricSamplesTest test`, where batched results equal the per-cluster ones.
- [x] 1.5 `platform/clusters/ClusterEnvironmentIndex.environmentNames(Set<UUID>)`; `feature/alerting/AlertService.firingCounts` returns the earliest start plus the installation entry. Check: `./mvnw -Dtest='ClusterEnvironmentIndexTest,AlertServiceTest' test`.
- [x] 1.6 `feature/estate/EstateDigests.java`: `healthNotes` (at most 5) and the truncated count; `reportsAdded` and `reportsInFlight`; the in-memory `healthSince`, pruned to the digest's cluster set on each build and reset when the level changes. Check: `./mvnw -Dtest=EstateDigestsTest test` (pruning and reset covered).
- [x] 1.7 `feature/estate/EstateScope.java` (new): the worst-first rank and the cap at 200, shared by overview and series.
- [x] 1.8 `feature/estate/EstateOverviewService.java`: ranked cap; attention sort (severity, since desc, name); since and `sinceKind`; new totals (health, nodes, deadLetters, firingAlerts incl. installation); `inFlight` `Measure`; `NOT_REPORTED`; `environments`. Check: `./mvnw -Dtest=EstateOverviewServiceTest test`, including 212 clusters with a critical "zz…" one: it is kept, `clustersTruncated=12`, and every cluster cut ranks healthy.
- [x] 1.9 `feature/estate/web/EstateViews.java`: the overview additions plus the `EstateSeries` records; `withoutPoints` updated; then `feature/estate/mcp/EstateMcpTools.java`. Read `McpToolSchemaBudgetTest` to see whether output schemas count; if the new fields exceed the budget, raise it with a comment naming `healthNotes`, the `inFlight` Measure and the new totals. Check: `./mvnw -Dtest='EstateMcpToolsTest,McpToolSchemaBudgetTest' test`.
- [x] 1.10 `feature/estate/EstateRange.java`, `EstateHistory.java` (single-flight, NoCaller, keyed by bucket, 10 s timeout, failure held one step) and `EstateSeriesService.java` (withholding, left-out causes, top 5 + others, total, previous, coverage, accuracy). Check: `./mvnw -Dtest='EstateHistoryTest,EstateSeriesServiceTest' test`.
- [x] 1.11 `feature/estate/web/EstateController.java`: `GET /estate/series?range=` with `range` declared as an enum (typed in `schema.d.ts`) and a 400 `range-unknown` for any other value. Check: `./mvnw -Dtest=EstateControllerTest test`.

## 2. API generation

- [x] 2.1 `./mvnw -Dtest=OpenApiSnapshotTest test`, run twice (the first run rewrites `web/openapi.json`); then `npm --prefix web run gen:api` regenerates `web/src/kernel/api/schema.d.ts`. Never hand-edit either. Check: `git diff --stat web/openapi.json web/src/kernel/api/schema.d.ts`.
- [x] 2.2 Run oasdiff/japicmp as CI does. Use a breaking commit (`feat(estate)!:` with a `BREAKING CHANGE:` footer). Bump `Contract.VERSION` only if japicmp flags a plugin-API class; the OpenAPI DTO alone does not.

## 3. Web

- [x] 3.1 `web/src/kernel/time/ranges.ts`: set the 15m step to `PT1M`, `stepMs: MINUTE`. Check: `npx vitest run src/kernel/time`.
- [x] 3.2 `web/src/kernel/metrics/axis.ts`: add `bucketGrid` and `mergeByTimestamp({fill})`; `features/metrics/*Chart.tsx` pass the grid-filled data. Check: `npx vitest run src/kernel/metrics/axis.test.ts src/features/metrics/MetricsView.test.tsx`.
- [x] 3.3 Move `features/metrics/RangePicker.tsx` to `kernel/metrics/RangePicker.tsx` and update the metrics imports. Check: `npm run lint`.
- [x] 3.4 `web/src/kernel/routing/roots.ts`: index route `validateSearch: keepScalarParams` (generic, no estate keys). Run `npm run typecheck` and grep `to: '/'` and `to="/"` callers; none may need to pass `search`. Check: `npx vitest run src/kernel/routing`.
- [x] 3.5 `features/estate/search.ts`: `parseDashboardSearch` (range, split, view, system, env, health, healthy). A test asserts the `EstateRange` values equal `METRIC_RANGES` through the generated OpenAPI enum. Check: `npx vitest run src/features/estate/search.test.ts`. The assertion is a compile-time check against the generated `EstateSeries['range']` type plus the literal list.
- [x] 3.6 `features/estate/api.ts`: `useEstateSeries(range)` with `refetchInterval max(15 s, step)`, no background refetch, `placeholderData` prev; the overview query also keeps `placeholderData`.
- [x] 3.7 `features/estate/figures.ts`: count, rate, measure, change, signed. Check: `npx vitest run src/features/estate/figures.test.ts`.
- [x] 3.8 `features/estate/Panel.tsx`: the one chrome over `ui/Section` (about popover + `aria-describedby`, asOf, bound, link).
- [x] 3.9 `features/estate/DashToolbar.tsx`: range, freshness summary, failed-read line, Find.
- [x] 3.10 `features/estate/Attention.tsx` replaces `AttentionStrip.tsx`: delete the `data-new` fade and its CSS (commit `fix(estate)`); verdict sentence; since column; 8 rows + "Show N more" (focus stays on the control, which becomes "Hide"); polite live region.
- [x] 3.11 `features/estate/KpiBand.tsx` replaces `Totals.tsx`: 7 tiles over `ui/Stat`, a reserved sparkline slot (`aria-hidden`, the tile's text carries the change phrase), Backlog sparkline plus a change gated by coverage.
- [x] 3.12 `features/estate/Trends.tsx`: two ChartPanels, `syncId`, grid data, `connectNulls={false}`; previous ghost line; `ReferenceArea` coverage shading; notes and left-out disclosure; table disclosure; `ContributorStrip` for `?split=cluster`.
- [x] 3.13 `features/estate/ClusterGrid.tsx`, `ClusterCard.tsx`, `ClusterTile.tsx`, `clusterState.ts`: system groups and the needs-attention rule; card cap at 12; healthy fold (focus stays on the control); filters toolbar; cut notice. `ClusterTable.tsx` and `clusterColumns.tsx` gain the environment column, the `inFlight` `Measure`, `NOT_REPORTED` and the figures formatters; `RateSparkline.tsx` gets the not-reported state.
- [x] 3.14 `features/estate/TopLists.tsx` and `RecentChanges.tsx`: wrapped in Panel, using the figures formatters.
- [x] 3.15 `features/estate/EstateOverview.tsx` (new order, `OverviewSkeleton`, lazy fallback) and `Overview.module.css` (container queries, logical properties, attention row rule). `kernel/shell/HomeView.tsx` gets a one-line description.

## 4. Tests

- [x] 4.1 `features/estate/EstateOverview.test.tsx`, by role: healthy verdict only after a complete read; partial empty; error with retry, no zeros; stale line in the toolbar; no `data-new`; order of panels.
- [x] 4.2 `features/estate/KpiBand.test.tsx`: Off, Withheld, Unavailable, the estimate words, and the comparison suppressed below 80% coverage.
- [x] 4.3 `features/estate/Trends.test.tsx`: a gap renders as null rows; every series length equals the grid; notes for withheld and not-reported clusters; all-withheld state; history error alone; split disabled for one cluster.
- [x] 4.4 `features/estate/ClusterGrid.test.tsx`: attention cards first; the fold above 96; filtered-empty + Clear; unreachable never reads 0; Kafka shows "Not applicable" and "Not reported"; the view toggle is held in the URL; a 212-cluster fixture shows "200 of 212" and the cut Notice.
- [x] 4.5 Check: `(cd web && npx vitest run src/features/estate src/kernel/metrics src/kernel/routing src/features/metrics/MetricsView.test.tsx src/theme.contrast.test.ts src/theme.motion.test.ts && npm run typecheck && npm run lint && npm run format:check && npm run check:bundle)`.
- [x] 4.6 Read `web/src/theme.contrast.test.ts:160-195,280-295` first. Add only pairs not already there: the dashed ghost line at its stroke width, if the test measures solid fills only, and warning/danger text tints on `--as-surface-raised` if `TINTED_ON` does not cover them. Otherwise state that the existing pairs cover this page. Result: the existing pairs cover this page. `TEXT` (warning, danger, text-dimmed, link) is measured on every `SURFACES` entry including `--as-surface-raised`; `NON_TEXT` has `--as-chart-3` on `--as-surface-raised`, and contrast does not depend on stroke width, so the dashed ghost line needs no pair of its own. No pair added.

## 5. Sweep / QA

- [x] 5.1 `web/scripts/sweep/routes.ts`: Dashboard states healthy, mixed, 212 clusters, partial, error, loading, empty, filtered-empty, history error, alerting off, `kafka-only` (all left out, not reported), `split=cluster`, `view=table`.
- [x] 5.2 `just qa-up dash 18480 demo && RAHDAR=http://127.0.0.1:18480 npm --prefix web run sweep -- --label dash --only estate --widths 1024,1280,1440,1920 ; just qa-down dash`: light and dark; axe; overflow; CLS = 0 across two 15 s refreshes; a reduced-motion pass; one `dir=rtl` capture at 1440 per scheme. Open and judge every capture, fix what you see, recapture, and record the flows run and captures reviewed in the PR.

## 6. Docs / ADR / rules

- [x] 6.1 `docs/adr/0245-the-estate-charts-read-history-in-one-cached-per-caller-read.md` (Proposed here; Accepted with the change): supersedes 0238 decisions 1 and 4 plus the ranked cap, and sets ADR-0238's status line to "accepted; decisions 1 and 4 superseded by [ADR-0245](…)" (the only edit allowed to an accepted ADR); records undeclared metrics not stored, first-seen since, totals not withheld, no new dependency (ctx7 facts) and small multiples instead of a palette, with before and after contrast ratios if a token step changes.
- [x] 6.2 The four spec deltas under `openspec/changes/estate-dashboard-redesign/specs/`. Check: `openspec validate --strict estate-dashboard-redesign`.
- [x] 6.3 `proposal.md` references ADR-0238, 0220, 0157, 0158, 0118 and 0245. No rule-file changes.
