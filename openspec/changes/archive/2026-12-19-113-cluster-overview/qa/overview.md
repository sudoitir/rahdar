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

## Second round (ux-reviewer findings)

Before: `web/.sweep/after` and `web/.sweep/live-degraded`, with the reviewer's click-through shots. After: `web/.sweep/ui-pass-2` at 1440, 1280 and 200% zoom, light, dark
and system: 476 captures, 365 passed; 76 failed with `ENOSPC` (the disk filled during the run) and were captured again
in `web/.sweep/ui-pass-2-retry` (topology-rabbitmq and topology-fixture-artemis-24-split: 98 captures, 0 failed); 35
are topology-kafka scenes, which wait for a broker box while the stack's Kafka is stopped (not captured this round).

### overview-12 [S2 · design · base] Figure reasons cut at about 25 characters with no recovery (S2-1)
- Where: `web/src/ui/Stat.tsx`, `Stat.module.css`, `web/src/ui/useTruncated.ts`, `web/src/ui/overview/FigureBand.tsx`
- Evidence: before `after/overview/overview-kafka/1440-dark-default.png`: "Apache Kafka does no…"; `after/overview/overview-fixture-never-contacted/1440-light-default.png`: "No node has answere…" in seven cells.
- Fix: reasons wrap to two lines with a title when still cut (the truncation check now sees a line clamp); a reason
  every unknown figure shares is said once under the band, as its description; cells reserve two lines, loading too.
- Status: fixed (`ui-pass-2/overview/overview-kafka/1440-dark-default.png`: "Apache Kafka does not report messages
  added." whole; `overview-fixture-unreachable`: one sentence under the band; zoom 200 readable).

### overview-13 [S2 · design · page] Health said Healthy over a list of critical items (S2-2)
- Where: `web/src/ui/overview/attentionFact.ts`, `HealthSummary.tsx`, `features/overview/words.ts`, `features/clusters/TopologyHealth.tsx`
- Evidence: before `live-degraded/overview/overview-kafka/1440-light-default.png`: Healthy badge, Critical rows below.
- Fix: the card leads with "N critical and M warning items need attention" in strong weight, on the Overview and
  Topology; "at least" when the list is cut.
- Status: fixed (`ui-pass-2/overview/overview-fixture-long/1440-light-default.png`: "7 critical and at least 13 warning
  items need attention"; `topology-fixture-kafka-30-urp`: "1 warning item needs attention").

### overview-14 [S2 · design · base] Attention detail cut with no recovery; rows without time or Open misaligned (S2-3, S3-9)
- Where: `web/src/ui/overview/AttentionList.tsx`, `AttentionList.module.css`
- Evidence: reviewer `shots/focus24.png`: the two "Artemis" rows sit about 11 px right of the rest.
- Fix: a subgrid with fixed since and Open tracks; the detail has a title when cut at two lines.
- Status: fixed (live overview: every column on one line).

### overview-15 [S2 · content · base] "No recent activity." when a source failed (S2-4)
- Where: `web/src/ui/overview/ActivityList.tsx`, `features/overview/ClusterOverview.tsx`
- Fix: "Recent activity is incomplete." then the reasons; "No recent activity" only when every source answered.
- Status: fixed (`ui-pass-2/overview/overview-kafka/zoom200-light-default.png` with Kafka stopped).

### overview-16 [S2 · content · page] Metrics named the same quantities differently (S2-5)
- Where: `web/src/features/metrics/MetricsView.tsx`, `MetricsView.test.tsx`
- Fix: Messages waiting, Messages added, Messages acknowledged, Consumers; chart titles unchanged.
- Status: fixed (`ui-pass-2/metrics/metrics/1440-light-default.png`).

### overview-17 [S3 · design · base] Not reported shown as a bold number (S3-7)
- Where: `web/src/ui/overview/FigureBand.module.css`
- Fix: the word at text size and weight; still shown with its reason.
- Status: fixed (`ui-pass-2/overview/overview-kafka/1440-dark-default.png`).

### overview-18 [S3 · interaction · base] Only the figure's name was a target; underlines everywhere (S3-8, S3-10)
- Where: `FigureBand.module.css`, `ActivityList.module.css`, `web/src/ui/InlineLink.module.css`, `OverviewLink.tsx`, `nodeColumns.tsx`
- Fix: stretched links over figure cells and activity rows (one tab stop each), hover fill and underline under the
  pointer, a focus ring inside the cell or row; figure names, activity sentences and node names underlined only on
  hover and focus; footer links, "Open" and running text keep theirs. axe passes in every capture.
- Status: fixed (hover and focus checked in a browser, light and dark).

### overview-19 [S3 · content · base] "Succeeded" on every activity row (S3-11)
- Where: `features/overview/words.ts`
- Fix: the outcome only when it is not Succeeded.
- Status: fixed.

### overview-20 [S3 · content · page] A refused topology read in Nodes was an amber notice (S3-14)
- Where: `features/overview/ClusterOverview.tsx`
- Fix: neutral, ending "It is read again with the next refresh."
- Status: fixed (`ui-pass-2/overview/overview-kafka/zoom200-light-default.png`).

### overview-21 [S4 · design · base] Lone system figure a 288 px card; mixed loading forms; duplicate next step (S4)
- Where: `FigureBand.tsx` (`alignWith`), `ui/overview/Placeholder.tsx`, `OverviewSkeleton.tsx`, `ClusterOverview.tsx`
- Fix: the system band follows the key figures' tracks; bars instead of spinners on the first load; "Check the
  connection settings" only on the health card.
- Status: fixed (`ui-pass-2/overview/overview-fixture-degraded`, `overview-kafka/*-loading`,
  `overview-fixture-never-contacted`).

### overview-22 [S4 · test data · sweep] Fixture contradictions (S4)
- Where: `web/scripts/sweep/overview.ts`
- Fix: the long fixture is 49 of 50 everywhere, names only broker-50 as not answering, sorts its attention items;
  Classic is one broker everywhere.
- Status: fixed.

### overview-23 [S4 · a11y · shell] The freshness mark's focus looked invisible (S4)
- Where: `web/src/kernel/shell/FreshnessMark.module.css`
- Evidence: reviewer `shots/focus24.png`.
- Finding: not reproduced. Reached by Tab and by Shift+Tab, on the QA image and on the dev server, in Live and
  Polling, the mark draws the standard ring (`--as-focus-ring`, 2 px accent) round its dot and word; the shot shows its
  tooltip fading in with focus elsewhere. No change.
- Status: not a defect.

## Third round (final ux-reviewer findings)

Before: `web/.sweep/final` (612 captures). After: `web/.sweep/ui-pass-3` at 1920, 1440, 1280 and 200% zoom, light, dark
and system, every state: 612 captures, 606 passed. The 6 failures were the capture machine, not the page: one
`net::ERR_NETWORK_CHANGED`, four 30 s settle timeouts in the same minutes (topology node-panel, open-all and the
rabbit fixture), and one axe contrast hit on a topology tile's role and the command palette's label in the
read-only Kafka capture. Retaken in `web/.sweep/ui-pass-3-retry` (those routes and states at 1920, 1440 and 200%: 77
captures, 0 failed).

### overview-24 [S1 · design · base] Healthy badge beside "4 critical and 3 warning items need attention" (S1)
- Where: `web/src/ui/overview/HealthSummary.tsx`, `attentionFact.ts`, `features/overview/words.ts`, `features/clusters/TopologyHealth.tsx`
- Evidence: `final/overview/overview-artemis/1440-light-default.png`: a neutral "Healthy" badge, then a strong sentence.
- Fix: two markers with terms, "Cluster [Healthy]" and "Open items [4 critical] [3 warning]", each badge in its own
  tone; "None" only of a complete list; the same card on Topology.
- Status: fixed (`ui-pass-3/overview/overview-artemis/1920-light-default.png`, `overview-fixture-long`: "at least 13
  warning"; `HealthSummary.test.tsx`, `TopologyView.test.tsx`).

### overview-25 [S2 · design · base] Attention subjects starved and indistinguishable (S2-2)
- Where: `web/src/ui/overview/AttentionList.tsx`, `.module.css`
- Evidence: `final/overview/overview-fixture-long/1440-light-default.png`: "orders.segment-01.segment-02.segment-03.…"
  four times, the message column half empty.
- Fix: the subject track is `minmax(16rem, 1.4fr)` and shortened in the middle (`MiddleTruncate`), its whole text in
  the title and to assistive technology; "Open <subject>".
- Status: fixed (`ui-pass-3/overview/overview-fixture-long/*`: "…-12.terminal" kept; `AttentionList.test.tsx`).

### overview-26 [S2 · design · base] Twenty rows of attention buried the figures (S2-3)
- Where: `web/src/ui/overview/AttentionList.tsx`, `attentionFact.ts` (`notesNotListed`)
- Evidence: `final/overview/overview-fixture-long/1440-light-default.png`: Key figures start at 1,110 px; five health
  bullets repeat rows.
- Fix: seven rows, then "Show all N" in place (focus kept, no scroll jump); identical items are one row with "×N";
  "and N more, not shown" once open; a health note that opens with a listed subject is dropped.
- Status: fixed (`ui-pass-3/overview/overview-fixture-long/1440-dark-default.png`: figures at 700 px; the live stack's
  three identical alert rows are one "×3" row in `overview-artemis`).

### overview-27 [S2 · design · base] No-answer states shouted (S2-4)
- Where: `web/src/ui/overview/FigureBand.tsx`, `web/src/ui/Stat.tsx` (`unavailableMark`, `describedBy`), `features/overview/ClusterOverview.tsx`
- Evidence: `final/overview/overview-fixture-unreachable/1440-dark-default.png`: seven bold "Unavailable"; Nodes a
  monospace bullet list.
- Fix: "—" at text size, dimmed (the word stays for assistive technology), Withheld and Not reported in words at the
  same size; each reason once under the band, named per figure. Nodes keeps its table, each node "Did not answer";
  a list that could not be read is an EmptyState.
- Status: fixed (`ui-pass-3/overview/overview-fixture-unreachable/*`, `overview-fixture-withheld/*`,
  `overview-kafka/*`; `FigureBand.test.tsx`, `ClusterOverview.test.tsx`).

### overview-28 [S2 · design · base] The trend was three dots and said nothing of its gaps (S2-5)
- Where: `web/src/ui/overview/Sparkline.tsx`, `sparkPaths.ts`, `features/overview/words.ts` (`rateSpark` readouts)
- Fix: a faint dashed run under missing samples, "3 of 30 samples, last hour", "Not enough samples for a trend"
  below two (the figure stays), and a readout under the pointer or the arrow keys, announced from the keyboard.
- Status: fixed (`ui-pass-3/overview/overview-fixture-degraded/*`, both schemes; `Sparkline.test.tsx`).

### setupreview-1 [S2 · design · page] The review was a wall of cards (S2-6)
- Where: `web/src/features/setupreview/FindingCard.tsx`, `SetupReviewView.tsx`, `SetupReview.module.css`
- Evidence: `final/setupreview/setup-review/1440-light-default.png`: three findings fill 1,700 px, each with a
  Columns picker.
- Fix: one row per finding (severity, title, where, first seen in the console's clock), opened by a disclosure to
  its evidence, fix and actions; a lone critical finding opens by itself; no Columns menu on the evidence; the
  severity key under the findings, apart from the filters.
- Status: fixed (`ui-pass-3/setupreview/setup-review/1440-light-default.png`: the review fits one screen;
  `setupreview.test.tsx`, `setupreview.browser.test.tsx`).

### overview-29 [S3 · design · base] A figure's tone was a colour stripe on a divider (S3-7)
- Fix: a Warning or Critical badge under the value, the cell tinted with `--as-tone-*-bg`. In the label's line it
  cut "Messages waiting" at 1440, so it went under the value.
- Status: fixed (`ui-pass-3/overview/overview-artemis/*`: Dead letters Warning, Firing alerts Critical; axe passes
  in both schemes).

### overview-30 [S3 · design · base] Reserved cell heights, wrapping labels, a full-width orphan at 200% (S3-8)
- Where: `web/src/ui/overview/FigureBand.module.css`, `bandLayout.ts`
- Fix: heights from content; one-line labels with a title when cut; `packBand` keeps two figures in the last row
  (the trend widens) or lays even rows (7 plain figures in threes: 3, 2, 2 on six tracks).
- Status: fixed (`ui-pass-3/overview/overview-fixture-long/zoom200-*`, `overview-kafka/zoom200-*`; `FigureBand.test.tsx`
  walks every count from 1 to 9 at every width from 1 to 12).

### overview-31 [S3 · design · page] Two heading sizes; Topology's attention below the diagram (S3-9)
- Fix: the system's figures are an h2 section; Topology reads Health, Needs attention, figures, diagram.
- Status: fixed (`ClusterOverview.test.tsx` heading order; `ui-pass-3/topology/*`).

### overview-32 [S3 · reliability · page] The subtitle and the system figures arrived late on the first load (S3-10)
- Fix: the subtitle's line held; the skeleton has the system figures' section and one cell on the key tracks.
- Status: fixed (`ui-pass-3/overview/overview-artemis/*-loading.png`; CLS check passes on every loading capture).

### metrics-1 [S3 · design · base] Latency under the table heading; vertical dashed grid (S3-11)
- Where: `web/src/features/metrics/MetricsView.tsx`, the metric charts, `kernel/metrics/axis.ts`, `MetricChart.tsx`
- Fix: the latency panel above "This window as a table"; `gridAxis="x"` (horizontal lines in `@mantine/charts`)
  and a solid faint stroke, on every metric chart.
- Status: fixed (`ui-pass-3/metrics/metrics/*`, `rabbitmq-shared/metrics/*`).

### overview-33 [S3 · design · token] Slashed zero in figures and times (S3-13)
- Finding: Atkinson Hyperlegible Next draws its zero slashed and has no unslashed alternate; `"zero" 0`, `ss01`–
  `ss05` and `cv01`–`cv05` all render the same glyph (Chromium, the bundled variable font).
- Status: not changed. An unslashed zero for figures needs a second face, a token and font decision for an ADR.

### overview-34 [S4 · content · page] Polish (S4)
- Open links are named "Open <subject>" and keep the shared link focus ring with its offset; never-contacted Nodes
  reads "The nodes are listed here once Rahdar reaches the cluster."; Setup review times use the console clock with
  the full time in a title; the severity key is apart from the filter pills; a failed first read says "The cluster's
  overview could not be read. …" with a filled Retry and links to Topology and Alerts.
- Status: fixed (`ui-pass-3/overview/overview-artemis/*-error.png`, `setupreview/*`).
