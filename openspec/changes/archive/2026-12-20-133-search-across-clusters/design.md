# Design: message search spans the estate

The why and the scope are in `proposal.md`; the decision record is ADR-0273. This file is the contract the backend
and the web build against at the same time: the API first, then the UI, then the engine, the coordinator, security,
capture, the four systems and the schema. Every visual and interaction choice is made here; the implementer adds
none.

## Context

- The console is a cluster page (`web/src/features/sql/feature.ts`, `clusterRoute`, path `sql`, hotkey `s`) and
  every backend layer takes one `clusterId` (`SqlController` `@RequestMapping("/clusters/{clusterId}/sql")`,
  `SqlStreamController` `/clusters/{clusterId}/sql/stream`, `SqlModule.apiPrefix`).
- The engine is a JSqlParser tree validator (`SqlQueryParser`, `QueryAst`, `PredicateSplitter`, `QueryPlanner`)
  with AND-only WHERE, no aggregates, no error positions; the catalogue is `feature/messages/ColumnCatalogue.java`,
  functions `now`, `lower`, `upper`.
- Bounds (`SqlProperties`, prefix `rahdar.sql`): `maxTargets` 50, `scanCap` 50 000, `maxRows` 2 000,
  `costCeiling` 250 000, `timeout` 30 s, `maxConcurrentQueries` 2, `tailInterval` 5 s, `minTailInterval` 1 s.
- The message index is keyed by `cluster_id` (`feature/sql/changes/0001-baseline.sql`), partitioned by day.
- Fan-out parts that exist: `EstateScope.inParallel` (private, `feature.estate`), `ClusterAccessGuard.mayAll` and
  `requireClusters` (`kernel/security`), `HeavyRequests` (`kernel/core`, ADR-0196), the feature ledger
  (`messages.browse`). Capture is the `MessageTaps` extension (`platform/broker/MessageTaps.java`) with one
  implementation, `system/artemis/ArtemisTaps`.
- Estate routes hang off `rootRoute` (alerting is the precedent, `features/alerting/feature.ts`); the estate nav
  heading `messaging` exists (`kernel/nav/estateGroups.ts`).
- Keys in use (checked against `web/src` on 2026-12-19): cluster view letters a b c d f h i k l m n o p q r s t u v x;
  estate letters c i l s; `e` is the estate from anywhere (`ESTATE_KEY`); `?` opens shortcuts help; `/` focuses a
  view's filter (`kernel/keyboard/filterShortcut.ts`). **`w` is free in both maps and is taken here.**

### OpenBroker facts (checked in `openbroker` v0.21.0 source and the ActiveMQ source via ctx7)

| Need | Status | Where |
| --- | --- | --- |
| Kafka seek by time | Available | `Position.AtTime`; `kafka/admin/Offsets.atTime` lists offsets with `OffsetSpec.forTimestamp` (Admin API) |
| Kafka timestamp type | Available as an extension attribute | `RecordCodec` writes `kafka.timestamp_type` (`create_time`, `log_append_time`) |
| RabbitMQ stream seek by time | Available, 1 s precision | `amqp/StreamOffsets` maps `AtTime` to `x-stream-offset` |
| RabbitMQ exchange and routing key | Available | `MessageCodec.EXTENSION = "rabbitmq"`, attributes `exchange`, `routing_key` (set from the envelope) |
| RabbitMQ declare a stream, create and delete a binding | Available | `Operation.Create(Attributes)` / `Operation.Delete`; `RabbitMqOperations.CREATE` includes `STREAM` and `BINDING`; a binding id is `(vhost, exchange, queue, propertiesKey)` |
| RabbitMQ list a queue's bindings | Available | `Resources.read` over `rabbitmq.binding` (`admin/Bindings`: source, destination, routing key, arguments) |
| RabbitMQ read a stream | Available | `Transport.receiver(subscription, scope, ReceiverOptions)`, `BROWSE` mode on a stream opens `StreamReader` |
| Classic open a receiver | Available | `Transport.receiver` (`ActiveMqTransport`), queues only |
| Classic create or delete a queue | Available | `Operation.Create` / `Delete` (`ActiveMqOperations`) |
| Classic mirrored queues | Broker config only | `BrokerService.useMirroredQueues` (default false) adds `MirroredQueue` (prefix `VirtualTopic.Mirror.`, postfix `""`, `copyMessage` true); default virtual topics `VirtualTopic.>` with consumer prefix `Consumer.*.`. Rahdar detects mirroring by the topic `VirtualTopic.Mirror.<queue>` existing |
| Classic `MaxBrowsePageSize`, `ProducerFlowControl`, `MemoryLimit` per queue | **Missing in the driver**; the broker has them on `DestinationViewMBean` | Group A of `tasks.md` |

## Goals / Non-Goals

**Goals:** one search over the estate in SQL; per-cluster honesty; one budget; the four systems first-class; capture on
RabbitMQ and Classic; a layout where one zone has the room at a time; full keyboard path.

**Non-Goals (cut from this version, by the plan):** a field sidebar; run-at-cursor or several statements; grid, tree
and JSON result modes (the inspector's Raw tab covers them); AI help; saved-query folders; a tail across clusters that
are not all captured; mobile layouts.

## 1. API contract (backend and web build against this)

All paths are under `/api/v1`. The cluster SQL paths `/clusters/{clusterId}/sql/{plan,query,stream,verify}` are
removed (BREAKING); `/clusters/{clusterId}/sql/index/**` (index subscriptions and capture) stays. DTOs are records in
`feature/sql/web/SqlViews.java`; the web reads them from the regenerated `kernel/api/schema.d.ts`.

### 1.1 Shared shapes

```ts
type Range = { from: number; to: number };               // UTF-16 offsets into the query text, half-open
type Edit = { from: number; to: number; insert: string };
type Fix = { label: string; edits: Edit[] };             // "Use status", "Add a time window: last 1 hour"
type Mark = { severity: 'error' | 'warning' | 'info'; code: string; message: string; range: Range; fixes: Fix[] };
type ClusterRef = { id: string; name: string; system: 'kafka' | 'artemis' | 'activemq' | 'rabbitmq'; environment: string | null };
type Estimate = { messages: number | null; unavailableReason: string | null };  // null never means 0
```

Codes in `Mark.code` are stable strings: `UNKNOWN_COLUMN`, `UNKNOWN_CLUSTER`, `UNKNOWN_FUNCTION`, `NOT_IN_DIALECT`,
`SYNTAX`, `MASKED_FIELD`, `AGGREGATE_NOT_ALLOWED`, `GROUP_BY_REQUIRED`, `INDEX_ONLY`, `NO_SUBSCRIPTION_MATCHED`,
`NOT_BROWSABLE`, `OVER_BUDGET`, `TAIL_TOO_WIDE`, `OLD_COLUMN_NAME`, `CLUSTER_NOT_READABLE` (warning).

### 1.2 `POST /sql/plan`

Request `{ query: string }`. Never contacts a broker; answers 200 even for an invalid query (the editor lints through
it, debounced 300 ms after the last keystroke, cancelled by the next).

```ts
type PlanView = {
  queryHash: string;                                   // sha-256 hex of the text; the web drops a stale answer
  statement: 'MESSAGES' | 'COUNT';
  verdict: 'OK' | 'OVER_BUDGET' | 'INVALID';
  marks: Mark[];
  scope: {
    kind: 'ALL' | 'LIST' | 'CUSTOM';                   // CUSTOM: cluster appears under OR/NOT or with a non-literal
    clause: Range | null;                              // the top-level cluster conjunct the picker may replace
    searched: ClusterRef[];                            // readable and able to answer
    notReadable: ClusterRef[];                         // visible, no message:read
    leftOut: number;                                   // readable but cannot browse or capture (count only)
    hiddenNamed: number;                               // literals naming clusters the caller cannot see (never named)
  };
  time: { kind: 'NONE' | 'RELATIVE' | 'ABSOLUTE' | 'CUSTOM'; clause: Range | null; from: string | null; to: string | null; relative: string | null };
  clusters: ClusterPlanView[];
  estimate: Estimate & { clusters: number; targets: number };
  budget: { maxTargets: number; scanCap: number; maxRows: number; costCeiling: number; timeoutMs: number; clustersAtOnce: number };
  fixes: Fix[];                                        // non-empty when verdict is OVER_BUDGET
  tail: { allowed: boolean; reason: string | null; fix: Fix | null };
  clauses: { select: Range; from: Range; where: Range | null; groupBy: Range | null; orderBy: Range | null; limit: Range | null } | null;
};
type ClusterPlanView = {
  cluster: ClusterRef;
  source: 'BROKER' | 'INDEX' | 'MIXED';
  targets: { subscription: string; source: 'BROKER' | 'INDEX'; estimate: Estimate; refused: { code: string; message: string; fix: string | null } | null }[];
  pushed: string[];                                    // predicate texts pushed into the selector
  scanned: string[];                                   // predicate texts Rahdar evaluates
  timeBound: 'SEEK' | 'SELECTOR' | 'SCAN' | 'NONE';
  estimate: Estimate;
  notices: { code: string; message: string }[];        // per-system words (body cut, browse window, default exchange, log column absent)
};
```

### 1.3 `POST /sql/query`

Request (exactly one of `query`, `savedId`):

```ts
type QueryRequest = {
  query?: string; savedId?: string;
  mode: 'RUN' | 'TAIL';
  only?: string[];             // cluster ids: retry these clusters of the parent search
  parentId?: string;           // the search being retried or continued
  after?: string;              // continuation cursor from done.more, to load the next rows
};
```

Answer 202 `{ queryId: string; ticket: string; expiresAt: string; plan: PlanView }`. Refusals are problems (ADR-0260):
`sql-syntax` (400, body carries `marks`), `query-too-expensive` (422, carries `estimate`, `costCeiling`, `fixes`),
`masked-field-predicate` (403, carries `marks`), new `sql-tail-too-wide` (422, `reason`, `fix`), new
`sql-busy` (429, `running`, `retryAfterSeconds`, `Retry-After` header). Existing slugs keep their names.

### 1.4 `GET /sql/stream?ticket=…` (ADR-0064: the ticket is single-use, lives one minute, and is bound to the user)

`text/event-stream`. Events, in order of first appearance:

| Event | Data | When |
| --- | --- | --- |
| `cluster` | `{ clusterId, state: 'QUEUED'\|'RUNNING'\|'COMPLETE'\|'PARTIAL'\|'FAILED'\|'NOT_SEARCHED'\|'NOT_SUPPORTED', reason: 'PERMISSION'\|'UNREADABLE'\|'UNMATCHED'\|'NO_COLUMN'\|'BUDGET'\|'BUSY'\|'REVOKED'\|null, source, examined, matched, cause: { code, message, next } \| null, retryable: boolean, notices: { code, message }[] }` | on every state change of a cluster |
| `rows` | `{ rows: RowView[] }` | batches of at most 200 rows or every 250 ms |
| `progress` | `{ examined, matched, elapsedMs, clustersDone, clustersTotal }` | every 500 ms while running |
| `histogram` | `{ from, to, bucketMs, series: { clusterId, counts: number[] }[], other: number[] }` | every 1 s and once at the end (MESSAGES only) |
| `groups` | `{ columns: string[], groups: { key: (string\|number\|null)[], count: number }[], countedOver: number, capped: boolean }` | every 1 s and at the end (COUNT only) |
| `tail` | `{ held: number, gap: Estimate }` | tail only: rows held back by the rate cap, and the unobserved estimate |
| `done` | `{ status: 'COMPLETE'\|'PARTIAL'\|'STOPPED', bound: 'SCAN_CAP'\|'ROW_CAP'\|'TIMEOUT'\|'USER'\|'LIFETIME'\|null, matchedAtLeast: number, more: { cursor: string } \| null, order: string[] \| null }` | last event. `order` is set when the query has an `ORDER BY`: the keys of the rows that are the answer, in the query's order across every cluster, cut to the LIMIT (3.4) |
| `error` | a problem body | the stream failed before `done` |

`RowView` is today's row view plus `clusterId`, `clusterName`, `system`, and `ext: { kafka?: { partition, offset,
key, timestampType: 'CreateTime'|'LogAppendTime'|null }, rabbitmq?: { exchange, routingKey } }`. A row whose body
could not be decoded carries `body.decoded = false` and `body.reason`. Every row carries `key`, its identity, made by the
server in the one place that also writes `done.order` (a Kafka row's key includes the partition, because an offset
counts within a partition); the web uses it as it is and never rebuilds it. `messageId` and `sourceMessageId` are
strings, because a Classic message id is a 64-bit number a JSON number would round; the verify request's `messageId`
is a string too (BREAKING, marked in the commit). `reason` of a `cluster` event is `UNMATCHED` when FROM matched
nothing there, `NO_COLUMN` when the query needs key, partition or offset and the cluster has none (3.5), and
`UNREADABLE` when the cluster cannot be read at all; none of the first two is a problem of the search.

### 1.5 The rest

| Method and path | Request | Answer |
| --- | --- | --- |
| `POST /sql/queries/{queryId}/stop` | — | 202 always (a stop is sent, never answered with the search's state): the request goes to the replica that holds the search over the bus, and the stream ends with `done` `status: 'STOPPED', bound: 'USER'`. It is the same answer when the search is not the caller's or has ended, so nothing is learned about another operator's searches |
| `POST /sql/verify` | `{ clusterId, nodeId, subscription, messageId }` | `VerifyView` as today |
| `GET /sql/catalogue` | — | `{ columns: { name, type, systems, pushdown, description }[], functions: { name, signature, description }[], keywords: string[], wildcards: { system, rule, example }[], examples: { title, query, systems }[] }` |
| `POST /sql/fields` | `{ from: string, clusterIds: string[] \| null, kind: 'HEADER'\|'PROPERTY'\|'JSON_PATH'\|'VALUE', field: string \| null, prefix: string }` | `{ items: { label, detail, masked: boolean }[], sampled: number, clusters: number }`; at most 50 items |
| `GET /sql/saved` | — | the paged envelope of the other lists (`PagedView`: `data`, `page` 1, `pageSize`, `total`, no next page) of `SavedQueryView`: `{ id, name, query, visibility: 'PRIVATE'\|'SHARED', owner: { id, name }, mine, updatedAt, hiddenClusters: number }` (own first, then shared by name) |
| `POST /sql/saved` | `{ name, query, visibility }` | 201 `SavedQueryView`; 409 `sql-saved-name-taken` |
| `PUT /sql/saved/{id}` | `{ name, query, visibility }` | 200; 403 when not the owner |
| `DELETE /sql/saved/{id}` | — | 204; 403 when not the owner |
| `GET /sql/history?before=&limit=50` | — | `{ items: { id, ranAt, query, clusters, rows, outcome: 'COMPLETE'\|'PARTIAL'\|'STOPPED'\|'FAILED'\|'REFUSED', durationMs }[], next: string \| null }` |
| `DELETE /sql/history/{id}`, `DELETE /sql/history` | — | 204 |

A shared query's text names a cluster the viewer cannot see as `'(hidden cluster)'`, counted in
`hiddenClusters`; running it by `savedId` uses the stored text under the runner's own permissions, where that cluster
is simply not searched and the outcome says "1 cluster in this saved query is not available to you".

## 2. UI contract

### 2.1 The page and the operator's model

The operator reads the page as three zones, top to bottom: **what I am asking** (the query zone), **what came back**
(the results zone), and **this one message** (the inspector). Only one has the room at a time: while composing, the
editor is large and the results zone shows the idle or previous result below it; after a run, the editor folds to one
line and the results fill the page; opening a row gives the inspector the end side.

Route: `/search` (`rootRoute`, `features/sql/feature.ts`), component `SearchView` via `lazyFeatureView`. No search
params; the fragment holds `q` (the query, `encodeURIComponent`) and `live=1` (tail). The fragment is read once on
mount and written with `history.replaceState` 500 ms after the last edit and on every run (never a navigation, so
the router's scroll reset never fires). `Page fill`; `PageHeader` with the trail "Estate / Message search", h1
"Message search", no description, `actions`: **Queries** (`IconBookmarks`, `Kbd` "o") — opens the Queries drawer.

Estate nav entry (`estateNav`): group `messaging`, order 10, label "Message search", icon `IconSearch`, path
`search`, hotkey `w`. The cluster nav entry and `clusterRoute` child `sql` are replaced by a redirect route
`/clusters/$id/sql` → `/search#q=SELECT%20*%20FROM%20*%20WHERE%20cluster%20%3D%20'<name>'` (TanStack `beforeLoad`
`redirect`, `replace: true`; the name, not the id, is written).

### 2.2 Layout and measures

Geometry, from the top of `AppShell.Main` (header 56 px above it):

```
┌ PageHeader: Estate / Message search ─────────────────────────────── [Queries o] ┐
├ Scope bar:  [Clusters: All 12 clusters ▾] [Time: Last 1 hour ▾]                    ┤  36 px (control-h sm)
├ Editor (composing)                                                                 ┤  clamp(7.5rem, 38dvh, 24rem)
│ SELECT * FROM orders.*                                                             │
│ WHERE status = 'FAILED'                                                            │
├ Action line: ~41,000 messages in 12 clusters · 3 from index   [Copy link][Save][Run ▾] ┤  40 px
├ Cluster strip: [prod-eu Failed] [stg-1 Not searched] [+9 complete]               ┤  32 px (after a run)
├ Status line: Partial · 38,420 examined · 212 matched · 4.2 s        [Retry failed] [Details] ┤  28 px
├ Tabs: Messages 212 | Outcome 12 | Plan                                             ┤  36 px
├ Histogram band (stacked by cluster)                                                ┤  88 px
├ DataTable (fills)                                     │ Inspector (end side)       ┤
└────────────────────────────────────────────────────────┴───────────────────────────┘
```

After a run the editor folds; the folded line replaces the editor and the action line in one 40 px row:

```
├ [✎ Edit] WHERE status = 'FAILED' AND cluster IN ('prod-eu','prod-us')…   [Copy link][Save][Run ▾] ┤  40 px
```

| Width (100 % zoom, nav expanded) | Content box | What changes |
| --- | --- | --- |
| 1920 | ~1600 px | Inspector `clamp(26rem, 38%, 44rem)` (≈ 608 px); grid keeps every default column |
| 1440 | ~1130 px | Inspector ≈ 430 px; grid drops priority-3 columns while the inspector is open |
| 1280 | ~970 px | Inspector 26rem (416 px); grid keeps time, cluster, subscription, summary while it is open |
| < 64rem (zoom) | rail nav | Inspector and Queries drawer overlay the page (Mantine `Drawer`, position end/start) |

Rules: no element has a pixel width; tracks are `minmax(0, 1fr)`; the scope bar, action line and status line wrap
(wrapping flex, `gap: var(--mantine-spacing-xs)`) and hold at 200 % zoom; the grid is the only two-dimensional scroll.
The results zone is a CSS grid `grid-template-columns: minmax(0, 1fr) auto` so the inspector takes room from the grid,
never from the page. The query zone never scrolls the page: the editor scrolls inside itself
(`scrollbar-gutter: stable`).

### 2.3 Scope bar (`ScopeBar.tsx`)

A `Toolbar label="Search scope"` with two `Popover` triggers (`Button variant="default" size="sm"`, a chevron
`IconChevronDown` at `ICON.sm`). The labels say what will be searched, from `plan.scope` and `plan.time`:

| Scope state | Clusters label | Time label |
| --- | --- | --- |
| No clause (`ALL`) | "All 12 clusters" | — |
| One | "prod-eu" | — |
| Two or three | "prod-eu, prod-us" / "prod-eu, prod-us +1" | — |
| `CUSTOM` | "Custom (set in query)" | "Custom (set in query)" |
| No time clause | — | "Any time" |
| Relative | — | "Last 1 hour" |
| Absolute | — | "19 Dec 10:00 – 11:30 UTC" (or the local zone's abbreviation) |
| Plan not yet answered (first paint) | a `LoadingState` of the button's size, label "Reading your clusters" | same |

**Clusters popover** (inline-size 22rem, max block-size 60dvh): a search `TextInput` (label "Find a cluster",
visually hidden; placeholder "Name or environment"), then a list of checkable rows grouped by environment (heading in
the eyebrow style), each row: checkbox, name, system word in `--as-text-dimmed` ("Kafka", "Artemis", "ActiveMQ",
"RabbitMQ"). "All clusters" is the first row; checking it removes the clause. A visible cluster without
`message:read` is a disabled row with the reason below its name: "Needs message:read on prod-us". The footer, a
hairline above it: "2 left out: they cannot browse or capture." followed by one link per left-out cluster, "Why
qa-legacy", to that cluster's Supported features (same tab). Apply is immediate: each change rewrites the clause (2.9) and re-plans; Escape or a click outside closes;
focus returns to the trigger. With `CUSTOM`, the popover shows only the `Notice tone="neutral"` "The query sets its
clusters in a way this list cannot edit. Edit the cluster clause in the query." with "Show in query" (selects the
first `cluster` reference in the editor and focuses it).

**Time popover** (inline-size 20rem): presets as a vertical list of buttons "Last 15 minutes", "Last 1 hour",
"Last 24 hours", "Last 7 days", "Any time"; then "Between" with two `DateTimePicker`s (labels "From", "To"), then a
`SegmentedControl` "Time zone": "UTC" | "Local (CET)" (the browser's abbreviation; stored in `as:search-tz`, default
UTC); below it, in `--as-text-dimmed`, the line "Searches the record time on Kafka (CreateTime or LogAppendTime), the
JMS timestamp on Artemis and ActiveMQ, the stream time on RabbitMQ." A relative preset writes
`timestamp >= now() - INTERVAL '1 hour'`; Between writes `timestamp BETWEEN '2026-12-19T10:00:00Z' AND '…Z'` (always UTC
in the text).

### 2.4 Editor and fold (`QueryEditor.tsx`)

CodeMirror 6 (`@codemirror/lang-sql` for highlighting only; completion and lint are Rahdar's sources), font
`var(--mantine-font-family-monospace)` at `fontSizes.sm`, background `--as-code-bg`, active line
`--as-code-active-line`, tokens `--as-code-keyword/-string/-number/-property/-comment`, border
`var(--as-border-w) solid var(--as-border-strong)`, radius `--as-radius-control`, focus `--as-focus-ring`. Label
(visually hidden) "Query". Placeholder on an empty editor: "SELECT * FROM orders WHERE status = 'FAILED'". Line
numbers off; soft wrap on.

- **Lint** (`lintSource`): calls `POST /sql/plan`, maps `marks` to diagnostics (error underline `--as-danger`,
  warning `--as-warning`), each fix to a CodeMirror action button. `F8` / `Shift-F8` go to the next and previous
  problem (CodeMirror `lintKeymap`). The first error is mirrored in the action line's cost slot.
- **Completion** (`completionSource`, replaces lang-sql's): context from the token before the cursor:
  after `FROM` → subscriptions of the clusters in scope, read from each cluster's existing subscription list query
  (cached by TanStack Query, at most 500 per cluster, then a last row "Type to narrow");
  after `cluster =`/`IN (` → visible clusters, the disabled ones listed with detail "No read permission";
  after `system =` → the four systems; after `props.` / `headers.` / `body->>'` → `POST /sql/fields` names; after a
  comparison operator on a field → `POST /sql/fields` `VALUE`; otherwise columns (with system badges in the detail),
  keywords and functions. Dynamic sections end with an info row, not selectable: "From a few sampled messages; masked
  where policy masks." Requests are debounced 150 ms; a 2 s timeout shows the static items only.
- **Fold:** after Run the editor is replaced by the folded line: an icon button "Edit query" (`IconPencil`, `Kbd` "e")
  and the echo, a single line of monospace text `--as-text` showing the query from `WHERE` (or from `SELECT` when there
  is no WHERE), truncated with an ellipsis; its full text is the button's accessible description and a tooltip that
  focus opens. Clicking the echo or pressing `e` unfolds and focuses the editor at the end. Folding is instant; a fold
  never discards an edit (the editor state is kept, not remounted: `display: none` on the editor wrapper).
- **Action line:** start: the cost slot, one line, never wraps inside itself:
  - valid: "≈ 41,000 messages in 12 clusters · 3 targets from the index" (`Stat`-style tabular figures, `fontSizes.sm`);
  - unknown estimate: "Estimate unavailable: prod-us did not report queue depth" (never 0);
  - over budget: `StatusBadge tone="warning"` "Over budget" then "≈ 412,000 of 250,000 messages", then the first two
    fixes as `Button variant="subtle" size="compact-sm"` ("Last 1 hour", "Only prod-eu");
  - invalid: `StatusBadge tone="danger"` "Error", the message with the column number ("Unknown column staus at column
    34"), then the first fix as a subtle button ("Use status");
  - planning: the previous text stays, dimmed to `--as-text-dimmed` (no spinner).
  End: **Copy link** (`Button variant="subtle"`, `IconLink`; on success `notify.succeeded` "Copied the link. It opens
  the query without running it."), **Save** (`Button variant="default"`, opens the save popover, 2.8), **Run**
  (`Button` primary with an attached `Menu` chevron: "Run" `Kbd` "Mod+Enter", "Tail" `Kbd` "Mod+Shift+Enter"; Tail is
  disabled with its reason from `plan.tail.reason` and the fix as a menu item, e.g. "Narrow to one cluster").
  While running the Run button becomes **Stop** (`variant="default"`, `IconPlayerStop`, `Kbd` "Mod+."), same
  min-inline-size, so nothing moves. Run is disabled only for `INVALID` and `OVER_BUDGET`, with the reason as its
  description ("Fix the error first" / "Narrow the query first"), and Mod-Enter then moves focus to the first problem.

### 2.5 Results zone

**Cluster strip** (`ClusterStrip.tsx`), shown from the first `cluster` event: a `role="list"` row of chips
(`Button variant="default" size="compact-sm"`, `aria-pressed` for the view filter), ordered: Failed, Not searched,
Not supported, Partial, Running, Queued, Complete. Each chip: the cluster name, then a state word:

| State | Chip text | Tone |
| --- | --- | --- |
| Running | "prod-eu Running 1,204" (examined, live) | neutral; a 2 px progress underline in `--as-accent` when an estimate exists |
| Complete | "prod-eu 18 matched" | neutral |
| Partial | "prod-eu Partial 18 matched" | warning |
| Failed | "prod-eu Failed" | danger |
| Not searched | "prod-us Not searched: permission" / ": budget" / ": busy" / ": revoked" | warning for budget and busy; neutral for permission |
| Not supported | "kafka-1 Not supported" | neutral |
| Captured or sampled source | a trailing word "Index" when every target came from the index | neutral |

When the strip holds more than 8 chips, complete chips collapse into one chip "+46 complete" that opens a
`Popover` list of them. Clicking a chip toggles a **view filter** on the grid (client side): the chip is pressed
(`--as-selected` background, inset accent edge), and a removable mark appears at the start of the status line:
"Showing prod-eu only ✕" in a dashed `--as-border-strong` outline, visibly unlike the query echo. A failed chip's
popover (open on Enter or click with Alt; the chip's own `Menu` with `IconDots`) gives the cause, the next step and
"Retry this cluster".

**Status line** (`StatusLine.tsx`), `role="status"`, `aria-live="polite"` announcing only transitions (started,
complete, partial, stopped): `StatusBadge` word, then figures separated by spacing, not dots:

- running: "Running" · "12,400 examined" · "212 matched" · "2.1 s" (elapsed ticks every 500 ms in tabular figures);
- complete: "Complete" · "41,000 examined" · "212 matched" · "4.2 s";
- partial: `StatusBadge tone="warning"` "Partial" · "1 of 12 clusters failed" · … · **Retry failed**;
- stopped by a bound: `StatusBadge tone="warning"` "Stopped" · "Scan cap reached: first 2,000 of at least 5,400
  matched" · **Load next 2,000**;
- stopped by the user: "Stopped" · "You stopped it at 3.1 s. The rows so far are kept.";
- tail: `StatusBadge` "Tailing" (`--as-live` dot) · "Sample: messages consumed between reads are not shown" (never
  dismissable) or "Captured: every message routed while capture was active" · "48 rows/s" · "12 held back by the rate
  cap" when non-zero.
End: **Details** (opens the Outcome tab).

**Tabs** (Mantine `Tabs`, horizontal, `keepMounted={false}`): "Messages" with the matched count, "Chart" (COUNT
queries only, and then first and default), "Outcome" with the cluster count and a warning dot when any is not
complete (dot plus the word in its `aria-label`: "Outcome, 1 problem"), "Plan". The selected tab is local state.

**Messages tab:**
- *Histogram band* (`HistogramBand.tsx`, 88 px): `@mantine/charts` `BarChart` `type="stacked"`, series: the top 4
  clusters by count in `--as-chart-1..4`, "Other" in `--as-chart-axis`; x axis tick labels in the chosen time zone;
  y axis hidden, gridlines `--as-chart-grid`; legend entries are labelled buttons that toggle the series; a "Show as
  table" icon button swaps the band for a `DataTable variant="static"` of buckets. **Brushing**: pointer drag over
  the band, or with the band focused, `Shift+←/→` to extend a selection and Enter to apply. Applying rewrites the
  time clause to the absolute range (2.9), does not run, and shows `notify` "Time set to 10:05–10:20 UTC." with
  **Undo** (restores the previous text). While rows stream, the band redraws at most once a second.
- *Grid*: `DataTable` (grid renderer). Columns from `resultColumns.ts` via the `columns.ts` factories, `kind` and
  `priority`: pinned **Time** (`kind: 'time'`, priority 0) and **Cluster** (priority 0); then Subscription (1),
  Summary (1, the body's first line or "Not decoded: <reason>"), per-system defaults when every cluster in the result
  is that system (Kafka: Key 2, Partition 3, Offset 3; RabbitMQ: Routing key 2, Exchange 3; Artemis and ActiveMQ:
  Priority 3, Type 3), Source (3: "Live", "Index", "Sample"). A **column chooser** (`IconColumns` button at the
  grid's toolbar end, label "Columns") lists catalogue columns and added property columns; "Add as column" in the
  inspector adds `props.<name>` (`kind: 'text'`, priority 2). Chosen columns and widths persist in
  `localStorage` `as:search-columns`. While rows stream, the order is frozen: new rows are counted in an
  "N new" pill (`Button size="compact-xs" radius="xl"`) at the grid's top edge; clicking it merges and scrolls to the
  first new row. Row click or Enter opens the inspector.

**Chart tab** (COUNT): a horizontal `BarChart` of the top 20 groups in `--as-chart-1`, then a `DataTable` of all
groups (group columns, Count right-aligned tabular). Above both, one line in `--as-text-dimmed`: "Counted over
41,000 messages examined." When capped: `StatusBadge tone="warning"` "Group cap reached" "Showing the first 1,000
groups."

**Outcome tab**: `DataTable variant="static"`, one row per cluster: Cluster, System, State (`StatusBadge`), Source,
Examined, Matched, Time, Cause. A row expands to `NodeOutcomeSummary` (per node) and its notices in words (2.11).
For a tail the last row is "Unobserved" with the gap estimate. Each failed row has "Retry"; a not-searched row has
its fix ("Ask for message:read on prod-us", "Narrow the time window").

**Plan tab**: a `Section` per cluster (h3: cluster name and system word) with a `DescriptionList columns={2}`:
"Source" (Live / Index / Mixed), "Pushed to the broker" (code list), "Evaluated by Rahdar" (code list), "Time bound"
("Seeks to the time" / "In the selector" / "Scanned"), "Estimate", and "Index coverage" with a link "Message index
settings" to `/clusters/<id>/settings?tab=sql-index` when capture would cover a refused or scanned target.

### 2.6 Inspector (`Inspector.tsx`)

An `aside` with `aria-label="Message <messageId> on <cluster>"`, `--as-elevation-2` surface, a start hairline.
Header: subscription, cluster and node (`DescriptionList`), close button `aria-label="Close message"`; actions
**Verify on broker** (index rows only; result as `StatusBadge` "Still on the broker" / "No longer on the broker"),
**Copy as JSON**. Tabs: Body (`BodyCode` from `features/messages` through its `index.ts`; JSON pretty-printed; "Not
decoded: <reason>" with the Raw fallback), Properties, Headers (each a `DescriptionList` whose rows carry value
actions), Raw (hex and text as `HexDump`). **Value actions** on a row's menu button (`IconDots`,
`aria-label="Actions for <name>"`): "Only this" (appends `AND <field> = <literal>`), "Exclude" (`AND <field> <> <literal>`),
"Group by" (rewrites the SELECT to `SELECT <field>, COUNT(*)` and appends `GROUP BY <field>`; the only rewrite, done
on the server-reported clause ranges), "Add as column", "Copy value". A masked value reads "Masked" (`RedactedValue`)
and its "Only this", "Exclude" and "Group by" are disabled with "The value is masked for you". Keys: `j`/`k` next and
previous row, Escape closes and returns focus to the row.

### 2.7 Queries drawer (`QueriesDrawer.tsx`)

Mantine `Drawer position="start"`, size 26rem, title "Queries" (h3 style per the theme), opened by the header
button or `o`. Tabs: **Saved**, **History**, **Examples**.

- *Saved*: two `Section`s, "Yours" and "Shared with everyone". A row: name, the query's first line in monospace
  dimmed, "Shared" `StatusBadge` on shared ones, owner on others' rows, and "1 hidden cluster" when
  `hiddenClusters > 0`. Click loads the query into the editor (no run) and closes the drawer. Own rows have a menu:
  Rename, Make private / Share with everyone, Delete (`ConfirmDialog tone="danger"` "Delete saved query "<name>"",
  held). Empty: `EmptyState kind="empty"` "No saved queries yet" "Save a query you run often from the Save button
  beside Run. Shared queries from your team appear here too."
- *History*: day groups ("Today", "Yesterday", "18 Dec"); a row: time, outcome word, rows, clusters, the query's first
  line. Click loads without running. Each row has "Delete"; the tab's end has "Clear history" (`ConfirmDialog
  tone="danger"`, held, "Delete 37 history entries"). Footer line: "Kept for 30 days on the server, visible only to
  you." Empty: "Nothing run in the last 30 days" "Queries you run are kept here for 30 days."
- *Examples*: 3–4 examples for the systems the caller can search (from `/sql/catalogue`), each with a title and the
  query; click places it, does not run. Below, "Columns" (a static `DataTable` of the catalogue with a Systems
  column), "Wildcards" (one row per system: Kafka "`*` any characters, `regex('…')`"; Artemis "`*` one word, `#` any
  words"; ActiveMQ "`*` one segment, `>` the rest"; RabbitMQ "`*` any characters, `regex('…')`"), "Functions".

**Save popover** (from Save): `TextInput` "Name" (required, ≤ 120, validated on blur; 409 → "You already have a query
called "<name>"."), `SegmentedControl` "Who can see it": "Only me" | "Everyone", with, under "Everyone", the line
"Everyone who can open Message search sees the query text. Clusters they cannot see are hidden from them." Buttons
Cancel / Save (busy while pending). Saving a loaded own query offers "Save changes" and "Save as new".

### 2.8 Add filter popover (`AddFilterPopover.tsx`)

A `Button variant="subtle"` "+ Add filter" at the end of the scope bar. Three steps in one popover (inline-size
22rem), each a labelled control: **Field** (`Autocomplete` of catalogue columns plus `props.`, `headers.`, `body->>'`
names from `/sql/fields`), **Operator** (`Select`: =, ≠, >, <, contains (`LIKE '%v%'`), is empty (`IS NULL`), is set
(`IS NOT NULL`), between), **Value** (`Autocomplete` from `/sql/fields` VALUE, with the sampled note). "Add" appends
the predicate (2.9) and re-plans; it never parses existing clauses back into the popover.

### 2.9 How the click paths edit the text

One module, `queryEdits.ts`, pure and unit-tested, applies `Edit`s:
- **Append a predicate**: if the plan reports a WHERE, insert ` AND <pred>` at the WHERE's end (before `GROUP BY`,
  `ORDER BY`, `LIMIT`), wrapping an existing top-level OR in parentheses first; else insert ` WHERE <pred>` after FROM.
- **Replace the scope or time clause**: replace `plan.scope.clause` / `plan.time.clause`; when null, append.
- **Literals** are SQL-quoted (`'` doubled); identifiers outside the catalogue are double-quoted.
The plan supplies every range (`where`, `groupBy`, `select` ranges are added to `PlanView` as `clauses: { select,
from, where, groupBy, orderBy, limit }: Range|null`), so the web never parses SQL.

### 2.10 States and copy

| State | What shows |
| --- | --- |
| First visit, no fragment | Editor expanded with the placeholder; under it, in the results zone, `EmptyState kind="empty"` title "Search messages across your clusters" description "Write SQL, or start from an example. Nothing runs until you press Run." and 3–4 example buttons (place, not run). Scope bar shows "All 12 clusters", "Any time"; the cost line shows the plan for `SELECT * FROM *` once typed |
| Restored from a link | Editor expanded with the query; cost shown; a `Notice tone="info"` above the results zone: "Opened from a link. Review it, then press Run." plus, when relative, "The time window is relative to now." and, when `hiddenNamed > 0` or `notReadable`, "2 of 5 clusters in this query cannot be read by you." |
| Composing | Editor expanded, lint live, cost live |
| Invalid | Error in the cost slot; Run disabled with "Fix the error first" |
| Over budget | Warning in the cost slot with fixes; Run disabled with "Narrow the query first" |
| Running | Editor folded, strip, status "Running", grid streams, Stop |
| Partial | Status "Partial", failed chips first, Retry failed |
| Complete | Status "Complete" |
| Empty result | `EmptyState kind="empty"` "No messages matched" "Searched 41,000 messages in 12 clusters. Widen the time window or remove a filter." with "Edit query" |
| Filtered-empty (view filter) | `EmptyState kind="filtered"` "No rows from prod-eu in this result" with "Clear the view filter" |
| Nothing searchable | `EmptyState kind="unreachable"` "No cluster could be searched" listing each cluster and its cause |
| No subscription matched | `EmptyState kind="empty"` "No subscription matches orders.* in the searched clusters" "Check the name, or see Examples for each system's wildcards." |
| Tailing | Status "Tailing", the sample or capture sentence, N new pill, Stop |
| Stopped | Status "Stopped" with the bound and Load next |
| Error (request failed) | `ErrorState` (block) in the results zone from the problem body; Retry where it can help |
| Stream lost | `ErrorState` inline above the grid "The connection to the search was lost after 3.1 s. The rows so far are kept." with "Run again" |
| No readable cluster (page gate) | `EmptyState kind="empty"` "Searching needs message:read on a cluster" "An administrator gives it in Administration → Teams." No editor |
| Loading the page | `LoadingState` of the query zone's size, label "Loading Message search" (fades in after 150 ms) |

### 2.11 Notices per system (`notices.ts`, words fixed here)

| Code | Text |
| --- | --- |
| `BODY_TRUNCATED` (Artemis) | "Bodies longer than the broker's management-message-attribute-size-limit were cut, so a body condition may have missed messages on <node>." |
| `BROWSE_WINDOW` (ActiveMQ) | "<queue> holds more than the broker returns to a browse (maxBrowsePageSize <n>, <m> returned). Turn on capture to search all of it." |
| `LOG_COLUMN_ABSENT` | "This cluster's messages have no key; the query needs one." (or partition, offset; per queue when only some are left out). The cluster reads "Cannot match" in the strip and is not counted as left out |
| `NOT_BROWSABLE` (RabbitMQ) | "<queue> is a <classic/quorum> queue; RabbitMQ can read only streams without taking messages. Use a stream, or turn on capture." |
| `DEFAULT_EXCHANGE` (RabbitMQ capture) | "Messages published to the default exchange straight to <queue> are not captured." |
| `TIME_SECOND` (RabbitMQ) | "The stream was read from the whole second before the start time." |
| `SCAN_LARGE_TOPIC` (Kafka) | "<topic> has more records in the window than the scan cap; narrow the time window." |
| unknown code | "A notice this version does not describe: <code>." (never the raw object) |

### 2.12 Keyboard map

Page keys follow the shell's single-key switch and never fire inside an input, the editor or a menu
(`ignoredForShortcuts`). Every key is listed in Shortcuts help (`?`) under a "Message search" group and mirrored as a
palette action.

| Key | Where | Action |
| --- | --- | --- |
| `g` `w` | anywhere | Open Message search (`SEARCH_KEY`, global like `g e`) |
| `/` | page | Focus the query (the editor registers as the view's filter in `filterShortcut.ts`; unfolds it) |
| `Mod+Enter` | editor and page | Run |
| `Mod+Shift+Enter` | editor and page | Tail |
| `Mod+.` | editor and page | Stop; rows are kept |
| `Escape` | editor | Closes completion, then (second press) folds the editor when a result exists and moves focus to the grid; never discards text |
| `Escape` | inspector | Close it, focus returns to the row |
| `Escape` then `Tab` | editor | Leaves the editor (CodeMirror's tab trap is off after Escape; announced "Tab now moves focus out of the editor") |
| `e` | page | Expand the editor and focus it |
| `o` | page | Open the Queries drawer |
| `j` / `k` | inspector open | Next / previous message |
| `F8` / `Shift+F8` | editor | Next / previous problem |
| Arrows, Enter | grid | Roving cell focus (one tab stop), Enter opens the inspector |
| `Shift+←/→`, Enter | histogram focused | Brush and apply |

Lint results are announced in an `aria-live="polite"` region ("1 error: Unknown column staus at column 34"), at most
once per plan answer.

### 2.13 Motion (emil-design-eng)

- Inspector opened by pointer: `transform: translateX(var(--mantine-spacing-md))` and `opacity: 0` to rest,
  `var(--as-duration-base)` `var(--as-ease-out)`; closing `var(--as-duration-fast)`. Opened by keyboard (Enter,
  `j`/`k`): no animation.
- Queries drawer: Mantine transition `slide-right` at `var(--as-duration-base)`, `--as-ease-out`; opened with `o`: duration 0.
- Popovers (scope, time, add filter, save): `pop` from the trigger (`transform-origin` at the trigger), scale 0.97 to
  1 with opacity, `var(--as-duration-fast)`.
- Fold and unfold, tab switches, chip changes, streamed rows, the status line's figures: instant.
- "N new" pill: enters with opacity and `translateY(-4px)`, `--as-duration-fast`; leaves instantly.
- Run, Stop, chips: `scale(0.97)` on `:active`, `--as-duration-fast`.
- Under reduced motion every duration is 0 (the theme already zeroes the tokens).

### 2.14 Accessibility

One h1; tab panels are `role="tabpanel"` with `Section` h2 headings where they hold more than one part (Plan: h2
"Plan", h3 per cluster). Every icon button has an accessible name; chips name their state in words; the view-filter
mark is a button "Remove the view filter: prod-eu"; disabled controls carry their reason through an adjacent focusable
info button (`aria-describedby`). Targets ≥ 24 × 24 px. Contrast from tokens only; the dashed view-filter outline uses
`--as-border-strong` (3:1). axe clean in light and dark in every state of 2.10.

## 3. Engine

### 3.1 Grammar (accepted after JSqlParser parses; the validator walks the tree)

```ebnf
query       = "SELECT" select "FROM" source [ "WHERE" expr ] [ "GROUP BY" groupItem { "," groupItem } ]
              [ "ORDER BY" order { "," order } ] [ "LIMIT" int ] ;
select      = "*" | column { "," column } | groupItem { "," groupItem } "," "COUNT(*)" ;
source      = pattern [ "." qualifier ] | "regex" "(" string ")" ;      (* qualifier: broker | index, as today;
                                                                          regex() is matched against subscription names
                                                                          on every system, unanchored, with a step bound *)
pattern     = name with each system's wildcards: Kafka and RabbitMQ "*" any characters; Artemis "*" one word, "#" any;
              ActiveMQ "*" one segment, ">" the rest; a lone "*" is every queue or topic on every system;
              a bare name (no quotes) such as FROM * or FROM orders.# is read, and "/*" or "--" inside it is not
              a comment ;
expr        = term { "OR" term } ;  term = factor { "AND" factor } ;  factor = [ "NOT" ] ( "(" expr ")" | predicate ) ;
predicate   = operand cmp operand | operand [ "NOT" ] "IN" "(" literal { "," literal } ")"
            | operand [ "NOT" ] "BETWEEN" operand "AND" operand | operand "IS" [ "NOT" ] "NULL"
            | operand [ "NOT" ] "LIKE" string | fulltext ;                 (* fulltext as today, index only *)
operand     = column | "props." name | "headers." name | "body->>'" path "'" | literal | func ;
func        = "now()" | "lower(" operand ")" | "upper(" operand ")" | "now()" "-" "INTERVAL" string ;
groupItem   = column | "cluster" | "system" | "props." name | "body->>'" path "'" ;
```

New columns: `key`, `partition` and `offset` (log-only: a Kafka record has a key, a partition and an offset, a RabbitMQ
stream record an offset; on a queue and in the index they are NULL, so `key = 'x'` leaves the row out and `key IS NULL`
keeps it; allowed in WHERE, SELECT, GROUP BY and ORDER BY; a key a masking rule covers is refused for a caller without
clear access like any masked field), `cluster` (text, every system, a target predicate: `=`, `<>`, `IN`, `NOT IN` only), `system` (text,
target predicate), `timestamp_type` (Kafka), `exchange` and `routing_key` (RabbitMQ). `cluster` and `system` are
resolved by the planner and never reach a broker or the index as text. A `cluster` reference under `OR` or `NOT` is
legal and evaluated by the planner over the cluster set (scope kind `CUSTOM`).

Validation additions in `SqlQueryParser`: each node's source position from JSqlParser's `ASTNodeAccess` tokens
(begin and end line and column, converted to offsets); a `Mark` per finding; near-miss suggestions by
Damerau-Levenshtein ≤ 2 over columns, functions, cluster names the caller can see, and subscriptions in scope.
`COUNT(*)` requires `GROUP BY` of the other select items (`GROUP_BY_REQUIRED` with a fix that adds it); any other
aggregate is `AGGREGATE_NOT_ALLOWED`.

### 3.2 Pushdown and evaluation

`PredicateSplitter` takes the top-level AND conjuncts; a conjunct with no `OR`, no `NOT` over a body or JSON path, and
only selector-expressible operands is pushed to Artemis and ActiveMQ selectors (built from the tree, never text, by
`SelectorRenderer`); everything else is residual, evaluated by `TargetPredicateEvaluator`, now a full three-valued
boolean evaluator (SQL NULL semantics) over governed content. Kafka and RabbitMQ push nothing; a time conjunct becomes a
`Position.AtTime` start (Kafka per partition via `Offsets.atTime`, RabbitMQ stream via `x-stream-offset`).

### 3.3 Aggregates and histogram

A COUNT query streams a fold: per cluster a `Map<GroupKey, Long>` merged into the query's map; capped at
`rahdar.sql.max-groups` (1 000) distinct keys, after which new keys are not added and `capped` is true. On the index
path the fold is one `GROUP BY` SQL statement over `cluster_id = ANY(?)`. The histogram bins the matched rows'
`timestamp` into at most `rahdar.sql.histogram-buckets` (120) buckets of a step chosen from 1 s, 5 s, 15 s, 1 min,
5 min, 15 min, 1 h, 6 h, 1 d to fit the time clause, or the data's extent when there is none; the index path uses
`date_bin`.

### 3.4 ORDER BY across clusters

A query with `ORDER BY` reads every cluster before it cuts: the rows arrive cluster by cluster, so a LIMIT must not keep
the first rows to arrive. The coordinator ranks the rows of all clusters by the query's order (`ORDER BY cluster`
sorts by the cluster's name and `system` by its system, on the live and the index path; `lower(cluster)` and
`upper(system)` are refused with the fix, since names compare exactly; `match_rank` ranks by the relevance the index
returns with each row), keeps the top N and states the answer in `done.order`, the row keys. The grid places the rows
in that order, or, once the operator has scrolled or opened a row, only drops the rows outside the answer so nothing
moves under them. A COUNT on a live broker is bounded by the scan cap, not the row cap, and says so when it stops there.

### 3.5 A condition that needs a log column plans only the targets that have it

When a top-level AND conjunct of WHERE is never true on NULL (a comparison, `IN`, `LIKE`, `BETWEEN` or `IS NOT NULL`
on `key`, `partition` or `offset`), a target without that column cannot match: a queue, the index, and, for `key` and
`partition`, an unpartitioned log. The planner leaves such targets out, so no queue is read and no budget is spent on
them, and says so in a `LOG_COLUMN_ABSENT` notice ("This cluster's messages have no key; the query needs one."). A
cluster left with nothing to read is reported `NOT_SEARCHED` with reason `NO_COLUMN` and cause code
`LOG_COLUMN_ABSENT`; it is neutral in the status line and the strip, not a failure. `key IS NULL`, an `OR` with the
column, and a condition under `NOT` keep every target; where a column is only named (SELECT, ORDER BY) the plan
carries the notice that it is NULL there, and reads the target.

## 4. Coordinator, budget and permits

- **`EstateQueryCoordinator`** (`feature/sql`): resolves the partition of clusters (5), builds one `QueryBudget`, and
  runs each readable cluster through the existing `BrokerQueryExecutor` or `IndexQueryExecutor`, through a new
  `BoundedFanOut` in `kernel/core` (virtual threads, a `Semaphore` of `rahdar.sql.clusters-at-once` = 4, a
  deadline, a `CancellationToken` checked before every broker read). `EstateScope.inParallel` moves onto it.
  Order: index-only clusters first (cheap), then broker clusters by ascending estimate, unknown last.
- **The index path** for every index-covered target of every cluster is one statement with `cluster_id = ANY(?)`
  whose ids come only from the readable set.
- **`QueryBudget`**: atomic counters for targets (`maxTargets` 50 total, checked at plan), messages examined
  (`scanCap` 50 000 total; a broker page reserves `min(pageSize, remaining)` before it reads, so no cluster
  overspends), rows (`maxRows` 2 000), and the wall clock (`timeout` 30 s). A cluster that cannot reserve is
  reported `NOT_SEARCHED`/`BUDGET` if it never started, or `PARTIAL` if it had. "Load next" sends `after`, a signed
  cursor that records, per node of each cluster, how many rows were delivered (the nodes of a cluster are read in
  parallel, so a count per cluster could name different rows) and the instant a relative time clause was resolved at,
  and runs a fresh budget of the same size: each node skips its own count and the window is the first run's. A cursor
  from an older release is refused and the search is run again.
- **Permits**: one `HeavyRequests` permit per query for the user (existing `maxConcurrentQueries` 2, across replicas,
  ADR-0196) and one per cluster under the key `sql:cluster:<id>` (`rahdar.sql.permits-per-cluster` 3). A cluster whose
  permits are taken is `NOT_SEARCHED`/`BUSY` with `retryAfterSeconds`; the others run. Per-node management permits
  stay as today.
- **Lifecycle**: the replica that redeems the ticket holds the whole query (ADR-0064). `SseEmitter` `onCompletion`,
  `onError` and `onTimeout` cancel the token, release every permit, and close receivers; `/stop` does the same and
  sends `done`; it reaches the replica that holds the search over the bus and answers 202 either way, and a search
  still starting when it arrives is dropped and ends as stopped. The stream lifetime is `timeout` for RUN and `rahdar.sql.tail-lifetime` (30 min) for TAIL.
- **Tail**: allowed when the scope is one cluster, or every target is index-covered. Rows are rate-limited to
  `rahdar.sql.tail-max-rate` (50 rows/s, excess counted in `tail.held`). Permission is re-checked at open and on every
  poll; a revoked cluster sends `cluster` `NOT_SEARCHED`/`REVOKED` and stops.
- **Properties** (`SqlProperties`, with `spring-configuration-metadata` descriptions): existing ones unchanged, plus
  `clusters-at-once` 4, `permits-per-cluster` 3, `max-groups` 1 000, `histogram-buckets` 120, `tail-max-rate` 50,
  `tail-lifetime` 30m, `history-retention` 30d, `max-saved-per-user` 200, `sample-cache-entries` 2 000,
  `sample-ttl` 60s. A raise of any default is recorded with its measurement as an amendment to ADR-0273.

## 5. Security

- **Partition clusters** (`QueryScopeResolver`): the visible set comes from the cluster registry filtered by
  `perm.can(cluster:read)`; readable = visible ∩ `ClusterAccessGuard.mayAll(id, [message:read])`. Never
  `requireClusters` (all-or-nothing). A literal naming a cluster outside the visible set yields `UNKNOWN_CLUSTER`
  with the same message, code and range as a name that exists nowhere; timing is not equalised beyond doing no broker
  or index work for either.
- **Masked fields**: `SqlGovernance.guardPredicates` walks the whole boolean tree per cluster (OR, NOT, BETWEEN,
  IS NULL, IN, LIKE) and `GROUP BY`; a classified field for a caller without `clearAccess` on that cluster refuses
  the query (`masked-field-predicate`, naming field and cluster). Residuals are evaluated over masked content when
  `clearAccess` is false. Tests per construct, including the OR existence oracle.
- **Audit**: one parent `audit_event` (`sql.query`) with the masked text, cluster ids, targets, sources, rows; one child
  per cluster (`sql.query.cluster`) with the parent's query id, so cluster-scoped audit readers see their part. A
  sample read for completion is one `sql.sample` event per cache miss.
- **Completion samples**: the cache holds raw values (bounded: `sample-cache-entries`, ≤ 50 values of ≤ 256 chars
  each, TTL `sample-ttl`; about 25 MiB worst case per replica, stated in the properties' description); every request
  re-checks cluster access, then governs the values with the caller's `clearAccess` before answering; the cache key
  never includes the caller, and the answer is never cached.
- **Saved queries**: owner checks on PUT and DELETE (403); hidden-cluster literals rewritten on read; running by id
  re-plans under the runner.
- **CSV export** (`exportRows.ts`): governed rows only; a string cell starting with `=`, `+`, `-`, `@`, tab or CR is
  prefixed with `'`; a test per character.
- **Telemetry**: the console error reporter (ADR-0271) sends `location.origin + location.pathname + location.search`,
  never `location.hash`.

## 6. Capture on RabbitMQ and ActiveMQ Classic

Both implement `MessageTaps`; `CaptureReconciler`, `CaptureCoverage`, `CaptureLoss` and `CaptureConsumer` lose their
Artemis assumptions (the holding queue is read through `Transport.receiver` with the mode and cursor the tap names).
`SqlModule`'s `SQL_INDEX` feature becomes `onSystems(ARTEMIS, ACTIVEMQ, RABBITMQ)`. The Settings → Message index
section, the dry-run preview (`POST /clusters/{id}/sql/index?dryRun=true`) and the held confirmation are unchanged in
shape; the preview lists each system's objects (`NodeOutcomeSummary`, one row per object).

### 6.1 RabbitMQ (`system/rabbitmq/RabbitMqTaps.java`)

- **Holding object**: stream `rahdar.capture.<installation-id>.<tap>` in the queue's vhost, created with
  `Operation.Create` and attributes `x-queue-type=stream`, `x-max-length-bytes = maxBytes`, `x-max-age = expiry`
  (`ringSize` has no stream equivalent and is stated so in the preview).
- **Bindings**: for each binding of the captured queue whose source is not the default exchange, a binding from the
  same exchange to the stream with the same routing key and arguments (`Operation.Create` on `rabbitmq.binding`).
  Reconcile adds missing and removes extra stream bindings each tick (`installed` lists the stream's bindings).
- **Refusals** (`TapRefusal`): the queue has no binding other than the default exchange ("Only default-exchange
  publishes reach <queue>; capture cannot copy them."); another user's `read` permission regex on the vhost matches the
  stream name (names the user; snippet: the permission regex that excludes `^rahdar\.capture\.`).
- **Reading**: `Messages.browse(stream, scope, BrowseRequest)` paged from `Position.AtOffsets({stream shard: read_offset + 1})` (a
  receiver has no start position in `ReceiverOptions`); after a batch is stored, the last row's `rabbitmq.x-stream-offset`
  is written to `message_index_subscription.read_offset` (a capture that reads one log for the whole cluster keeps
  it on the subscription, not on a node's `message_capture_node.read_offset`, because it must resume at the same offset when another node begins serving it); the offset is cleared when the tap
  is removed, so a re-created stream is read from its start. When the driver refuses the offset because the stream was truncated
  past it, the reader restarts at `Position.Earliest()` and adds `firstOffset − read_offset − 1` to `dropped_estimate`;
  `dropped()` returns that sum.
- **Coverage**: always carries `DEFAULT_EXCHANGE`.

### 6.2 ActiveMQ Classic (`system/activemq/ActiveMqTaps.java`)

- **Precondition**: topic `VirtualTopic.Mirror.<queue>` exists on the node (Resources read of `activemq.topic`);
  otherwise `TapRefusal` with `settingsSnippet`:

```xml
<!-- On <broker>: mirror every queue to a topic Rahdar can subscribe to. -->
<broker useMirroredQueues="true" …>
<!-- Or, where <destinationInterceptors> is configured explicitly, keep virtual topics and add: -->
<destinationInterceptors>
  <virtualDestinationInterceptor>
    <virtualDestinations><virtualTopic name="VirtualTopic.>" prefix="Consumer.*."/></virtualDestinations>
  </virtualDestinationInterceptor>
  <mirroredQueue copyMessage="true" prefix="VirtualTopic.Mirror." postfix=""/>
</destinationInterceptors>
<!-- The holding queues never block producers, and only Rahdar reads them. -->
<destinationPolicy><policyMap><policyEntries>
  <!-- A wildcard matches a whole name segment (measured on 6.4.0: "Consumer.rahdar-*" never matched), so this covers
       every virtual topic consumer queue on the mirror. -->
  <policyEntry queue="Consumer.*.VirtualTopic.Mirror.>" producerFlowControl="false" memoryLimit="64mb"/>
</policyEntries></policyMap></destinationPolicy>
<!-- one entry per holding queue, named exactly -->
<authorizationEntry queue="Consumer.rahdar-<instance>-<subscription>.VirtualTopic.Mirror.<queue>" read="<rahdar-role>" write="admins" admin="<rahdar-role>"/>
```

- **Holding object**: queue `Consumer.rahdar-<tap>.VirtualTopic.Mirror.<queue>` (`Operation.Create`). After creating
  it, the tap reads its `ProducerFlowControl` (group A); `true` → delete it again and refuse with the policy entry.
- **Bound**: the reconciler reads the holding queue's `QueueSize` each tick; above `ringSize` it deletes the queue,
  marks the capture `DEGRADED` ("The holding queue passed <ringSize> messages, so it was removed; capture lost messages
  from <time>.") and re-creates it on the next tick when the depth is back under control. Loss from removal is unknown
  and said so.
- **Reading**: `Transport.receiver(queue, CONSUME, TRANSACTED)` as Artemis does today.
- **Access**: not readable over management; the preview and status say "The broker does not report who may read the
  holding queue. Apply the authorization entry shown." (`message-capture` spec).
- **Browse window**: with group A, `BROWSE_WINDOW` names the queue's actual `MaxBrowsePageSize`.

## 7. The four systems

| | Kafka | Artemis | ActiveMQ Classic | RabbitMQ |
| --- | --- | --- | --- | --- |
| Live read | Topic log by partition and offset (`LogTargets`), cluster read as a whole | Browse over Jolokia per node | JMS browse (`BrowseWindow`) | Streams by offset (`StreamReader`); classic and quorum refused unless captured |
| Pushdown | None | Selector | Selector | None |
| Time | `AtTime` seek per partition | Selector bound | Selector bound | Stream `AtTime`, 1 s precision |
| Limit stated | Scan cap on large topics | Body cut by the attribute size limit | `MaxBrowsePageSize` per queue | Default-exchange publishes not captured |
| Own columns | key, partition, offset, timestamp_type | priority, type, group | priority, type, group | offset (streams), exchange, routing_key |
| FROM wildcards | `*` any characters, `regex()` | `*` one word, `#` any | `*` one segment, `>` the rest | `*` any characters, `regex()` |
| Capture | None (retained log) | Divert (exists) | Mirror topic → consumer queue | Stream bound like the queue |
| Tail | Log tail | Capture bus or selector high-water mark | Selector high-water mark or capture | Stream tail or capture |
| Real-broker test | `KafkaSqlRealBrokerTest` (extended) | `TimestampSelectorBrokerTest`, `CaptureTailRealBrokerTest` (existing) | new `ActiveMqSqlRealBrokerTest`, `ActiveMqCaptureRealBrokerTest` | `RabbitMqSqlRealBrokerTest` (extended), new `RabbitMqCaptureRealBrokerTest` |

Capture, retention and coverage read an index pattern in the cluster's own wildcards, like a search of the same name. A
Kafka record decoded through the schema registry carries its JSON as the body in a search, so body predicates, the
summary and masking rules apply to its fields; a plain JSON record on a topic bound to the json serde, or to none, is
shown as itself, not as "Not decoded: no-schema-id". A cluster down while its logs are listed is left out and the
others are searched.

## 8. Schema (sql module, `.claude/rules/30-database.md`)

`changes/0002-saved-query.sql` — `--changeset rahdar:feature-sql-0002-saved-query`

```sql
CREATE TABLE sql_saved_query (
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    name text NOT NULL,
    query text NOT NULL,
    visibility text DEFAULT 'PRIVATE' NOT NULL,
    id uuid DEFAULT uuidv7() NOT NULL,
    owner_id uuid NOT NULL,
    CONSTRAINT pk_sql_saved_query PRIMARY KEY (id),
    CONSTRAINT fk_sql_saved_query_owner FOREIGN KEY (owner_id) REFERENCES app_user (id) ON DELETE CASCADE,
    CONSTRAINT ck_sql_saved_query_visibility CHECK (visibility IN ('PRIVATE', 'SHARED')),
    CONSTRAINT ck_sql_saved_query_name CHECK (char_length(name) BETWEEN 1 AND 120),
    CONSTRAINT ck_sql_saved_query_query CHECK (char_length(query) <= 20000)
) WITH (fillfactor = 90);
CREATE UNIQUE INDEX ux_sql_saved_query_owner_name ON sql_saved_query (owner_id, lower(name));
CREATE INDEX ix_sql_saved_query_shared ON sql_saved_query (name) WHERE visibility = 'SHARED';
--rollback DROP TABLE sql_saved_query;
```

`changes/0003-query-history.sql` — `--changeset rahdar:feature-sql-0003-query-history` (append-only history,
range-partitioned by day with no default partition; `PartitionSpec("sql_query_history", "ran_at", DAY, 2,
"autovacuum_vacuum_insert_scale_factor=0, autovacuum_vacuum_insert_threshold=10000, autovacuum_freeze_min_age=0")`)

```sql
CREATE TABLE sql_query_history (
    ran_at timestamptz NOT NULL,
    duration_ms bigint,
    rows_returned bigint DEFAULT 0 NOT NULL,
    cluster_count integer NOT NULL,
    query text NOT NULL,
    outcome text NOT NULL,
    id uuid DEFAULT uuidv7() NOT NULL,
    user_id uuid NOT NULL,
    CONSTRAINT pk_sql_query_history PRIMARY KEY (id, ran_at),
    CONSTRAINT fk_sql_query_history_user FOREIGN KEY (user_id) REFERENCES app_user (id) ON DELETE CASCADE,
    CONSTRAINT ck_sql_query_history_outcome CHECK (outcome IN ('COMPLETE', 'PARTIAL', 'STOPPED', 'FAILED', 'REFUSED'))
) PARTITION BY RANGE (ran_at);
CREATE INDEX ix_sql_query_history_user ON sql_query_history (user_id, ran_at DESC);
--rollback DROP TABLE sql_query_history;
```

Retention: a `ScheduledJob` `sql-history-retention` (installation-wide, daily) drops partitions older than
`history-retention` through `PartitionDrops`. History stores the text as the user typed it (it is visible only to
them, and must reload as written); the audit record keeps the masked text.

`changes/0004-capture-read-offset.sql` — `--changeset rahdar:feature-sql-0004-capture-read-offset`

```sql
ALTER TABLE message_capture_node ADD COLUMN read_offset bigint;
--rollback ALTER TABLE message_capture_node DROP COLUMN read_offset;
```

`changes/0005-subscription-read-offset.sql` — `--changeset rahdar:feature-sql-0005-subscription-read-offset`

```sql
ALTER TABLE message_index_subscription ADD COLUMN read_offset bigint;
--rollback ALTER TABLE message_index_subscription DROP COLUMN read_offset;
```

All four are expand-only; the previous release ignores the new tables and the nullable column, so a rolling upgrade
is safe. `ChangesetLintTest`, `SchemaLintTest` and `db-upgrade` check them.

## Decisions and rejected alternatives

- **Clusters as a column, not a picker state** — one source of truth that saves, shares and audits; a picker beside
  the text would drift from it (ADR-0273).
- **The server reports clause ranges; the web never parses SQL** — one parser, so the scope bar and the engine cannot
  disagree. Rejected: a lezer-based client parse.
- **Hotkey `g w` as a global sequence** — free in both letter maps; a search is wanted from inside a cluster as much as
  from the estate. Rejected: `g s` (estate Settings), `g m` (cluster metrics), a modifier chord (the shell's
  navigation is `g`-letter by ADR-0109).
- **Top 4 clusters plus Other in the histogram** — the theme has four series tokens; a fifth colour would sit too close
  to the accent or a tone.
- **RabbitMQ capture as a stream** — restart-safe offsets and countable loss. Rejected: a ring-bounded classic queue.
- **Classic capture through mirrored queues and a virtual-topic consumer queue** — the broker's own copy mechanism; the
  holding queue is an ordinary queue Rahdar can size, read and delete. Rejected: a durable topic subscriber (hidden
  from queue views, harder to bound) and Camel routes (a broker plugin).
- **History partitioned by day** — the rule for history tables; retention is a partition drop, not a DELETE.

## Risks / Trade-offs

- [One budget across many clusters reaches its cap sooner] → the cost line, fixes and "Load next" make it visible and
  recoverable; defaults change only with a measurement.
- [Classic mirroring copies every queue's traffic to a topic] → stated in the preview: with no subscriber the broker
  drops the copies; with Rahdar's queue only captured queues are held. The operator decides by applying the snippet.
- [Classic holding queue removal loses messages] → reported as DEGRADED with the time; the ring size is the operator's.
- [Classic access to the holding queue cannot be verified] → stated in preview and status; whether to allow arming at all without it is a question put to the user.
- [Raw values in the sample cache] → bounded, short TTL, never answered without governance, never keyed by caller.
- [A busy cluster is skipped] → stated per chip with retry time; never silent.
- [JSqlParser positions are line/column] → converted once in the parser; tests on multi-line queries with tabs.

## Migration Plan

1. OpenBroker release with group A; Rahdar raises `openbroker.version`.
2. Deploy: new tables and column on boot; the old cluster SQL endpoints are gone (BREAKING in the commit, with the
   new paths in the body); browser-local history (`localStorage` key `rahdar.sql.history`) is not migrated and the key is removed on first
   load; `/clusters/$id/sql` links redirect.
3. Rollback: the previous release ignores the new tables; the changesets have rollbacks.

## Open Questions

None that change the specs or tasks. Questions for the user are listed in the planner's return.
