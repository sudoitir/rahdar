---
name: rahdar-charts-and-investigation
description: >
  Use when adding or changing a chart, a sparkline, a time range, a live window, a metric or lag figure, an
  alert page or alert condition, or any link that takes an operator from a symptom to its cause in Rahdar.
  Gives the chart part to use and its contract, how a gap and a silent node are drawn, how backlog and lag
  are said, and what an investigation carries from page to page.
---

# Charts and investigation

An operator opens a chart to answer one of four questions: is it real, when did it start, is it getting worse, what
changed just before. A chart that answers none of them is decoration. Paths are under `web/src/`.

## Which part

| Need | Use |
| --- | --- |
| One measure over time | `TimeChart` in a `ChartPanel` (`kernel/metrics/`) |
| One metric a plugin publishes | `MetricChart` |
| A trend in a card, read at a glance | `Sparkline` (`ui/overview/`) |
| What arrives, waits and leaves, now | `Lane` (`ui/lane/`), `LaneRow` (`kernel/lanes/`) |
| Metrics someone puts together themselves | a board (`features/boards/`); a new metric goes into `BOARD_METRICS` |

`GET /metrics/query` answers one metric over many clusters as a total, by cluster or by subscription, with the largest
first, the window before and what is left out. Ask it before writing another endpoint for a chart.

`DepthChart`, `ThroughputChart`, `ConsumersChart`, `NodeSplitPanels`, `LatencyPanel` and the SQL charts still use
`@mantine/charts`. Do not start another time chart on it: `TimeChart` already names lines at their end, hatches gaps
and reads by keyboard.

## The contract of a time chart

- **The x axis is the window that was asked for**, not the extent of the data: pass `window={[from, to]}`, because without it
  the axis runs from the first to the last of `times`. A series that stops halfway leaves half the chart empty.
- **A gap is a gap.** Never bridge it, never fill it with 0: a line across an outage reads as steady traffic, a zero as
  a stopped producer. Build rows with `mergeByTimestamp(..., { fill: rangeGrid(range, from, to) })` and pass `null` for
  a missing value; `TimeChart` then hatches the stretch.
- **A sum over nodes drops when a node goes silent, and that is not traffic.** Give the line's end a floor sign
  (`floorEnd` in `kernel/lanes/readings.ts`) and mark when the node stopped answering, by name.
- **Pass the end of each bucket as its time**, or the line bends before its cause. The rows of `mergeByTimestamp` carry bucket
  starts, so add the step the server answered with, not the one you asked for. `onGrid` in
  `features/estate/EstateOverview.tsx` and `useClusterHour` in `kernel/lanes/api.ts` do this.
- `fromZero` for an amount. The unit is `ChartPanel`'s `unit`. One chart, one unit.
- **In and out are two lines of one chart**, because the space between them is the backlog: In `quiet`, Out `strong`, with
  `between` to fill what came in and did not go out from `mark` on. `RateChart` in `features/estate/EstateOverview.tsx` is
  the example.
- **One height in every state**, `CHART_HEIGHT` (13.75rem) in a panel. Loading, failed and empty are three different
  things there: a failed read shown as a flat chart reads as a quiet cluster.
- Two charts that are read against each other have the same window, the same width and one line to stand on.
- The strong line is the one the chart is about and the rest are quiet. The accent never colours a series.
- **Lines that are equals** take `line` 1 to 5 (`--as-line-*`), `named={false}` and a legend with their values. Colour
  belongs to the thing and not to its rank: `huesOf` in `features/boards/series.ts` keeps it when others come and go.
- `limits` are the values a reader compares with, `onWindow` lets them choose a stretch (drag, or Shift, arrows and
  Enter), and the charts under one `ChartCursorContext` mark the same moment.
- A line beside a figure is `bare`.
- An exact value is also reachable without the pointer: arrow keys on the chart, or a table of the window.

## Live windows

- Ranges and steps come from `RANGE_SPEC` (`kernel/time/ranges.ts`) through `RangePicker`. No second list.
- A live window moves by whole buckets: `useServerNow(stepMs)`, floored to the step. A query key with the current
  second in it makes a cache entry every second.
- Refetch every `Math.max(15_000, stepMs)`. A window with `from` and `to` is a link to a moment and never polls.
- Keep the last data while the next window loads, but never across clusters:
  `placeholderData: (prev, query) => (query?.queryKey[1] === clusterId ? prev : undefined)`.
- Print the bucket the server used. It may widen the one you asked for.

## Backlog and lag

A count alone cannot answer "wait or act". Say three things: how much, how old the oldest is where the system tells it,
and which way it goes. `clockOf` (`kernel/lanes/readings.ts`) has the words: "Growing 300/s", "Clears in 12 min",
"Stalled", "Steady". A time comes only from measured rates, and only when the backlog is falling. The reading comes from
consumer health (`useLaneHealth`), one row per subscription. On Kafka that is a group on one topic, not the whole group, so a
page about a group says it per topic.

- **An unknown part is left out of the total, and the total says so**: "≥ 5,200". A partition with no committed offset
  is not caught up: it reads "None" under Committed offset (`kernel/backlog/partitionColumns.tsx`), never 0 or -1, in
  exports too.
- **On a log, lag is dangerous when it nears retention.** 5,000 records minutes from deletion come before 2 million that
  are safe. Once the data is there (see "Not built yet"), say "Oldest unread record is deleted in about 40 min", as an estimate.
- When only some partitions or nodes are bad, say what they share, with the counts: "All 4 lagging partitions are led by
  broker 3". It is a coincidence to check, not a cause to announce.

## Alerts

- **Missing readings never resolve an alert.** An evaluation puts a subject it cannot judge in `unknown`, which keeps its
  state; a subject that is absent from both `universe` and `unknown` is resolved as deleted (`AlertEvaluator.process`).
  So a condition that merely skips a silent node sends "recovered" during the outage. Test it: take the node away while
  its alert fires.
- The page of an open alert whose readings stopped says "Not measured since 03:12" and names the node or grant.
- **There is no Resolve button.** Acknowledge, a maintenance window and a note exist; nothing turns an alert green while
  its condition holds, because the next person on shift believes green.
- Show the value the rule evaluated, with the limit as a labelled line and the start marked. If it is an average or a
  maximum over a window, say which. A graph that never crosses the limit makes people distrust the alert.
- Owner and runbook stand beside what is wrong. A missing owner is said, not left out.

## From symptom to cause

- **A link carries the subject and the moment.** Out of an alert, a mark or an event: the cluster, the resource and a
  fixed `from` and `to` around the time it happened. "Last hour" from an alert that fired at 03:12 loses the thread.
  `/metrics` takes `subject`, `from`, `to`; `/audit` takes `from`, `to`, `user`, `action`, `outcome`.
- **Check the names a target reads** in its `feature.ts`. Links between features are cast with `as never`, so an unknown
  search name compiles, is dropped, and opens an unfiltered page that looks like the answer. Follow the link in a test.
- **What changed just before** belongs on the same time axis as the bend: configuration changes, restarts, failovers and
  actions from this console, each with who and a way to its record. What the viewer may not read is said, not left out.
- **One verdict everywhere.** What counts as trouble, its order and its words come from `troubleOf`, `ranked`,
  `sentenceOf`, `unwellOf` (`kernel/lanes/trouble.ts`) and `standOf`, `inTrouble`, `toneOf` (`readings.ts`). A second rule
  somewhere puts "Healthy" beside a firing alert. A new kind of trouble must read the same on the Dashboard, the cluster
  switcher, the overview and the alerts.

**Done** means: start at a firing alert and reach the change, the node or the message behind it without typing a name or
a time again.

## Not built yet (December 2026; check before relying on it)

Worth building when your change touches the place:

- more than one `mark` in a `TimeChart`: alerts and changes on every chart;
- the limit, the shared cursor, the chosen window and the earlier line on the charts outside boards, which `TimeChart` can
  already draw;
- lag against retention;
- the alert's own window in the charts on its page: `SubscriptionHistoryPanels` always draws the last hour, so an alert of
  last night shows this morning;
- a time window on "Open history" (`features/metrics/rowActions.tsx`);
- `useChangesAround` and `useEventsAround` outside `features/alerting/api.ts`: move them to the kernel for a second user;
- bucket ends in `MetricChart`, which passes bucket starts.
