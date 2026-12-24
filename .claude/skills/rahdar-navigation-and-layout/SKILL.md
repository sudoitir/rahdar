---
name: rahdar-navigation-and-layout
description: >
  Use when adding or changing navigation in Rahdar's web UI: a sidebar row, a group heading,
  a list of a page's sections (Settings, Administration, Configuration), the application shell, the
  estate sidebar on pages outside a cluster, or when a section change makes the page jump, scroll to
  the top, blink or show a spinner. Gives the one component to use, the geometry tokens, the scroll
  and focus rules, and the grep traps that found each bug before.
---

# Rahdar navigation and layout

## The parts (use these, add no CSS of your own)

| Need | Use | Where |
| --- | --- | --- |
| A row in the sidebar or a section list | `NavItem` | `web/src/kernel/shell/NavItem.tsx` |
| A heading over rows | `NavGroup` | `NavGroup.tsx` |
| A page's sections, one open at a time | `SectionNav` (groups of `{id, title, panel, aside?, preload?}`) | `SectionNav.tsx` |
| The estate's sidebar (pages outside a cluster) | `EstateNav`, `estateNav` entries | `EstateNav.tsx`, `kernel/nav/estateNav.ts` |
| Where the operator is | `Breadcrumb` (the cluster's name, as the way back to it), `lastPlace` for the switcher | `Breadcrumb.tsx`, `lastPlace.ts` |

- **Section list or tabs?** Sections of a page that have their own content, a count or a state, more than
  about four, or that need group headings: `SectionNav`. Two or three views of one thing (Waiting/Mine):
  horizontal Mantine `Tabs`. Never `Tabs orientation="vertical"`: Mantine centres the label and sets its
  own padding, and our CSS then fights it at equal specificity.
- **Sections are links.** `?tab=<id>`, the open one `aria-current="page"`, the first when the address names
  none. Tests find `link`, `navigation` and the section's `group`, not `tab`/`tablist`/`tabpanel`.
- **`keep=[...]`** on `SectionNav` lists the search values that survive a change of section (a page filter);
  anything else belongs to the section that was open and is dropped.

## Geometry (tokens in `theme.css`, never px in a component)

Rows and headings take their size from `--as-nav-pad-inline`, `--as-nav-pad-block`, `--as-nav-row-h` and
`--as-nav-group-gap`. The sidebar overrides the last three with tighter values in `RootLayout.module.css`, and
again in a low window, so that every view of a cluster stays in sight.
The whole row is the link, and its label starts on the same edge as the group heading above it
(`--as-nav-heading-inset`). Rows show an icon only when the sidebar is collapsed. The open row has no fill: it is
stronger ink and weight behind the accent bar, a `::before`, so the bar never shifts the label. The sidebar sits on
the sunken surface, one step below the page, with a hairline between them. The breadcrumb is inside `PageHeader`, on
the title's line, and outside a cluster there is none. Labels are sentence case and truncate with an ellipsis; a
`title` only when it is actually truncated (`useTruncated`). The list is `overflow-y:auto` and sticky with sticky
group headings. Logical properties only.

**The open section fills the column beside the list.** No `max-inline-size` on the panel or on a section's
wrapper: tables, lists and cards use the page's width. A reading measure (`70ch`) is for prose only, a section
description or an opening paragraph. A settings row is a three-column grid across the panel (label and hint,
control, state), stacked by a container query when the panel is narrow; a form of a few groups puts its
groups side by side (at most two) rather than one narrow column. A button stays as wide as its words: a bare
button in a flex column stretches, so wrap it in a `Group`.

## Scroll, focus and flicker

- **The router resets the scroll on every navigation** unless told not to. `app/router.ts` wraps `navigate`
  so `to: '.'` keeps it; a link to a section sets `resetScroll={false}` (`NavItem` does when `current` is given).
  Grep traps: `navigate({ to: '.'` with `resetScroll: true`; `scrollTo(0`; `.focus()` without
  `{ preventScroll: true }` after a navigation; `scrollIntoView` without a reason.
- **Focus.** A keyboard user who activates a section link lands in the section (`preventScroll`); a pointer
  user's focus stays on the link.
- **No collapse, no flash.** The open section holds a `min-block-size`; `LoadingState` is in the DOM at once
  but fades in after 150 ms (CSS `animation-delay`, not a timer); a lazy section exposes `.preload`, which the
  list calls on pointer-enter or focus. Do not set `keepMounted` to hide a flash: every section's queries
  would run at once.
- **A section's panel must not size the page by what is loaded.** Reserve the height of what will arrive.

## The shell

Two levels, one shell (ADR-0235, ADR-0270). **The header carries the place:** the brand, then the context switcher
(the `shell.context` slot) reading "All clusters" outside a cluster, or the open cluster's name, environment, node
count and health inside one. Then the command search, then the plugin and alert indicators, the freshness mark, the
inbox, shortcuts and the user menu. **The sidebar carries the views**, and nothing above them: under
`/clusters/$clusterId` that cluster's views (`ClusterViewNav`); on every other page (the Dashboard, Clusters, Alerts,
Inbox, Approvals, Administration, Settings, Account, plugin root pages) the estate's entries (`EstateNav`) under the
closed headings in `kernel/nav/estateGroups.ts`; a heading with no entry is not shown. A feature adds an estate page
with `estateNav`; a plugin's go under Messaging or Plugins. The brand goes to the Dashboard, `g e` opens it from
anywhere, and choosing a cluster in the switcher from the estate reopens the view and filters last left on it
(`lastPlace`). A cluster has no context line above the breadcrumb: `cluster.header` is for notices that need a row (an
unreachable node, split-brain). Never put a cluster's view in the estate sidebar or an estate page in a cluster's, and
do not add a second way to pick a cluster.

**Freshness** is a dot and one word in the header (no ticking elapsed text; the time is on its tooltip). While the
data is Offline, Reconnecting (after the grace period) or Paused, a banner under the header says so with the action
that fits. It never shows on a first paint that loads normally, so it is never a layout shift on load.

## Moving between places

- **Lists and search start wide.** A colleague or an alert gives a queue's name, not its cluster. An estate list covers
  every cluster the user may read, each row names its cluster, and narrowing is a filter in the address.
- **The address restores the view**: filters, sort, tab, open row and time. A link made from live data to something that
  happened carries fixed times, because a relative window has moved when a colleague opens it.
- **Peek without leaving the list.** Enter opens the focused row beside the list, or on its page where it has one; Space does
  too where rows have no checkboxes. While the pane shows, the arrows and `j`/`k` take it along (`onFollow`, which replaces
  the address so Back leaves the list). Escape closes it with focus, scroll, filter and selection as they were.
  `Split` and `DataTable` do all of this: a page handles none of these keys.
- **What appears in the header takes free space, not its neighbour's**, and the header stays one row at 200% zoom
  (640 x 400).

## Checks that find the usual defects

1. Labels and headings share a start edge at 100% and 200% zoom, in both schemes, seen on the rendered page.
2. `aria-current` is on exactly one link; the focus ring and the hover are visible.
3. Ten section switches with the page scrolled halfway: `scrollY` unchanged, no layout shift, no spinner flash.
4. A long list (many plugin tabs) scrolls inside the nav with the heading sticky.
5. Tests assert roles, names and `aria-current`, and that `window.scrollTo` was not called.
