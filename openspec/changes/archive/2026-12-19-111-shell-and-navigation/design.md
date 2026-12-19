# Design: 111 shell and navigation

## Context

See proposal.md for why. What the code does today, and what constrains the design:

- `kernel/shell/RootLayout.tsx` draws a 56 px `AppShell.Header` as a three-column grid (place, search, status),
  but the place column holds only the brand, the `shell.header` indicators and `UpdateChip`. The cluster switcher
  is the `shell.navbar` contribution of `features/clusters` (`ClusterSwitcher`, a 3.5 rem card with a collapsed
  monogram), rendered above `ClusterViewNav` or `EstateNav`.
- `features/clusters/ClusterHeader.tsx` (`cluster.header`) renders a `data-context-line` fieldset (environment,
  "1 node · healthy", the first health note) that `ClusterLayout` floats to the end of a line above the page, plus a
  stale-features `Notice`. While the cluster loads it reserves one line; a health notice arriving later moves the
  page.
- `FreshnessBar` shows dot, word, a ticking "updated Ns ago" (with an 8.5 rem reserved track) and the pause
  `ActionIcon`, and announces state changes through its own hidden `role=status`. Its states come from
  `useFreshness` (query cache), `useStreamStatus` (worst of the mounted streams: connecting, live,
  reconnecting, offline) and `usePollingPaused`/`usePendingChange`. The stream reconnects with capped
  exponential backoff; nothing can ask it to retry at once.
- `CommandPalette` builds `SpotlightActionGroupData[]` and leaves Mantine's default filter on, so a hidden feature
  appears in a trailing "Not on this cluster" group. Recents exist only per cluster (`as:recents:<clusterId>`).
- `NavGroup`'s heading is a Mantine `Text` with `padding-inline: var(--as-nav-pad-inline)`. The captures of
  2026-12-18 show it at the column's edge (8 px) while the row labels start at 50 px in the sidebar and 16 px in a
  section list: its padding is not applied, and the sidebar's labels sit after an icon track the heading ignores.
- The sign-in screens: `LoginView` (card 23 rem, local `.notice`/`.failure`), `SecondFactorForm` (also used by
  the step-up dialog, local `.failure`), `ChangePasswordView` and `EnrolSecondFactorView` (their own
  `.screen`/`.card`/`.wide` in `Identity.module.css`). All four are on `PUBLIC_PATHS`, outside the shell.
- Constraints: tokens only (`--as-*`, `--mantine-spacing-*`), logical properties, motion from `other.motion`
  (fast 120 ms, base 180 ms, slow 240 ms; `--as-duration-*`, zeroed by `prefers-reduced-motion`) and
  `--as-ease-out`; the kernel never imports a feature; a plugin reaches the shell only through slots
  (`kernel/plugins/validate.ts`); desktop only (1280 to 1920 px, and 200 % zoom, which is a 640 px layout).

### Library facts (Mantine 9.9.1)

ctx7 refused the lookup (monthly quota exceeded), so the facts below were read from the published
`@mantine/spotlight@9.9.1` package itself (`npm pack`, `lib/Spotlight.d.ts`, `esm/Spotlight.mjs`,
`esm/default-spotlight-filter.mjs`, `esm/limit-actions.mjs`), the version `web/package.json` pins.

- `Spotlight` takes `filter?: (query: string, actions: SpotlightActions[]) => SpotlightActions[]` and renders
  `limitActions(filter(query, actions), limit)` in the order returned: each returned group becomes one
  `Spotlight.ActionsGroup` with its actions in the order given, and `nothingFound` shows when the result is empty.
  The filter runs on every query, the empty one included.
- The default filter flattens every group, keeps two tiers (label contains the query; description or keywords
  contain it), then regroups by first appearance. So a group's position follows its best member, but members of one
  group stay contiguous: Spotlight cannot interleave one group's rows between another's.
- An action takes `label`, `description`, `leftSection`, `rightSection`, `dimmedSections`, `keywords`,
  `highlightQuery`, `disabled` (it is a `button`), `closeSpotlightOnTrigger`, and `onClick`.

**Answer:** yes, `filter` can rank across groups: it receives every group and returns any order. The palette passes
its own `filter` (`rankPalette`) and keeps groups. A hidden feature is placed in the group of its sidebar
heading (Observe, Messaging, …) and scored by the same function as the real rows, so it lands beside its siblings at
the rank its match earns, and that group rises or falls with its best row. A flat list with section tags was
rejected: it loses the sidebar's grouping that lets an operator find a view where the rail shows it.

The Combobox shape for the switcher is the one `ClusterSwitcher` already uses and the `mantine-combobox` skill
describes: `useCombobox` store, `Combobox.Target targetType="button"` around a real `button`,
`Combobox.Dropdown` with `Combobox.Search`, `Combobox.Options` holding `Combobox.Group`s of
`Combobox.Option`s, `Combobox.Empty`; `focusSearchInput`/`selectFirstOption` on open, `focusTarget` on a
keyboard close. No new library or API is used. (Not re-checked against Mantine docs because of the ctx7 quota; the
existing, passing `ClusterSwitcher.test.tsx` exercises every call named here.)

## Goals / Non-Goals

**Goals:** one statement of the place, in the header, on every page; a sidebar that starts with the first view;
freshness that is silent when current and unmissable when not; a palette that finds a hidden feature where it
belongs; one layout for every "nothing here" page and for every signed-out screen; zero layout shift on entering a
cluster.

**Non-Goals:** which features are hidden (102); a customisable sidebar; a second way to pick a cluster; mobile;
any backend, API, MCP or database change; translating the UI.

## UI contract

Words an operator reads are in quotes and are final copy. Sizes are tokens. "Dimmed" is `--as-text-dimmed`.

### 1. The header (56 px, `AppShell.Header`)

One line that never wraps, on one control height (`--as-control-h-xs`), a hairline `--as-border` under it.
Grid: `grid-template-columns: minmax(0, 1fr) minmax(16rem, 30rem) minmax(max-content, 1fr)`,
`gap: var(--mantine-spacing-md)`, `padding-inline: var(--mantine-spacing-md)`. Each track's width is set by
the grid, not its content, so nothing in one zone moves another.

| Zone | Contents, in order |
| --- | --- |
| **Place** (start) | Brand link (24 px mark + product name, to `/`); a 1 px vertical `Divider` (block-size 1.25 rem); the `shell.context` contributions (the context switcher). |
| **Search** (centre) | The palette trigger, unchanged: icon, "Search or jump to…", `Kbd` "⌘K" / "Ctrl K". |
| **Status and controls** (end) | The `shell.header` contributions (firing alerts, plugin attention); `UpdateChip`; the freshness mark; a vertical `Divider`; `InboxBell`; `ShortcutsHelp`; `UserMenu`. Gap `--mantine-spacing-sm`. |

- Truncation: in the place zone the brand's name truncates first (the mark stays), then the switcher's text by its
  own rules below. At 200 % zoom (`max-width: 40rem`, the existing media query) the search shows icon and key only,
  the brand shows the mark only, and the switcher drops its secondary text.
- `UpdateChip` moves from beside the brand to the status zone: the place zone holds only where you are.

### 2. The context switcher (`features/clusters/ClusterSwitcher.tsx`, slot `shell.context`)

**Trigger** — a real `button`, `block-size: var(--as-control-h-xs)`, `min-inline-size: 11rem`,
`max-inline-size: 26rem`, `padding-inline: var(--mantine-spacing-xs)`, `border: var(--as-border-w) solid
var(--as-border)`, `border-radius: var(--mantine-radius-sm)`, background transparent, one line, `gap:
var(--mantine-spacing-xs)`:

- In a cluster: `[env swatch 0.625rem] [name] [env name] [· N nodes] [health icon + word] [IconSelector]`.
  Name: `--mantine-font-size-sm`, `--as-font-weight-strong`, `--as-text`, truncates with an ellipsis, never
  below 6 ch. Environment name: `xs`, dimmed, `max-inline-size: 10ch`, truncates first. Node count: `xs`,
  dimmed, tabular, "1 node" / "3 nodes", never truncates. Health: `xs`, icon (1 em) and word from `HEALTH`
  ("Healthy", "Degraded", "Critical", "Not yet contacted"), `--as-warning` / `--as-danger` for a fault only,
  never truncates. Without an environment the swatch and its name are absent.
- On an estate page: `[IconLayoutList] "All clusters" [IconSelector]`, name style.
- At 200 % zoom: environment name and node count are not drawn; name, health icon and selector stay.
- Accessible name: "Cluster prod-eu, Production, 3 nodes, Healthy. Switch cluster" / "All clusters. Switch
  cluster". `aria-expanded` as today. `title` only when the name is truncated (`useTruncated`).
- Hover `--as-surface-raised` and `--as-border-strong`; open: `--as-surface-raised`; press `scale(0.98)`
  over `--as-duration-fast` `--as-ease-out`; focus ring `--as-focus-ring`/`--as-focus-offset`.

**Trigger states:**

| State | Shows |
| --- | --- |
| Loading (list pending) | The same box (`min-inline-size: 11rem`) with `LoadingState variant="inline" label="Loading clusters"`, which fades in after 150 ms. The box's track is fixed by the grid, so the arrival of the name moves nothing. |
| Loaded | As above. |
| List failed, in a cluster | The name from the cluster's own detail (`useCluster`), health replaced by `IconHelpCircle` "Health unknown"; the menu explains. |
| List failed, estate | "All clusters" with `IconAlertTriangle` in `--as-warning`; the menu explains. |
| Current cluster not in the list (deleted, or no longer readable) | Name from the route's title part if known, else "Unknown cluster", dimmed, with `IconHelpCircle`. The page itself shows its `RouteError`. |

**Menu** — `Combobox.Dropdown`, `position="bottom-start"`, `offset={4}`, `min-inline-size: 20rem`,
`max-inline-size: 28rem`, `max-block-size: 26rem`, one scroll box (`overflow-y: auto`); the theme's dropdown
transition (grow from the trigger, `motion.base` in, 100 ms out, zero under reduced motion). Top to bottom:

1. `Combobox.Search`, sticky, placeholder "Search clusters", label "Search clusters". Matches name, environment
   and health word.
2. "All clusters" option (`IconLayoutList`, strong), only while the search is empty; description line dimmed
   "The estate's Dashboard". Chosen: navigate to `/`.
3. One `Combobox.Group` per environment in `sortOrder`, then "No environment"; the group label is the eyebrow
   style (xs, `--as-font-weight-medium`, `--as-tracking-label`, uppercase, dimmed) with the swatch. Each option is
   two lines: name (sm, strong, truncates) with `IconCheck` when it is the current cluster and the node count at the
   inline end; then health icon + word (tone only for a fault). Current option `aria-selected`.
4. `Combobox.Empty`: "No clusters are registered yet." / "No cluster matches "<query>"." /
   "Clusters could not be loaded. <cause>" followed by a "Try again" option.
5. "Register cluster" (`IconPlus`), sticky at the foot, with a hairline above. Without `cluster:write` it is
   listed disabled with the reason on its second line: "Needs the cluster:write permission". While grants load it is
   enabled.

- A cluster the user cannot read is never listed: the list comes from `GET /api/v1/clusters`, which the server
  filters on `cluster:read`. The menu adds no client-side guess.
- Choosing: inside a cluster, the same view on the chosen cluster (`sameViewOn`); from the estate, the
  `lastPlace` of that cluster when there is one, else its first view.
- Prefetch: pointer-enter on an option and the keyboard cursor reaching it prefetch that cluster's detail
  (`clusterOptions(id)` through `queryClient.prefetchQuery`), so entering it paints at once (section 4).
- Keyboard: Enter, Space or ArrowDown on the trigger open the menu with focus in the search; ArrowUp/Down move the
  cursor (a ring, `--as-focus-ring`, inset); Enter chooses; Escape or Tab close and return focus to the trigger; a
  click outside leaves focus where it went. Typing narrows and the cursor goes to the first match.

### 3. The sidebar (`AppShell.Navbar`, 264 px / 64 px rail)

- Holds, top to bottom: the `shell.navbar` contributions (plugins only; none built in), then `ClusterViewNav` or
  `EstateNav`, then a footer row. Nothing else.
- **Heading edge.** Two new tokens in `theme.css`, beside the other `--as-nav-*`:
  `--as-nav-icon-w: 1.125rem` (the icon track, which `NavItem.module.css` `.leading` uses instead of its
  literal) and `--as-nav-heading-inset` (default `var(--as-nav-pad-inline)`). The navbar (`.navbar` in
  `RootLayout.module.css`) sets `--as-nav-heading-inset: calc(var(--as-nav-pad-inline) + var(--as-nav-icon-w) +
  var(--mantine-spacing-sm))`. `NavGroup`'s heading uses `padding-inline: var(--as-nav-heading-inset)
  var(--as-nav-pad-inline)` and is a plain `span` (not a Mantine `Text`), so the padding is not lost to the
  component's own reset. Result: in the sidebar the heading's text starts on the row labels' edge; in a section list
  (no icons) on the labels' edge too. The implementer confirms in the browser test why the padding is lost today
  before relying on the plain `span`.
- **Footer row.** `NavToggle` becomes a full-width row on the `NavItem` geometry (`--as-nav-row-h`,
  `--as-nav-pad-*`, icon in the icon track, label "Collapse sidebar" / "Expand sidebar", trailing `Kbd` "⌘B" /
  "Ctrl B" in dimmed xs), with `border-block-start: var(--as-border-w) solid var(--as-border)` and
  `padding-block-start: var(--mantine-spacing-xs)`. It keeps `aria-expanded`, `aria-controls` and the forced
  `aria-disabled` with "Sidebar stays collapsed in a narrow window". On the rail: icon only, centred, label as
  `aria-label` and a right-side tooltip, like every rail row.
- **Rail:** unchanged rows; a heading draws its rule in the same box. No monogram (the place is in the header).
- **Stability:** moving between views re-renders neither the header nor the sidebar's list; the sidebar's own scroll
  position is kept; the open row's accent bar moves without a transition.

### 4. Entering a cluster (`ClusterLayout`, `ClusterHeader`)

- `features/clusters/api.ts` exports `clusterOptions(clusterId)` (the query options `useCluster` already
  uses). `ClusterHeader` reads it with `useSuspenseQuery`.
- `ClusterLayout` wraps the `cluster.header` contributions and the `Outlet` in one `Suspense` whose fallback
  is `LoadingState label="Loading the cluster" blockSize="100%"` filling the main column (fades in after 150 ms,
  so a cached or quick load shows nothing). The breadcrumb, the notices and the view therefore appear in one commit.
  A failed cluster read throws to the route's `RouteError` (section 8), which reads it as a 403, 404 or outage.
- `ClusterHeader` renders, each as a full-width `Notice` row with `--mantine-spacing-sm` between them, and
  nothing at all when the cluster is healthy and its features are current:
  - health `DEGRADED`: `Notice tone="warning" title="This cluster is degraded"`, body the notes joined by "; ",
    action link "Open Topology" (or "Open the connection settings" when a credential was refused);
  - split-brain `CRITICAL`: `Notice tone="danger" title="Two nodes are live in one pair"`, same body and action;
  - stale features: the existing "This cluster's features are from its last check" notice.
- `ClusterLayout.module.css` loses `.context > [data-context-line]`; every contribution takes its own row.
- A health change after the page has painted inserts or removes a notice. That is a change of state the operator
  must see; it is announced by the `Notice` (alert for danger, status otherwise).

### 5. The freshness mark (`kernel/shell/FreshnessMark.tsx`, replaces `FreshnessBar`)

`[dot][word] [pause]` in the status zone, `gap: var(--mantine-spacing-xs)`.

| State | Dot (0.5 rem) | Word | Tooltip (first line, then "Last update at <absolute> (<elapsed> ago)") |
| --- | --- | --- | --- |
| live | filled `--as-live` | "Live" | "Updates arrive over the live stream." |
| polling | ring `--as-stale` | "Polling" | "Refreshed on an interval; no live stream on this page." |
| reconnecting | filled `--as-offline`, pulse (opacity 1 to 0.3, `--as-duration-slow` × 6, alternate) | "Reconnecting" | "Reconnecting to the live stream." |
| offline | filled `--as-offline` | "Offline" | "<Product> cannot reach the server." or "Every request on this page is failing.", then "Showing data from <absolute>." (no second line) |
| paused | ring `--as-stale` | "Paused" | "Auto-refresh is paused." + " New data is available." when pending |

- The dot and word are one `span` with `tabIndex={0}` and `aria-describedby` pointing at the tooltip, Mantine
  `Tooltip` with `events={{ hover: true, focus: true, touch: false }}`, `position="bottom-end"`, in the header's
  `Tooltip.Group`. Its accessible text is "Data <word>". With no observed query the second line reads "Nothing on
  this page has loaded yet."
- The word sits in the existing reserved grid cell (the widest of Live, Polling, Offline, Paused), so the controls
  beside it hold still. The word is `xs`; dimmed for live, polling and paused; `--as-warning` for reconnecting and
  offline (redundant with the word).
- The elapsed part is computed only while the tooltip is open (one tick per second then); the header never ticks.
- The pause `ActionIcon` is unchanged (`aria-pressed`, pressed fill `--as-selected` and `--as-accent` edge,
  "Pause auto-refresh" / "Resume auto-refresh").
- The mark no longer owns a live region; the banner host does (section 6).

### 6. The freshness banner (`kernel/shell/FreshnessBanner.tsx`)

Rendered first inside `AppShell.Main`, above `BreakGlassBanner`, edge to edge of the main column
(`margin-inline: calc(var(--mantine-spacing-lg) * -1)`, `margin-block-start: calc(var(--mantine-spacing-lg) *
-1)`, `margin-block-end: var(--mantine-spacing-md)`). It scrolls with the page (not sticky, so it never covers a
table's sticky header); the mark in the header keeps stating the state.

| State (shown when) | Surface | Icon | Text (sm) | Action (`Button size="xs" variant="default"`) |
| --- | --- | --- | --- | --- |
| Offline (at once) | `--as-tone-warning-bg`, start edge `--as-border-w-strong` `--as-warning` | `IconCloudOff` | "**Offline.** Showing data from 14:02:11. Rahdar cannot reach the server and keeps trying." | "Retry now" |
| Reconnecting (after 3 s continuously) | same | `IconRefresh` | "**Reconnecting to the live stream.** The data on this page was last updated at 14:02:11." | "Retry now" |
| Paused (at once) | `--as-surface-raised`, start edge `--as-accent` | `IconPlayerPause` | "**Paused.** Showing data from 14:02:11. Auto-refresh is off until you resume." / pending: "**Paused. New data is available.** Showing data from 14:02:11." | "Resume" |

- Layout: `display: flex; align-items: center; gap: var(--mantine-spacing-sm); padding-block:
  var(--mantine-spacing-xs); padding-inline: var(--mantine-spacing-lg); border-block-end: var(--as-border-w) solid
  var(--as-border)`; the action at the inline end (`margin-inline-start: auto`). The time is `absoluteLabel` in the
  display zone; with no update yet the sentence drops its time clause.
- Precedence when two hold: Paused over Offline over Reconnecting (Paused is the operator's own choice, and Resume
  then shows the truth).
- "Retry now": calls `refreshActiveQueries(qc)` and `reconnectStreamsNow()` (new in `kernel/stream`: every
  mounted stream clears its backoff timer and connects at once). The button is `loading` until the refetch settles
  and cannot be pressed again meanwhile. "Resume": `setPollingPaused(false)` (the existing resume refetch runs).
  After either, focus moves to the mark (`preventScroll`), since the banner may leave.
- **Grace:** reconnecting must hold for 3000 ms before the banner shows; a return to live inside it shows nothing.
  The stream's first `connecting` after a page load counts as reconnecting only after the grace too, so a normal
  load never shows it.
- **What Offline means:** "Offline" means the server does not answer: a request got no response, a proxy answered for it (a 502, 503 or
  504 with no problem type, or a body that is not JSON), the live stream gave up, or every request on the page is
  failing. One view's own failure while the rest of the page is current is not Offline: it stays in that view's
  ErrorState, and the mark's tooltip adds that part of the page could not load. So the banner is
  never a shift on a page that loads normally, and never claims the server is down when it answered.
- **Time:** the banner shows a clock (`clockLabel`, the date only when it is another day); the full time with its
  offset is in the mark's tooltip.
- **Announcement:** one visually hidden `role="status"` (`aria-live="polite"`), always mounted in the banner
  host. On every transition it receives one sentence: the banner's bold lead ("Offline.", "Reconnecting to the live
  stream.", "Paused.", "Paused. New data is available.") or, on recovery, "Data live again." / "Data updating on an
  interval." The visible banner is not a live region, so nothing is said twice and nothing ticks.
- **Motion:** the host is a one-row grid, `grid-template-rows: 0fr` closed and `1fr` open, the content in
  `overflow: hidden; min-block-size: 0`, with `opacity` 0 to 1. Enter: `grid-template-rows` and `opacity` over
  `--as-duration-base` `--as-ease-out`. Exit: over `--as-duration-fast` `--as-ease-out`, keeping the last
  copy until the transition ends. Reduced motion zeroes both durations, so it appears and leaves at once. No slide,
  no bounce.

### 7. The command palette (`kernel/shell/CommandPalette.tsx`, `kernel/shell/paletteRank.ts`)

**Groups with an empty query**, in this order (a group with no rows is not shown):

1. "Recent": up to 5 of the level's recents (this cluster's inside a cluster; the estate's on an estate page).
   Description: the kind ("View · Messaging", "In Subscriptions", "Estate · Activity").
2. The level's views under the sidebar's own headings: inside a cluster `navGroups(features, ledger)`
   (Observe, Messaging, Resources, Configuration, Activity); on an estate page the estate's headings (Overview,
   Messaging, Activity, Plugins, Administration).
3. "Estate": inside a cluster only, every estate entry flattened.
4. "Clusters" (the clusters feature's palette source).
5. The features' own groups (subscriptions and live searches), as they report them.
6. "Console": pause or resume, colour scheme, table density, "Open the design system".

**Rows:**

- A view row: `leftSection` its nav icon (`ICON.md`, stroke 1.5); `rightSection` its shortcut as two flat
  `Kbd size="xs"` ("g" "t") while single-key shortcuts are on, nothing otherwise.
- No permission: `disabled`, description "Needs the <permission> permission on this cluster" (estate: "Needs the
  <permission> permission"), no shortcut. While grants load it is enabled.
- **Hidden feature** (query of 2 characters or more only): placed in the group of its sidebar heading, `label`
  the feature's label at `--as-text-dimmed`, `rightSection` `<StatusBadge tone="neutral">Not on this
  cluster</StatusBadge>` ("Not on this kind of cluster" for `NOT_APPLICABLE`), `description` the ledger's reason,
  `keywords` the feature id. Enter or click opens `supportedFeaturesLink(clusterId, feature)`. It is not
  `disabled`: choosing it is how the operator learns why.

**Ranking (`rankPalette(query, groups, sourced)`, a pure function):**

- Empty query: groups returned in the order above, unfiltered.
- Otherwise every row gets a score from its label (case-insensitive): 0 equals the query; 1 starts with it; 2 a word
  in it starts with it; 3 contains it; 4 the description or keywords contain it; 5 a row a feature's source returned
  for this query (`sourced` ids: the server already matched it); rows matching none are dropped. Hidden rows are
  scored by exactly the same rules.
- Within a group rows sort by score, then their original order. Groups sort by their best score, then their
  original order. Console stays last whatever its score.
- `limit` stays unset; `maxHeight={480}` and `scrollable` as today.

**Copy:** placeholder "Jump to a view, cluster or subscription…"; label "Search views, clusters and subscriptions";
nothing found with 1 character "Type one more character to search subscriptions and features."; otherwise "Nothing
matches "<query>". Subscriptions are searched by name; live resources are offered as searches."
**Motion:** `transitionProps={{ duration: 0 }}` (opened all day from the keyboard).

**Recents (`recents.ts`):** `readRecents(scope)` / `recordRecent(scope, recent)` where `scope` is a cluster id
or `'estate'` (key `as:recents:estate`). `RootLayout` records an estate page when `useEstateView()` names an
item (label the page, kind `Estate · <group>`), as it records a cluster view today.

### 8. Shortcuts help (`kernel/keyboard/ShortcutsHelp.tsx`)

The popover stays (anchored to the keyboard button, `?`, no animation, `trapFocus`, `returnFocus`, width
`min(30rem, 100vw - 2 × md)`). Content, top to bottom: the "Single-key shortcuts" switch; "Everywhere" (⌘K, ⌘B,
`g e`, `?`, `/`); inside a cluster "This cluster · <group>" per sidebar heading with only the views the cluster
has, and below them one dimmed line "<n> views are not on this cluster. Supported features says why." linking to
the cluster's Supported features; then "Estate pages" with the estate's letters. On an estate page: "Everywhere",
"Estate pages", then "In a cluster · <group>" with every cluster view's letter. Rows are a two-column grid (what,
keys at the inline end). A `g` key for a hidden view keeps today's `notify.unavailable` with "See why".

### 9. Error, not-found and unavailable pages

One layout: `Page` → `PageHeader` (breadcrumb from the shell's trail, title, description) → one `EmptyState`
or `ErrorState`, whose first action is a filled `Button size="xs"` and any second one `variant="default"`.

| Page | Title | Description | Body | Primary / secondary |
| --- | --- | --- | --- | --- |
| `RouteNotFound` | "Page not found" | "Nothing in <product> is at <code>/the/path</code>." (`Code`, the address as typed) | `EmptyState` "Check the address" / "A cluster's pages open from that cluster: choose it in the switcher in the header, or start from the estate." | "Go to the estate" (`/`) |
| `RouteError`, API error | "This view failed to load" | "The rest of the console still works." | `ErrorState` (cause, next step, request id) | "Retry" (when it can help) / "Go to the estate" |
| `RouteError`, defect | same | same | `EmptyState` "The view stopped unexpectedly" / "<message>. Try again; if it happens again, send this message to an administrator." | "Try again" / "Go to the estate" |
| `FeatureUnavailable` | the feature's label | none | unchanged: reason, remedy | "Open Supported features" (filled) |
| `PluginUnavailable` | the heading it computes today | its detail | `EmptyState` with the same words | administrators: "Open Plugins"; others: "Go to the estate" |

Focus on arrival: the h1 (`tabIndex={-1}`, `preventScroll`), as `FeatureUnavailable` does today.

### 10. The public screens (`kernel/auth/PublicLayout.tsx`)

```tsx
export function PublicLayout(props: Readonly<{
  /** The screen's h1: "Sign in", "Two-step verification", "Change your password", "Set up two-step verification". */
  title: string;
  /** One sentence under the title. */
  description?: ReactNode;
  /** "Step 2 of 2" on the second factor; absent elsewhere. */
  step?: { current: number; total: number };
  /** narrow (sign-in, second factor, password): min(100%, 24rem); wide (enrolment): min(100%, 36rem). */
  width?: 'narrow' | 'wide';
  /** Below the card, centred, dimmed xs: "Sign out" on enrolment, "Back to your account" on a voluntary password change. */
  footer?: ReactNode;
  children: ReactNode;
}>): JSX.Element;
```

- `<main>` grid, `justify-items: center; align-content: start; min-block-size: 100dvh; padding-block-start:
  max(var(--mantine-spacing-xl), 12dvh); padding-inline: var(--mantine-spacing-lg)`, page background. The card is
  anchored at the top, so if it grows it grows downward only.
- Card: `Paper withBorder radius="md" p="xl"`. Inside, top to bottom: the brand row (32 px mark, product name from
  `branding.ts`, `--mantine-font-size-md`, strong; `margin-block-end: var(--mantine-spacing-lg)`); `PageHeader`
  with `title`, `meta` the step line ("Step 2 of 2", dimmed xs) and `description`; then `children` in a
  `Stack gap="md"`.
- **Height:** the card holds the tallest height it has had while the screen is open as its `min-block-size`
  (measured with a `ResizeObserver`, never shrinking), so going from the password to the second factor and back
  never makes it jump. The submit button stays where it was.
- **Notices** (all `Notice`, placed between the header and the form):
  - session ended: `tone="info"` "You were signed out" / "Your session ended after a period of inactivity,
    reached its maximum length, or was ended from another device or by an administrator. Sign in again to
    continue.";
  - wrong credentials: `tone="danger"` "Sign-in failed" / "Invalid username or password. Check both and try
    again." (the same words for a wrong password, a locked account and an unknown provider);
  - throttled (429): `tone="warning"` "Too many attempts" / "Wait a minute, then try again.";
  - back from the second factor (`restart`): `tone="danger"` when it failed, `neutral` otherwise, title
    "Sign in again", body `restart.message`;
  - no method configured: `tone="warning"` "No way to sign in is configured" / "An administrator needs to enable
    local sign-in or configure an identity provider.";
  - providers failed to load: the existing inline `ErrorState`.
  - In `SecondFactorForm` a refused code: `tone="danger"` "Code not accepted" / `attempt.failure`. The step-up
    dialog gets the same.
- `LoginView.module.css` `.notice`, `.failure`, `.title`, `.screen`, `.card`;
  `SecondFactorForm.module.css` `.failure`; `Identity.module.css` `.screen`, `.card`, `.wide` (and
  `.failure` if nothing else uses it) are removed.
- Safety model unchanged: a code is submitted only by Enter or the button; trust-device is offered only when
  `trustDeviceDays > 0` (never on a step-up); failures never say which credential was wrong. Focus: the username
  field on first load, the password field when back from step 2, the code field (or the passkey button) on step 2,
  always with `preventScroll`.

## Component and slot contracts

```ts
// kernel/slots.ts
/** In the header's place zone, after the brand: where the operator is and the way to another place. Rahdar's own: a plugin's contribution is refused. */
'shell.context': object;
/** In the sidebar, above the level's views: a plugin's own panel. Nothing of Rahdar's is contributed here. */
'shell.navbar': { collapsed: boolean };
/** Above every view of a cluster: notices that need a row of their own. Renders nothing when there is nothing to say. Each contribution takes a full row. */
'cluster.header': { clusterId: string };
```

- `kernel/plugins/validate.ts` `checkSlots`: a plugin contribution to `shell.context` refuses the plugin's
  screens with "it contributes to shell.context, and the place in the header is <product>'s own" (the same path as
  `*.link`).
- `ClusterSwitcher(): JSX.Element` (no props; reads the route).
- `FreshnessMark(): JSX.Element`; `FreshnessBanner(): JSX.Element`; both read one hook,
  `useFreshnessState(): { state: FreshnessState; updatedAt: Date | null; pending: boolean; observed: number }`,
  which holds today's `freshnessState` derivation; the banner applies the 3 s grace on top.
- `reconnectStreamsNow(): void` in `kernel/stream/sse.ts` (a module-level signal each stream hook subscribes to).
- `rankPalette(query: string, groups: SpotlightActionGroupData[], sourced: ReadonlySet<string>):
  SpotlightActionGroupData[]` in `kernel/shell/paletteRank.ts`.
- `readRecents(scope: string)`, `recordRecent(scope: string, recent: Recent)` (`'estate'` or a cluster id).
- `clusterOptions(clusterId: string)` in `features/clusters/api.ts`.
- `PublicLayout` as above.

## States of each part (light and dark)

| Part | Loading | Empty | Error | Unavailable | No permission |
| --- | --- | --- | --- | --- | --- |
| Context switcher | box held, inline loader after 150 ms | "All clusters"; menu "No clusters are registered yet." | trigger warns; menu cause + "Try again" | current cluster gone: "Unknown cluster" | unreadable clusters not listed; Register disabled with reason |
| Sidebar | rows render from the manifest (no loader) | estate: headings with no entry hidden | n/a | hidden views not listed | listed, disabled, reason on focus and hover |
| Cluster entry | one `LoadingState` for the column | no notice | `RouteError` | `FeatureUnavailable` | `RouteError` reading the 403 |
| Freshness mark | "Polling" ring until the first answer | "Nothing on this page has loaded yet." | "Offline" | estate page with no stream: "Polling" | n/a (a 403 or 404 is not offline) |
| Freshness banner | never | never | Offline / Reconnecting | n/a | n/a |
| Palette | subscription search shows "Searching…" description as today | Recent + views + Console | a source's failure: its group says so | hidden features tagged inline | disabled with reason |
| Shortcuts help | n/a | switch off: only ⌘ shortcuts | n/a | "<n> views are not on this cluster" | n/a |
| Public screens | providers loading: the form is offered | no method: warning notice | providers failed: inline `ErrorState`; failures as notices | n/a | n/a |

Every part uses semantic tokens only, so dark and light differ only by the token values; both are captured.

## Decisions and rejected alternatives

1. **The place in the header, through `shell.context`.** Rejected: keeping the switcher in the sidebar (the user
   chose to restructure; the place repeated three times); renaming `shell.navbar` (breaks plugins); letting
   plugins contribute to `shell.context` (the header's statement of where you are must be Rahdar's).
2. **One paint on entering a cluster, by `Suspense` in `ClusterLayout`.** Rejected: reserving a notice's height
   (most clusters are healthy, so a reserved row is a permanent gap); notices below the page header (the content
   below still moves); a route loader (the kernel cannot name a feature's query). The cost, a view's queries starting
   one request later on entry, is removed in the common path by the switcher's prefetch.
3. **A custom Spotlight `filter` with hidden rows in their sidebar group.** Rejected: a trailing "Not on this
   cluster" group (found last); one flat list with tags (loses the sidebar's grouping).
4. **Freshness mark plus banner.** Rejected: a popover behind a chip (as quiet when stale as when live); a sticky
   banner (covers sticky table headers; the header mark already stays visible); an elapsed counter in the header
   (ticks while nothing needs attention).
5. **Heading on the labels' edge through a cascading token.** Rejected: a `NavGroup` prop per caller (every
   caller would have to know its rows' icons).
6. **A top-anchored public card that never shrinks.** Rejected: a centred card (it moves up when the second step
   is taller) and a fixed height (wrong for enrolment and for a provider list).

## Risks / Trade-offs

- [Operators look for the switcher in the sidebar] → ADR-0270 records it; the trigger is the first control after
  the brand on every page and the palette's Clusters group still works.
- [`Suspense` waterfall on a cold entry] → prefetch on option intent; the cluster detail is a database read;
  `LoadingState` shows only after 150 ms.
- [A plugin relied on `data-context-line`] → its content now takes a full row; called out as breaking in the
  commit and the proposal.
- [The SDK's export check treats `SlotProps` growth as a contract change] → then `Contract.VERSION` 21 → 22
  with `!`; a parallel change taking 22 is renumbered by whichever merges second.
- [The banner pushes the page down on a state change] → intended: that is the signal; never on a normal first load;
  it leaves as soon as the state recovers.
- [Spotlight's own keyboard skips disabled rows] → the reason is visible text on the row's description, readable
  without focusing it, and the same view's sidebar row carries it on focus.

## Migration Plan

Web only, shipped in one PR on the nightly image. No data migration. Rollback is a revert of the PR.

## Capture matrix

Every state below, light and dark, at 1920, 1440 and 1280 px, plus 1280 px at 200 % zoom; each with axe clean, no
page overflow, and CLS ≤ 0.01 from navigation start. Sweep scenes live in `web/scripts/sweep/shell.ts`.

| Area | States |
| --- | --- |
| Header, estate | Dashboard: switcher "All clusters"; switcher menu open (two environments, one degraded, one critical cluster); menu search with no match; menu with clusters failing; menu as a reader without `cluster:write` (Register disabled) |
| Header, cluster | Topology of a healthy cluster; of a degraded cluster (warning notice row); of a split-brain pair (danger notice row); stale features notice; a long cluster and environment name (truncation); switcher loading (clusters request held) |
| Entering a cluster | From the estate through the switcher (cold, then prefetched): one paint, CLS ≤ 0.01 |
| Sidebar | Cluster sidebar expanded and on the rail; estate sidebar expanded and on the rail; forced rail at 200 % zoom; footer toggle focused; a long plugin list scrolled with a sticky heading |
| Section list | Cluster Settings with Supported features open: heading and labels on one edge |
| Freshness | mark Live, Polling, Reconnecting (inside the grace: no banner), Offline, Paused, Paused with new data; tooltip open by focus; banner Offline, Reconnecting (after 3 s), Paused, Paused with new data; "Retry now" busy; banner above break-glass |
| Palette | empty query in a cluster; empty query on the estate (estate recents); query matching a view and a hidden feature (hidden row ranked inside its group); query matching only a hidden feature; a view without permission; nothing found (1 and 3 characters) |
| Shortcuts help | in a cluster with hidden views; on the estate; single-key shortcuts off |
| Pages | not found; route error (API 500); route error (defect); feature unavailable (not available, and not applicable); plugin unavailable (admin, and reader) |
| Public | sign-in; sign-in with session ended; wrong credentials; 429; no method configured; providers failed; second factor (TOTP) with "Step 2 of 2"; recovery code; refused code; back to the password with a restart notice; change password forced; change password voluntary; enrol second factor |

Flows driven in the browser: sign-in with TOTP, then with a recovery code; estate → cluster → another cluster
through the switcher, landing on the last place; a palette query matching a real view and a hidden feature; `g`
plus a letter, including a hidden view's; `?`; a hidden view's address; a not-found address; a route error; pause
and resume from the mark and from the banner; the stream stopped (Reconnecting after 3 s, then Offline) and
"Retry now"; ten view switches and ten section switches with `scrollY` unchanged and no loader shown.
