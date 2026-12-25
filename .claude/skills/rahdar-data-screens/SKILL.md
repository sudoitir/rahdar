---
name: rahdar-data-screens
description: >
  Use when building or changing a Rahdar table, list, side pane, message browser, search, count, date or any
  screen that shows broker data. Gives the shared part or helper for each job, column settings, how unknown and
  incomplete data travels from the driver to the cell, number and time formats, long names, live and paused
  lists, and how to keep a page from moving while it loads.
---

# Screens made of broker data

Most fixes on these screens were one of four: a page that moved while loading, a name or figure that was cut, an unknown
shown as 0, and a short list that looked complete. Paths are under `web/src/`.

## Before you write it

| Job | It exists |
| --- | --- |
| Frame of a page | `Page`, `PageHeader`, `Section`, `Toolbar` (`ui/`; contracts in `docs/design-system.md`) |
| Table | `DataTable` (`ui/table/`), with `variant="static"` for a small read-only set; a few rows with an action each: `Rows`, `Row` (`ui/ListRows.tsx`) |
| Figures in a row; what needs attention; recent activity | `FigureBand`, `AttentionList`, `ActivityList` (`ui/overview/`) |
| Backlog figure with its accuracy and reason | `BacklogCell`, `backlogWords` (`ui/backlog.ts`) |
| Link to a resource another feature owns | `ResourceLink` (`kernel/actions/`); plain text when that feature is off |
| A resource's row menu | `ResourceActions` in an `ActionHost` |
| Name from an id, address of a cluster page | `nameOf`, `subscriptionLabel` (`kernel/api/resourceId.ts`), `clusterHref` (`kernel/routing/href.ts`) |
| Result per node | `NodeOutcomeSummary` |
| Toast; error text; server errors onto fields | `notify`; `readError`; `serverFieldErrors`, `focusFirstInvalid` (`ui/formErrors.ts`) |
| Undo instead of a question, for what can be undone | `notify.undoable` |
| The page's time | `TimeControl`, `useTimeWindow` (`kernel/time/`); the route's search extends `TimeWindow` |
| A filter, sort, time and columns under a name | saved views (`kernel/views/`); on pages with a `DataTable` they come with it |
| Something of a person's that follows them to another browser | `kernel/preferences/` |
| Something kept for its owner, a team or everyone | `Sharing` in the backend's `kernel/views`, as saved views and boards do |
| Link from data (runbook, documentation) | `safeHref` |
| Focus after a dialog opened from a row | `focusBack` (`kernel/actions/`) |
| Tiles and states in a diagram | `ui/graph/` |

## Unknown and incomplete

- **Trace a new figure through six places and test null in each:** driver (not reported), storage (no row, not 0), API
  (nullable), sort (unknown is last, not equal to 0), cell ("Unavailable" with a reason), chart (a gap). The screen was
  often right while storage or the sort said 0. Traps to search for: `?? 0`, `|| 0`, `orElse(0)`, `COALESCE(…, 0)`.
- **A list says how complete it is.** A list needed whole uses `requestAll`; a paged one, `useResource` with a `Pager`.
  What the broker hid or a silent node withheld arrives as `gaps` and is shown by `ListGapNotice`; the empty state then
  says "may". People delete a topic because "no group reads it".
- **Filter and sort on the server.** Over one loaded page they give a wrong answer that looks right.
- **A default sort must be a key the server knows.** An unknown one is ignored in silence: the list promised the largest
  backlog first and came in broker order. Test the first row through the API.
- **A message search states its scope**: "3 matches in 1.2 million records read, 02:00 to 03:10, partitions 0 to 11". With
  no match, say how far it looked and offer to look further. Records that do not match do not use up the limit.
- **One failed part does not empty the page.** Keep the last values, mark that card or row with the time it was read, and
  leave the rest usable. During an incident some node is always failing to answer. So test for missing data before
  `isError`: a page that returns its error state on `isError` alone blanks what it had when one refresh fails.

## Columns

Name `kind` and `priority`; widths follow (`KIND_PRESETS` in `ui/table/columns.ts`).

- `identifier` shortens in its middle. `badge: true` when the cell draws a `StatusBadge`. `short` when the header is wider
  than its figures. `sortKey` only if the endpoint sorts by it.
- `accessor` is what is copied, found and measured: return "Unavailable" for an unknown figure, not null.
- The first data column and the one naming the cluster or node are `essential`.
- Leave out a column that is empty or the same on every row for this system.
- Loading, empty and full show the same columns.

## Long names

The name shrinks in its middle (`MiddleTruncate` outside a table). The place beside it, every figure, state, unit and
button label is drawn whole: wrap it or drop a `low` column, never clip. Try a row with a 200-character name, two names
that differ only at the end, a seven-digit count and "Clears in 3 h 20 min", at 1280 px with a pane open and at 200% zoom.

## Numbers and times

| Value | Helper |
| --- | --- |
| Count | `formatNumber` (388,988) |
| Measured value; share (0 to 1) | `formatTenths`; `formatPercent` |
| Axis or edge only | `formatCompact` (1.1M) |
| Rate in a row; sign of an inexact figure | `rate`; `signOf` with `signed` (`kernel/lanes/readings.ts`) |
| Time in a table or detail; in a sentence | `absoluteLabel` (with its offset); `clockLabel` |
| Relative time | `When`, `Ago`, `whenWords` |
| Time on a chart | `formatInZone` (`kernel/metrics/axis.ts`) |
| Server text with an ISO time in it | `timesInWords` |

- No `toLocaleString` and no bare `{count}`. One column has one unit and one precision.
- A component that shows an absolute time calls `useDisplayZone()`, or it does not repaint when the zone changes.
- "Now" beside a server time is `serverNow()` or `useServerNow()`, not `Date.now()`.
- A duration reads "30s" everywhere, not PT30S.
- A time field shows its zone. People paste what a log or a colleague gave them ("03:12", an ISO time, an epoch); today's
  fields are date pickers and take none of these, so a new one is a chance to do better.

## A page that does not move

Whatever arrives after first paint has its room reserved, or comes with what it belongs to. The budget is a layout shift
of 0.01, on a slow read and at 200% zoom too.

- Reads that decide the order, the first lines or an open pane: `useDrawnOnce`, with one loading state for the page.
- Title, tabs, filters and column headers never wait. A slow secondary read never holds back the primary one.
- A note about a table is drawn with the table. An error takes the height of the loading frame it replaces.
- Before the first answer a pager shows what is known ("Page 1") in its final width.
- An indicator that appears in a bar takes free space, not its neighbour's.
- An action whose permission is still loading holds its place.

## A list with a pane

`Split` with `DetailHead` reads rows one after another beside their list. A `Drawer` is a detour, such as a history or a
long form. A page is what people send each other.

- The open row is an id in the address, not a copied object. If it is not on this page of the list, fetch it alone; if it
  is gone, say so.
- While the pane's menu or dialog is open, its target is frozen: a refresh must not change what the action hits
  (`held` in `features/resources/SubscriptionsView.tsx`).
- A pane the page opened itself is `offered` and gives way in a narrow window. Closing it is remembered (`pane=closed`).
- The pane takes 20 to 25rem, so the toolbar wraps in what is left. Use container queries (`@container page`), because
  the sidebar and the pane take room the window width does not show.
- Closing returns focus, scroll, filter and selection as they were: `onClose` calls `focusList` and clears the address, and
  `Split` calls it on Escape. Give `DataTable` an `onFollow` too, so moving from row to row reads one after another.
- Facts in a pane are one column (`DescriptionList aligned`): two do not fit 20rem. A column that says how a row ended stays
  when the pane narrows the list.

## Live data

- A feature gets change signals through `streamTopics` in `feature.ts` and invalidates its keys; `refetchInterval` is the
  fallback. An `EventSource` or timer of your own ignores Pause.
- Kept data must not cross to another cluster or subject: the old facts would stand under the new name.
- A live list stops moving when the reader selects, scrolls back or opens a row, and says what came since: "Paused, 412
  new". Skipped records are counted, not hidden.

## Messages

- A read has a start (newest, a time, an offset, the beginning) and an end. For a stuck consumer the useful start is where
  its group stopped.
- A record that cannot be decoded shows its raw bytes (`features/messages/HexDump.tsx`) and why.
- Bodies and masked values stay out of titles, `aria-*`, addresses and logs.

## Look at all four systems

A shared screen is looked at on Artemis, Kafka, RabbitMQ and ActiveMQ Classic before it is done, because most of its bugs
appeared on the system nobody had open. Check the noun ("group", "member", "virtual host"), a column that is blank on
every row, an action the kind cannot do, a rate it does not report, and a resource filed under one node because the system
answers as one. For words and capabilities per system see `rahdar-broker-system`.
