# QA log: the Dashboard and the estate Subscriptions page

Sweep `--label before` against `rahdar-qa-est39` (3 clusters: Artemis demo, Kafka events, RabbitMQ rabbit; sessions admin, qa-reader, qa-one).
Routes: `home` (45 captures), `home-one-cluster` (36), `estate/subscriptions` (54). Every check passed on these routes: axe, overflow, CLS, CSP, console, foreign origins.
Below are the hostile-review findings.

### dashboard-1 [S2 · design · page] Total captions read "Estimate: Estimated: …backlog.; … 1 subscriptions"
- Where: the Totals backlog caption, built from the overview's `reason` strings
- Evidence: 1440 light/dark default: "Estimate: Estimated: events: 6 subscriptions report an estimated backlog.; rabbit: 1 subscriptions report no backlog.."
- Fix: the server writes one sentence per cause with singular and plural forms and no trailing period inside a join; the web caption no longer adds a second "Estimate" word
- Status: fixed (one sentence per cause, joined with "; " between clusters and "," within one; no doubled prefix or period; cluster names keep their case. `EstateOverviewServiceTest` asserts no "Estimated:" and no "..")

### dashboard-2 [S2 · design · page] Stalled rows show the raw verdict enum (`NO_CONSUMERS:`)
- Where: `features/estate/TopLists.tsx`
- Evidence: the 1440 captures read "NO_CONSUMERS: No consumers are attached…"
- Fix: show the verdict in words through the triage labels (as Consumer health does), as a StatusBadge, with the cause after it
- Status: fixed (verdicts in words through a StatusBadge; an unknown verdict reads "Unrecognised", web commit 98485e02)

### dashboard-3 [S2 · design · page] The rate sparkline is a speck
- Where: `features/estate/RateSparkline.tsx` and the "Messages added" column
- Evidence: the column shows a few pixels ("\/"), unreadable at every width
- Fix: give the column a width that fits a 96×24 sparkline, give the chart that box, and use a stroke that stays visible in both schemes
- Status: fixed (the column is wide enough for 96×24 and the chart fills its box, `RateSparkline.test` asserts the size. On a stack a few minutes old the line covers only the last buckets, and the rest of the hour is a gap, which is honest)

### dashboard-4 [S3 · design · page] One table per system repeats its header and Columns button, and the columns do not align across systems
- Where: `features/estate/ClusterTable.tsx`
- Evidence: three tables with different column x-positions for Backlog and Nodes, and three Columns buttons
- Fix: use one table with a System column, rows ordered by system, and one Columns button
- Status: fixed (one table with a System column, rows ordered by system then name, one Columns button)

### dashboard-5 [S3 · design · page] The page repeats the global freshness indicator
- Where: `features/estate/EstateOverview.tsx`, the "Updated N s ago" line
- Evidence: the header already reads "Polling · updated 0s ago" (ADR-0052: one global freshness indicator)
- Fix: drop the page's own line, and keep Find across clusters at the top
- Status: fixed (the page's own line is removed; the header indicator is the one freshness)

### dashboard-6 [S4 · design · page] Recent changes wrap long target names onto two lines
- Where: `features/estate/RecentChanges.tsx`
- Evidence: CREATE_ALERT_RULE rows with seeded 150-character names take two lines each
- Fix: truncate the target to one line, with the full name in its title and accessible name
- Status: fixed (one line, with the full name in title and aria-label)

### dashboard-0 [not a finding] "Nothing needs attention" while the cluster header showed 2 firing
- The before capture was taken before the seeded rules fired. `/estate/overview` now lists "2 alerts firing" on demo, which matches `/alerts/firing/counts`.

### pre-existing [S3 · reliability] Kafka and RabbitMQ cluster Subscriptions scenes fail intermittently
- Where: `kafka-shared/subscriptions` and `rabbitmq-shared/subscriptions` (the cluster pages, which this change does not edit)
- Evidence: layout shift of 0.22 at about 2.2 s from the toolbar ("Group on topic filters") and the selection bar moving 18 px; the backlog-drawer and backlog-reason scenes hit a click timeout at some widths
- Status: not fixed in this change. These pages are untouched by it (the same failures before and after), and the cause is a toolbar that settles about 2 s after load. To be taken up on its own.

## Final (`--label final`)

There were 252 captures of `home`, `home-one-cluster` and the estate pages (`admin`, `alerts`, `clusters`, `subscriptions`) at 1920, 1440, 1280 and 200% zoom, in light, dark and system schemes, covering the default, loading, error, empty, filtered-empty, forbidden and unreachable-cluster states. None failed.

## After the fixes (`--label after`, then `after2`)

All 135 captures of `home`, `home-one-cluster` and `estate/subscriptions` pass. The recapture found these:

### dashboard-7 [S2 · design · page] A cluster that never answered was missing from the attention list in the capture
- Where: `web/scripts/sweep/kafka.ts`, the unreachable-cluster scene
- Evidence: "Nothing reported needs attention, but the read is incomplete" while the row read "Never contacted"
- Fix: the scene's stub added only the row. The server also adds a `CLUSTER_UNREACHABLE` entry, so the stub now does too, and the alert figure is 0 rather than withheld
- Status: fixed (after2: "events-dr · Critical · Unreachable: no broker has answered yet · Open")

### dashboard-8 [S2 · design · page] A user who may read none of a cluster's dead-letter destinations saw "0"
- Where: `EstateOverviewService.deadLetters` and `clusterColumns.tsx`
- Evidence: qa-one's demo row read "Dead letters 0" while the administrator's read 18
- Fix: with no readable dead-letter destination the figure is unavailable, with the reason. A count over only some destinations carries its reason
- Status: fixed

### dashboard-9 [S3 · a11y · page] Reasons for "Unavailable", "Not applicable" and "Withheld" were hover-only for sighted keyboard users
- Where: `clusterColumns.tsx`, `Reasoned` (a `title` plus visually hidden text)
- Fix: the words are a button that opens the reason in a popover, as the backlog cell's figure does
- Status: fixed (`EstateOverview.test` finds the withheld figure as a button named with its reason)
