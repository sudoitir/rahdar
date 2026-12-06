# rahdar.dev home: final story and screenplay, "Follow one message"

Final version for the art director and the build. It replaces the 02:51 night on the current home
(`site/src/public/index.html`). Every product claim is traced to a guide, the README or the code, and the
source is named where the claim is not obvious. Names and numbers in the story are made up, and the page says so.

## 1. Idea

- **Logline:** One order leaves a checkout and has to cross three brokers to reach a warehouse. We ride along, and at every place it stops, one console already knows why.
- **Core idea:** Rahdar means road-keeper, so the page is a road. The reader scrolls one message down it. Each stop shows one honest thing the console does, and at the last stop the reader's own hand reopens the road.
- **Audience:** Platform and SRE engineers who run Kafka, RabbitMQ or Artemis, often two of them, and who distrust landing pages.
- **Emotional arc:** curiosity (a dot leaves), recognition ("12,480th in line, roughly"), unease (the road closes, then a question gets no answer), relief (found with one query), agency (the hold), scale (the camera lifts), intent (install).
- **The one memorable moment:** Scene 7. The reader presses and holds a real button for the product's real 1.5 seconds, and the stalled dot runs the rest of the road. Then the audit trail shows the reader what they just did.
- **Not reused from the current home:** pager cards, the hanging transaction, the offset reset, "RabbitMQ coming next".

### Cast (illustrative)

| Element | Name |
|---|---|
| Order | `48213` |
| Kafka cluster | `events`, topic `orders`, partition 4, group `fulfilment` |
| RabbitMQ cluster | `dispatch`, nodes `rabbit@dispatch-1` to `rabbit@dispatch-3`, exchange `shipments` |
| Artemis pair | `quotes-ha` (`artemis-a` backup, `artemis-b` live), address and queue `QUOTE.REQUEST`, consumer `quote-service` |
| The obstacle | 412 requests a replay job sent at 01:12, each carrying the property `replay = true` |
| Services | `checkout` → `fulfilment` → `shipping` → `quote-service` → `warehouse` |

### Two devices that run the whole page

1. **The road.** One continuous SVG path, drawn as negative space: a channel between two tinted blocks, as in the brand mark, where the road is never drawn in a colour (`brand/guidelines.md`). Bends use the mark's geometry: inner radius equals the road width, outer radius is twice that. The message is one dot in the accent colour. Scroll drives the dot, and it stops where the story stops.
2. **Night to dawn.** The page background moves from Night `#0b1418` at the hero to a pre-dawn graphite-blue at the close (dark scheme), and from cool paper to warm paper (light scheme). It is a quiet layer under the road, one tone per scene. There is no clock: the dot is the only thing that keeps time.

### Motion grammar

- Scroll-linked motion uses `animation-timeline: view()` and `scroll()`. Where that is unsupported, an IntersectionObserver plays the scene once on entry.
- Timed beats use the Web Animations API, 150 to 320 ms, ease-out on entry. The dot eases in and out. Nothing bounces.
- Only `transform` and `opacity` animate. The hold is time-based and never scroll-linked.
- Every panel is a drawn illustration with the caption "An illustration, drawn in the page." Real screenshots appear twice only: scene 8 and the screens section.
- Under `prefers-reduced-motion`: every scene is still and complete, the background is one static tone per scene, and the hold keeps its 1500 ms (ADR-0186).

## 2. Screenplay

### Scene 1. Departure (hero)

- **Purpose:** State the premise in five seconds and start the dot.
- **Sees:** A near-empty viewport at night. Left: headline and two actions. Right: the road begins at a pill labelled `checkout` with one dot resting on it, bends once, and leaves the bottom edge. Three waypoints sit ahead on it as text: Kafka, RabbitMQ, Artemis.
- **Copy:**
  - Eyebrow: `Open source · Apache-2.0`
  - Headline: **One message. Three brokers. Follow it.**
  - Sub: Rahdar is an operations console for Apache Kafka®, RabbitMQ and Apache ActiveMQ® Artemis. Every cluster in one estate. Every number says how sure it is. Nothing destructive runs before you have seen what it will do.
  - Actions: `Follow order 48213` (scrolls) · `Install it` (jumps to the close)
  - Footnote: The clusters, names and numbers in this story are made up. The behaviour is not.
  - Support line, at the fold: `Apache Kafka® 2.8+ · RabbitMQ 3.13+ · Apache ActiveMQ® Artemis 2.33.0+`
- **Motion:** On load the two road blocks slide 8 px apart to open the channel (400 ms, ease-out). Headline lines rise in turn, 60 ms apart. The dot pulses once, then waits. On first scroll it leaves the pill and the pill label dims.
- **Reduced motion:** The road is open and the dot rests on the pill.

### Scene 2. Written (Kafka)

- **Purpose:** The message exists, and looking at it disturbs nobody.
- **Sees:** The road enters a strip of six partition lanes. The dot drops into lane 4 at the end of the log. Beside it, a topic-browse panel with one row selected.
- **Copy:**
  - Label: `Stop 1 · Kafka · events`
  - Headline: **It lands on partition 4, offset 81,204,116.**
  - Body: Browse a topic by partition, offset or time. Rahdar reads without joining a consumer group, so looking changes nothing.
  - Panel: `orders` · `Partition 4` · `Offset 81,204,116` · `Key 48213`
  - Link: `Kafka in Rahdar` → `/guide/kafka`
- **Motion:** The lanes draw left to right as the section enters (scroll-linked). The dot settles into its lane (200 ms). The matching row highlights 120 ms later.
- **Reduced motion:** Lanes drawn, row highlighted.

### Scene 3. In line (Kafka lag)

- **Purpose:** An estimate says it is an estimate, and a control that cannot work stays visible and says why.
- **Sees:** Still lane 4. Behind a reader marker labelled `fulfilment` sits a long queue of grey dots, ours last. A per-partition lag table, partition 4 first. One row action is disabled, with its reason in words.
- **Copy:**
  - Headline: **It is 12,480th in line. Roughly.**
  - Body: Kafka lag is the gap between where a group committed and where the partition ends, read a moment ago. Rahdar marks it as an estimate and opens it per partition, slowest first.
  - Table: `Partition · Committed · End · Lag`; row `4 · 81,191,637 · 81,204,117 · ≈ 12,480`; under it `Updated 4 s ago`
  - Disabled control: `Move this record`, with "Unavailable: a Kafka record is immutable and shared by every reader."
  - Aside: You cannot jump the queue. The console says so instead of hiding the button.
- **Motion:** The `≈` fades in 150 ms before the number, so the eye meets the doubt first. The reader marker advances with scroll, taking grey dots until it reaches ours. The dot leaves the lane.
- **Reduced motion:** The marker is drawn at our dot. The table is static.

### Scene 4. The closed gate (RabbitMQ)

- **Purpose:** State comes from the brokers, a fault is said in words, and Rahdar says where its reach ends.
- **Sees:** The road reaches three node boxes. One carries an amber band and the words `Disk alarm`. A barrier lies across the road at the exchange `shipments`. Our dot and three others wait at it.
- **Copy:**
  - Label: `Stop 2 · RabbitMQ · dispatch`
  - Headline: **One node is out of disk. Every publisher waits.**
  - Body: A memory or disk alarm on any node blocks every publisher in the cluster. Rahdar shows the alarm as that node's state, names the node and rates the cluster critical. A figure the broker does not report reads "Not reported", never 0.
  - Node labels: `rabbit@dispatch-1 Running` · `rabbit@dispatch-2 Disk alarm` · `rabbit@dispatch-3 Running` · on one box, `Memory: Not reported`
  - Honest line: Freeing the disk happens in your deployment. Rahdar tells you which disk, so you stop looking at the other two.
  - Link: `RabbitMQ in Rahdar` → `/guide/rabbitmq`
- **Motion:** The barrier lowers as the section crosses mid-viewport (240 ms, ease-in). The waiting dots bunch, 40 ms apart. On further scroll the band clears, the label changes to `Running`, the barrier lifts (400 ms) and the dots release 60 ms apart.
- **Reduced motion:** Two stills side by side, captioned "Alarm raised" and "Alarm cleared".

### Scene 5. No reply (Artemis)

- **Purpose:** Request-reply tracing, Flow, and HA roles asked of the nodes.
- **Sees:** The road forks into an out-lane and a return-lane, a loop. The dot goes out on `QUOTE.REQUEST` and joins the back of a short column of grey dots. The return lane stays empty. A thin timer arc fills and stops at "2 s". Below, a Flow strip: pill `shipping` → tag `QUOTE.REQUEST` → box `QUOTE.REQUEST` with a full backlog bar → pill `quote-service`. A corner chip shows the pair.
- **Copy:**
  - Label: `Stop 3 · Artemis · quotes-ha`
  - Headline: **It asked a question. Nothing came back.**
  - Body: On an address you trace, Rahdar matches each request to its reply and shows which are in flight, stuck or unanswered, against the timeout you declared. Flow draws the path the message took and who is supposed to answer.
  - Trace row: `48213 · Unanswered · expected within 2 s`
  - Trace footnote: Matched exactly because capture is on for this address. Without capture, flows are rebuilt from broker notifications and sampled browsing, and the page says so.
  - Backlog label on the box: `413 waiting · oldest from 01:12`
  - Aside under the label: The other 412 predate the order. Nobody was looking.
  - Pair chip: `artemis-a Backup` · `artemis-b Live`, with "Asked of each node, never read from configuration."
  - Links: `Flow` → `/guide/flow` · `Message capture` → `/guide/message-capture`
- **Motion:** The dot runs the out-lane with scroll and stops behind the column. The timer arc runs once on time (2 s, linear) and stops. The trace row fades in as it stops. The aside fades in last.
- **Reduced motion:** The dot is at the back of the column, the arc is full, all labels shown.

### Scene 6. Found (SQL console)

- **Purpose:** One query finds one message, and the cost is stated before it runs.
- **Sees:** The road dims and a console panel takes the centre. The query types itself. A cost line appears under it, then one result row. Outside the panel, our dot lights up among the grey ones.
- **Copy:**
  - Headline: **Ask for it by name.**
  - Query: `SELECT * FROM "QUOTE.*" WHERE props.orderId = '48213' LIMIT 50`
  - Cost line: `Pushdown: the broker filters. No scan.`
  - Result: `QUOTE.REQUEST · artemis-b · 1 row`
  - Body: Read-only SQL over live messages. A header or property predicate becomes a broker selector. A body predicate is a scan, and the cost line tells you which before the query runs. A query over the ceiling is refused with its estimate, not quietly truncated.
  - Link: `SQL console` → `/guide/sql-console`
- **Motion:** The query types at about 28 characters a second (time-based, on entry). The cost line fades in 200 ms after it. The row rises 6 px and fades in. The road dot returns to full opacity with one ring pulse.
- **Reduced motion:** Query, cost line and row are present.

### Scene 7. Your hand on it (the memorable moment)

- **Purpose:** The safety model, felt rather than described.
- **Sees:** A confirmation card beside the road, the dot waiting at its edge behind the grey column. The card shows a selector, a preview block, then a wide hold button. Under the card, an audit table with its header and no rows yet.
- **Copy:**
  - Headline: **Nothing is deleted until you have seen what goes.**
  - Selector field: `replay = true`
  - Preview title: `Dry run: delete from QUOTE.REQUEST`
  - Preview rows: `≈ 412 messages match` · `on artemis-b` · `Order 48213 does not match` · `Nothing has run yet.`
  - Preview footnote: The count is the broker's, at this moment. This cannot be undone.
  - Button: `Hold to delete 412 messages`
  - Hint: Press and hold. Space or Enter works too.
  - During the hold: `Keep holding…`
  - Released early: `Released. Nothing ran.`
  - After: `Succeeded · 412 deleted on artemis-b`
  - Body: Every destructive call can run as a dry run that states its reach. Deleting is confirmed by holding a button that names the count. Where the approval gate is on, a second person approves, and you cannot approve your own request.
- **Motion:**
  1. The button fills left to right over 1500 ms, linear, time-based. Releasing early drains it in 150 ms and shows the released line.
  2. On completion the grey column ahead of our dot fades out, front to back, 12 ms apart.
  3. Our dot reaches `quote-service`, and the return lane finally carries a reply dot back (600 ms, ease-in-out).
  4. The trace row from scene 5 reappears small, reading `48213 · Answered · 184 ms`.
  5. The audit table fills, one row at a time (120 ms apart). See the end card below.
  6. The dot continues down the road as scrolling resumes.
- **End card, "The write-up is mostly written":** the audit table holds the reader's own actions.

  | When | Who | What | Where | Outcome |
  |---|---|---|---|---|
  | 03:14:02 | you | Delete by selector, dry run | quotes-ha | ≈ 412 matched, nothing ran |
  | 03:14:09 | you | Delete by selector | quotes-ha · artemis-b | Recorded → Succeeded, 412 deleted |
  | 03:14:10 | quote-service | Answered order 48213 | | Not Rahdar's to record. It is in the trace. |

  Caption: The audit row is written before the broker call and updated with the outcome. A crash in between still leaves a record that it was tried.

  The third row is drawn greyed, as a non-row: a small joke about scope. If it muddies the table, cut it and keep two rows.
- **If the reader scrolls past without holding:** The dot stays behind the column. A quiet line reads "Still 413th in QUOTE.REQUEST. You did not hold." The road beyond is drawn idle (dashed), the audit table shows only the dry-run row, and scene 8 changes with it. A link reads `Go back and hold`.
- **Reduced motion:** The hold keeps its 1500 ms. The fill is replaced by a numeric readout, `0.6 s of 1.5 s`, updated every 100 ms. The outcome and the audit rows appear without travel.
- **Accessibility:** A real `<button>`, with pointer and keyboard hold. The released line and the outcome are announced through `aria-live="polite"`. On touch, `touch-action: none` on the button, so a hold is not read as a scroll.

### Scene 8. Arrival, and the pull-back

- **Purpose:** The turn from one message to an estate. The product's first page appears here.
- **Sees:** The dot reaches a pill labelled `warehouse` and stops. The sky is at its lightest so far. The camera lifts (scale 1 → 0.2), the road shrinks to one thread among dozens, and the threads resolve into the Dashboard. This is the first real screenshot on the page, in the viewer's colour scheme, in the shared 16:10 frame.
- **Copy:**
  - At the pill: `Order 48213 · delivered to warehouse`
  - Headline: **That was one message. You have a few billion.**
  - Body: The Dashboard is the first page. It lists what needs someone now, across every cluster and system you may see. Each total says whether it is exact or an estimate, and why. A cluster that could not be read is named, and its figures read "Unavailable", never 0. Opening it sends nothing to a broker.
  - Callouts on the shot, numbered:
    1. Needs attention: alerts firing, unreachable, degraded, approvals waiting
    2. Exact or estimate, stated on every total
    3. A cluster that could not be read is named, not skipped
  - Link: `The Dashboard` → `/guide/dashboard`
- **Motion:** The pull-back is scroll-linked across about 80 vh of pinned scroll, transform only. The threads fade as the screenshot fades up beneath them. Callouts appear at 33, 55 and 75% of the pin.
- **Reduced motion, and below 720 px:** No pin, no zoom. The arrival line sits above the screenshot with all three callouts shown.
- **If the hold was skipped:** The pill line reads "Order 48213 · still waiting in QUOTE.REQUEST". The headline is unchanged.

### Scene 9. Someone else on the road (assistant)

- **Purpose:** MCP, in one short beat.
- **Sees:** A narrow transcript card. The same night, asked instead of clicked. The last line stops at a gate.
- **Copy:**
  - Headline: **An assistant can drive it. Same grants, same gate.**
  - Body: Rahdar is an MCP server. A key never exceeds its owner's rights, and every call lands in the same audit trail, reads included. A change is a dry run until it is confirmed with the resource's own name. Where the approval gate is on, it waits for a person.
  - Transcript:
    - `diagnose quotes-ha · QUOTE.REQUEST` → `413 waiting, 1 consumer, oldest from 01:12`
    - `message_action delete · dry run` → `≈ 412 match on artemis-b. Nothing ran.`
    - `message_action delete · confirm QUOTE.REQUEST` → `Held for approval. Waiting for a person.`
  - Link: `The MCP server` → `/guide/mcp`
- **Motion:** Lines reveal one at a time on entry (120 ms apart). The "Held for approval" chip settles with a 1 px downward nudge.
- **Reduced motion:** All lines shown.

## 3. Hero and close

### Hero (reference 1440×900)

- A 12-column grid. Copy in columns 1 to 6, centred slightly high. The road in columns 8 to 12.
- Header: the outlined horizontal lockup from `brand/` (never retyped), then `Docs`, `Guide`, `GitHub`, the theme toggle, and one filled action, `Install`.
- Headline about 64 px, Atkinson Hyperlegible Next, tight leading, three sentences on three lines. Sub at 20 px, 56 ch at most. Figures use `tabular-nums`.
- Primary action filled in the accent. Secondary is a text link with a down arrow.
- No screenshot and no logos in the hero. The product appears when the story has earned it.
- Small screens: the road becomes a 24 px rail at the inline-start edge and copy fills the rest. The dot behaves the same. Header links collapse to `Docs` and `Install`.

### Close

- The sky is at dawn. The road's last bend ends in the brand symbol, built from the same two blocks. It is the only place the mark appears large.
- Headline: **Put your own clusters on the road.**
- Sub: Rahdar and its Postgres, from the published image. Your brokers stay as they are: you register them in the UI, and nothing here starts one.
- Command block with `Copy`: the README quickstart, verbatim, all nine lines, ending in the `docker compose … up -d` line and the log line that prints the admin password. No shortened one-liner.
- Under it: Open `http://localhost:8080` and sign in as `admin`. The password is printed once. You choose your own at the first sign-in and set up two-step verification.
- Size line: Minimum 2 vCPU and 2 GB for Rahdar, the same for PostgreSQL 18.
- Actions: `Star on GitHub` · `Quickstart, step by step` → `/guide/quickstart` · `Follow it again` (back to the top)
- If the hold was skipped, one more line: `Order 48213 is still waiting. Go back and hold.`
- Motion: `Copy` swaps to `Copied` for 1.5 s. The symbol's two blocks close 8 px to rest, the reverse of the hero's opening.

## 4. Supporting sections (after scene 9, before the close)

**A. The same road, real screens.** Headline: **Nothing above was staged, except the order.** Six tabs, every image 1600×1000 (16:10), light and dark, shown in the viewer's scheme: Dashboard, Kafka group lag, RabbitMQ topology, Artemis topology, Flow, SQL console. Caption: "Captured from a running estate with traffic."

**B. Three systems, in their own words.** Three text columns, no logos:

- **Apache Kafka®**, 2.8 and later, KRaft and ZooKeeper mode. Groups and lag per partition, offset reset with a preview, topic configuration with the source of each value, ACLs, transactions, brokers by rack.
- **RabbitMQ**, 3.13 and later, 4.x tested. Nodes with their alarms and partitions, virtual hosts, bindings, policies with the queues they match, shovels and federation, classic, quorum and stream queues.
- **Apache ActiveMQ® Artemis**, 2.33.0 and later. Live and backup pairs, Flow, the SQL console, request-reply tracing, broker configuration with drift per node, setup review.

Under them: "Rahdar talks to brokers through OpenBroker, an open-source SDK with a driver per system." Each column links to its guide and to `/guide/supported-versions`.

**C. Four rules that hold everywhere.**

1. **Easy on the broker.** Batched reads, tiered polling, a rate limit per node. Rahdar must never be the reason a broker falls over.
2. **A preview before anything destructive.** A dry run states the reach. A hold confirms it.
3. **State from the brokers, not from config.** Who is live is asked of the live nodes, on every poll.
4. **Unavailable is said, never hidden.** The control stays, disabled, with the reason and what would enable it.

**D. What Rahdar will not do.** Headline: **The short list of no.**

- It will not show 0 for a number it could not read.
- It will not hide a button it cannot use. The button stays, disabled, with the reason.
- It will not move or delete one Kafka record. A record is immutable and shared by every reader.
- It will not reset a consumer group that still has members.
- It will not browse a classic or quorum queue on RabbitMQ. Reading would take the messages from their consumers.
- It will not estimate a backlog for a RabbitMQ stream. A stream has none.
- It will not tell apart a RabbitMQ resource recreated with the same configuration. The confirmation says so.
- It will not truncate a query that is too large. It refuses, with the estimate.
- It will not free your disk, restart your consumers, or start, stop or host your brokers.
- It will not promise schema compatibility before the first stable release. Until then an upgrade can mean recreating its database.

**E. Also there, one line each, as links:** hanging transactions and offset reset, broker configuration, setup review, alert delivery, teams and permissions, OIDC, plugins, the API, signed releases.

**F. Footer.** Docs, GitHub, releases, verify releases, licence (Apache-2.0). Then both trademark paragraphs from `NOTICE`, unchanged (Apache marks; RabbitMQ; not affiliated; nominative use). Last line: "Illustrations are drawn in the page. Screenshots are captured from a running estate."

## 5. Voice

1. **Say the number, then how sure.** "≈ 12,480, updated 4 s ago."
2. **Name the thing.** "`rabbit@dispatch-2` has a disk alarm", not "a node is unhealthy".
3. **Admit the limit in the same breath.** "Freeing the disk happens in your deployment. Rahdar tells you which disk."
4. **Use an operator's verbs.** Browse, retry, purge, hold, refuse.
5. **One claim per sentence, then stop.** "Nothing has run yet."
6. **Name who acts.** "You did not hold." "A second person approves."
7. **Dry wit, once per scene at most, never at the reader's expense.** "Nobody was looking."
8. **Brokers keep their own words.** Lag for Kafka, depth for Artemis, alarm for RabbitMQ. Sentence case, no exclamation marks, no questions in headings, no adjectives about ourselves.

Microcopy:

1. `Nothing has run yet.`
2. `Released. Nothing ran.`
3. `Keep holding…`
4. `Estimate. Open for every partition.`
5. `Unavailable, not zero.`
6. `Not reported`
7. `Held for approval. You cannot approve your own request.`
8. `Recorded before the broker call.`
9. `An illustration, drawn in the page.`
10. `Made-up names. Real behaviour.`
11. `Copied`

Page title: `Rahdar: one console for Kafka, RabbitMQ and Artemis`. Meta description: "Follow one message across Apache Kafka, RabbitMQ and Apache ActiveMQ Artemis, and see what an open-source operations console does at every stop."

## 6. Handoff

**Approach.** Rewrite the static home as one self-contained file around a single scroll-driven SVG road, in CSS and the Web Animations API, with the self-hosted fonts and no third-party origin. Rejected: a second night on call with new incidents. It repeats the current page's shape and leaves the name's meaning unused.

**Decisions taken here. Each can be reversed in review.**

1. **The climax is a delete by selector, not a retry.** In the product a retry is not confirmed by holding: only delete and expire are (`web/src/features/messages/outcomes.ts:17`, `BulkActionPreview.tsx`). So the dead-letter queue is gone from the story. The order waits behind 412 replayed requests, and deleting those is what the reader holds for. The aside "Nobody was looking" moved to that backlog label.
2. **The unhappy branch stays.** A reader who skips the hold sees the order still waiting, down to the close.
3. **The page prints Kafka 2.8+**, the shipped minimum in `guide/supported-versions.md`.
4. **Scene 8 says only what `guide/dashboard.md` says.** No ranking claim and no chart-gap callout. If the Dashboard redesign merges in the same pull request, the art director may swap callout 3 for "A gap in the line means no samples, not no traffic" and add "worst first" to the body.
5. **"It will not abort a transaction that is still live" is cut.** `guide/kafka.md` does not say it.
6. **The quickstart is shown whole.** There is no one-line install, so the page does not pretend to one.

**Files to change.**

- `site/src/public/index.html`: full rewrite.
- `docs/adr/`: a new ADR superseding ADR-0217's story decision and keeping its rules (no third-party origin, self-hosted fonts, reduced motion, hold length). Mark 0217 superseded.
- `web/scripts/readme-shots.ts`, `docs/img/readme/`, `docs/img/home/`: recapture at one size, 1600×1000. `register-kafka` is 1600×1877 today (remove its `fullPage`). New captures needed: RabbitMQ topology, Flow, SQL console (today's `flow.png` is 3840×2600).
- `docs/img/story.webp` (16:9 today) and `docs/img/og-image.png`: redraw from the new hero. The story image joins the 16:10 set.
- `README.md`, `README.zh.md`, `README.fa.md`: the "Play the story" badge and alt text, the "Why" text, the story image, and the screenshot grid at one ratio.
- `site/src/zh/index.md`, `site/src/fa/index.md`: the hero tagline, so the three homes say the same thing.
- `site/src/.vitepress/config.ts`: one accent for `theme-color` and the VitePress brand.

**Checks for the implementer before copy ships.**

1. Scene 9: take the exact argument shape of `diagnose` and `message_action` from `rahdar_help` or `guide/mcp.md`. The gate holds `message.delete` in code (`MessageGatedOperations.java`, ADR-0179), but `guide/mcp.md` names only the `kafka_*` holds. Add the sentence to the guide in the same pull request, or drop "Held for approval" from the transcript.
2. Scene 7: confirm 412 is under the server's bulk cap, so the hold is the delete's own and not the over-cap one. Confirm the dry run writes its own audit row in the UI path as it does over MCP (`guide/mcp.md`, "dry runs included"). If not, the end card has one row.
3. Scene 7: confirm the by-selector dialog accepts `replay = true` as written.
4. Scene 3: confirm the per-partition view shows a freshness line. If not, drop "Updated 4 s ago".
5. Scene 6: confirm the cost line's wording against the SQL console ("Pushdown" is the guide's term).

**Finish line.**

- `cd site && npm run build` passes.
- `grep -nE 'https?://' site/src/public/index.html | grep -vE 'rahdar\.dev|github\.com/sudoitir|raw\.githubusercontent\.com/sudoitir|localhost:8080'` prints nothing.
- `grep -niE 'coming next|3\.0 and later' site/src/public/index.html` prints nothing.
- A Chromium pass at 1440 and 390 px wide, in light and dark, with reduced motion on and off: zero requests to another origin, no horizontal scroll.
- The hold completes by pointer, by touch and by keyboard, announces its outcome, and the skipped branch reads correctly down to the close.
- Every image in the screens section and the README grid is 1600×1000.

**Found on the way, outside this page.**

- `README.md` says Spring Boot 4.1 and the repo's `CLAUDE.md` says 4.2.0.
- `site/src/.vitepress/theme/custom.css` names Vazirmatn but no font file is bundled, so Persian falls back to system faces.
- The static home's internal links (`/guide/…`) are checked by nothing. A link check on `index.html` would catch a renamed guide.
