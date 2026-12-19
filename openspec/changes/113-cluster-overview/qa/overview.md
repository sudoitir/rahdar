# QA log: cluster Overview, Topology, Metrics and Setup review (UI pass)

Before: `web/.sweep/before/{overview,topology,metrics,setupreview}` (612 captures). After: `web/.sweep/ui-pass` at
1440, 1280 and 200% zoom, light, dark and system, every state and scene: **476 captures, 0 failed** (axe, overflow, CLS,
console, CSP, foreign requests).

### overview-1 [S3 · design · base] Seven key-figure tiles wrapped 6 + 1, tall cards for one number
- Where: `web/src/ui/overview/FigureBand.tsx`, `FigureBand.module.css`
- Evidence: before `overview-fixture-degraded/1440-light-default.png`: "Firing alerts" alone on a second row, the rate
  tile spanning two tracks; every tile 126 px tall with an empty half; the single "Addresses" tile a lone card.
- Fix: one framed strip with hairline dividers, packed by `bandLayout.ts` (one row when it fits, even rows otherwise,
  spare tracks to the trend or the last cell), cells capped at 18 rem in a short band, every cell reserving label,
  figure and one line.
- Status: fixed (`ui-pass` 1440: seven figures on one row; 1280: 4 + 3; zoom: 3 + 3 + 1; `packBand` tests in
  `FigureBand.test.tsx` prove no row ends in a hole for 1 to 9 figures at 1 to 12 columns).

### overview-2 [S2 · design · base] The "Messages added" trend drew nothing for sparse samples
- Where: `web/src/ui/overview/Sparkline.tsx`
- Evidence: before `overview-fixture-degraded/1440-dark-default.png`: "last hour" under an empty tile; the three
  samples sit between gaps, and the chart library draws no segment for a point with no neighbour.
- Fix: a plain SVG path in `--as-chart-1` with `vector-effect: non-scaling-stroke`, broken at every gap, and a dot
  for a sample with no neighbour (`sparkPaths.ts`); the trend and its window share the line under the figure.
- Status: fixed (dots visible in both schemes in `ui-pass`; `Sparkline.test.tsx` holds gaps and lone samples).

### overview-3 [S3 · design · page] "Topic names not listed 0" read as noise
- Where: `web/src/features/overview/words.ts`, `web/src/features/clusters/TopologyHealth.tsx`
- Evidence: before `overview-kafka/1440-light-default.png`: a sixth Kafka cell counting nothing.
- Fix: `QUIET_WHEN_ZERO` drops `topicNamesOmitted` at zero on the Overview and in Topology; zero problem counts stay.
- Status: fixed (`ui-pass` `overview-kafka` and `topology-kafka` show five cells). Server note in the report.

### overview-4 [S2 · design · base] Recent activity wrapped the outcome and long sentences over five lines
- Where: `web/src/ui/overview/ActivityList.tsx`, `ActivityList.module.css`
- Evidence: before `overview-kafka/1440-light-default.png` ("Succeeded" on its own line) and
  `overview-artemis/1440-dark-default.png` (alert-rule sentences five lines tall).
- Fix: subgrid columns (time, kind, sentence, who, outcome) shared by every row; the sentence one line with an
  ellipsis and a title when cut; below 30 rem the sentence takes a second line.
- Status: fixed (`ui-pass` 1440, 1280 and zoom: one row per event, columns aligned).

### overview-5 [S1 · a11y · base] Activity links failed target-size once rows were one line
- Where: `web/src/ui/overview/ActivityList.module.css`
- Evidence: first `ui-pass` run: axe `target-size` on two row links in `overview-artemis` (1440, all schemes).
- Fix: the sentence's link is a block one target tall (1.5 rem), the ellipsis on the link.
- Status: fixed (axe clean in the final sweep).

### overview-6 [S3 · design · page] Nodes: a "Columns 1" control, Role cut, Version hidden at half width
- Where: `web/src/features/overview/nodeColumns.tsx`, `ClusterOverview.tsx`
- Evidence: before `overview-kafka/1440-light-default.png`: "Broker and controller (lea…", Version hidden behind
  "Columns 1"; `overview-fixture-long/1280-light-default.png`: 50 node rows made the page a node list.
- Fix: four columns (Answered dropped: the state and "N of M answered" say it), `columnsMenu={false}`, at most ten
  nodes, worst first, then "and N more in Topology".
- Status: fixed (`ui-pass` 1440: all four columns, Role whole; long fixture: ten rows and "and 190 more").

### overview-7 [S4 · design · base] Health card spent a line on its one action; withheld nodes read as a warning
- Where: `web/src/ui/overview/HealthSummary.tsx`, `ClusterOverview.tsx`
- Evidence: before degraded and unreachable fixtures: "Open Topology" alone on the card's last line;
  `overview-fixture-withheld`: an amber "Nodes not shown" for a missing permission.
- Fix: the action sits at the end of the heading line; a withheld node list is a neutral notice.
- Status: fixed (`ui-pass` degraded and withheld captures).

### overview-8 [S2 · performance · base] Metrics' current values grew after first paint (CLS 0.013 to 0.0157)
- Where: `web/src/ui/overview/FigureBand.tsx`
- Evidence: before `report.json`: `metrics` default, empty and error over 0.01; the band grew 43 px when
  "Unavailable" arrived with its reason and "no comparison in this window" under it.
- Fix: every cell reserves one line under the figure in loading and loaded states alike; a figure that is not known
  shows its reason and no detail.
- Status: fixed (CLS within 0.01 on every `metrics` capture of the final sweep).

### overview-9 [S2 · reliability · page] Topology node scenes timed out
- Where: `web/scripts/sweep/topology.ts`
- Evidence: before `report.json`: `node-panel`, `keyboard-panel`, `deep-link-node` `locator.waitFor: Timeout`; the box
  shows "artemis-primary", the panel is titled "artemis-primary:61616".
- Fix: the panel heading is matched with an optional `:port`.
- Status: fixed (every topology scene passes).

### overview-10 [S2 · reliability · page] Loading captures showed the boot splash, not the view
- Where: `web/scripts/sweep.ts`
- Evidence: `ui-pass` first run, `overview-artemis/1280-dark-loading.png` and metrics: "Loading…" splash; the dev server
  mounts the app after the fixed 1.5 s pause.
- Fix: a loading capture waits for `#boot-status` to go first. That surfaced React's development warning from TanStack
  Router's lazy route component on `metrics` loading; the route lists it in `expectedConsoleErrors` (not emitted by a
  production build; reported to the kernel owner).
- Status: fixed (loading captures show the skeletons).

### overview-11 [S3 · design · page] Metrics said "Each point is a NaNd bucket." in its empty state
- Where: `web/scripts/sweep/routes.ts`
- Evidence: `ui-pass` `metrics/1280-light-empty.png`: the sweep's empty answer had `step: '15s'`; the server sends an
  ISO-8601 duration.
- Fix: the fixture sends `PT15S`.
- Status: fixed in the sweep; `MetricsView.windowNote` still prints NaN for a step it cannot parse (reported).
