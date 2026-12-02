# QA log: the Dashboard and the estate Subscriptions page

Sweep `--label before` against `rahdar-qa-est39` (3 clusters: Artemis demo, Kafka events, RabbitMQ rabbit; sessions admin, qa-reader, qa-one).
Routes: `home` (45 captures), `home-one-cluster` (36), `estate/subscriptions` (54). Every check passed on these routes: axe, overflow, CLS, CSP, console, foreign origins.
Below are the hostile-review findings.

### dashboard-1 [S2 · design · page] Total captions read "Estimate: Estimated: …backlog.; … 1 subscriptions"
- Where: the Totals backlog caption, built from the overview's `reason` strings
- Evidence: 1440 light/dark default: "Estimate: Estimated: events: 6 subscriptions report an estimated backlog.; rabbit: 1 subscriptions report no backlog.."
- Fix: the server writes one sentence per cause with singular and plural forms and no trailing period inside a join; the web caption no longer adds a second "Estimate" word
- Status: open

### dashboard-2 [S2 · design · page] Stalled rows show the raw verdict enum (`NO_CONSUMERS:`)
- Where: `features/estate/TopLists.tsx`
- Evidence: the 1440 captures read "NO_CONSUMERS: No consumers are attached…"
- Fix: show the verdict in words through the triage labels (as Consumer health does), as a StatusBadge, with the cause after it
- Status: open

### dashboard-3 [S2 · design · page] The rate sparkline is a speck
- Where: `features/estate/RateSparkline.tsx` and the "Messages added" column
- Evidence: the column shows a few pixels ("\/"), unreadable at every width
- Fix: give the column a width that fits a 96×24 sparkline, give the chart that box, and use a stroke that stays visible in both schemes
- Status: open

### dashboard-4 [S3 · design · page] One table per system repeats its header and Columns button, and the columns do not align across systems
- Where: `features/estate/ClusterTable.tsx`
- Evidence: three tables with different column x-positions for Backlog and Nodes, and three Columns buttons
- Fix: use one table with a System column, rows ordered by system, and one Columns button
- Status: open

### dashboard-5 [S3 · design · page] The page repeats the global freshness indicator
- Where: `features/estate/EstateOverview.tsx`, the "Updated N s ago" line
- Evidence: the header already reads "Polling · updated 0s ago" (ADR-0052: one global freshness indicator)
- Fix: drop the page's own line, and keep Find across clusters at the top
- Status: open

### dashboard-6 [S4 · design · page] Recent changes wrap long target names onto two lines
- Where: `features/estate/RecentChanges.tsx`
- Evidence: CREATE_ALERT_RULE rows with seeded 150-character names take two lines each
- Fix: truncate the target to one line, with the full name in its title and accessible name
- Status: open

### dashboard-0 [not a finding] "Nothing needs attention" while the cluster header showed 2 firing
- The before capture was taken before the seeded rules fired. `/estate/overview` now lists "2 alerts firing" on demo, which matches `/alerts/firing/counts`.

### pre-existing [S3 · reliability] Kafka and RabbitMQ cluster Subscriptions scenes fail intermittently
- Where: `kafka-shared/subscriptions` and `rabbitmq-shared/subscriptions` (the cluster pages, which this change does not edit)
- Evidence: layout shift of 0.22 at about 2.2 s from the toolbar ("Group on topic filters") and the selection bar moving 18 px; the backlog-drawer and backlog-reason scenes hit a click timeout at some widths
- Status: open, see the end of the change
