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

Rahdar's navigation had these defects once: labels centred while group headings were left-aligned; the
page jumping to the top and blinking when a section was chosen; a sidebar that held only a cluster picker
on pages outside a cluster; Configuration with every section on one long tab. Each came from a specific
mistake below. Check your change against them.

## The parts (use these, add no CSS of your own)

| Need | Use | Where |
| --- | --- | --- |
| A row in the sidebar or a section list | `NavItem` | `web/src/kernel/shell/NavItem.tsx` |
| A heading over rows | `NavGroup` | `NavGroup.tsx` |
| A page's sections, one open at a time | `SectionNav` (groups of `{id, title, panel, aside?, preload?}`) | `SectionNav.tsx` |
| The estate's sidebar (pages outside a cluster) | `EstateNav`, `estateNav` entries | `EstateNav.tsx`, `kernel/nav/estateNav.ts` |
| Where the operator is, at both levels | `Breadcrumb` (starts at Estate), `lastPlace` for the switcher | `Breadcrumb.tsx`, `lastPlace.ts` |

- **Section list or tabs?** Sections of a page that have their own content, a count or a state, more than
  about four, or that need group headings: `SectionNav`. Two or three views of one thing (Waiting/Mine):
  horizontal Mantine `Tabs`. Never `Tabs orientation="vertical"`: Mantine centres the label and sets its
  own padding, and our CSS then fights it at equal specificity.
- **Sections are links.** `?tab=<id>`, the open one `aria-current="page"`, the first when the address names
  none. Tests find `link`, `navigation` and the section's `group`, not `tab`/`tablist`/`tabpanel`.
- **`keep=[...]`** on `SectionNav` lists the search values that survive a change of section (a page filter);
  anything else belongs to the section that was open and is dropped.

## Geometry (tokens in `theme.css`, never px in a component)

`--as-nav-pad-inline` 1rem, `--as-nav-pad-block` 0.5rem, `--as-nav-row-h` 2.375rem, `--as-nav-group-gap` 1rem.
A row is `display:flex; inline-size:100%; justify-content:flex-start; text-align:start`; the whole row is the
link. A group heading starts on the row labels' edge: its inline padding is `--as-nav-heading-inset`, which the sidebar sets past the icon track (`--as-nav-icon-w`) and a section list leaves at `--as-nav-pad-inline`. The open row
has a full-row selected background and the accent bar as a `::before`, so the bar never shifts the label. The sidebar sits on the sunken surface, one step below the page, with a hairline between them; the header is three zones (the brand and the context switcher, a wide command search, then the indicators, freshness, inbox, shortcuts and user), and the breadcrumb is inside `PageHeader`, above the h1. Labels are
sentence case and truncate with an ellipsis; a `title` only when it is actually truncated (`useTruncated`).
The list is `overflow-y:auto` and sticky with sticky group headings. Logical properties only.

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
`/clusters/$clusterId` that cluster's views (`ClusterViewNav`); on every other page (the Dashboard, Clusters,
Alerts, Inbox, Approvals, Administration, Settings, Account, plugin root pages) the estate's entries (`EstateNav`)
under the closed headings in `kernel/nav/estateGroups.ts`; a heading with no entry is not shown. A feature adds an
estate page with `estateNav`; a plugin's are always under Plugins. The breadcrumb starts at Estate on every page,
the brand goes to the Dashboard, `g e` opens it from anywhere, and choosing a cluster in the switcher from the
estate reopens the view and filters last left on it (`lastPlace`). A cluster has no context line above the
breadcrumb: `cluster.header` is for notices that need a row (an unreachable node, split-brain). Never put a
cluster's view in the estate sidebar or an estate page in a cluster's, and do not add a second way to pick a
cluster.

**Freshness** is a dot and one word in the header (no ticking elapsed text; the time is on its tooltip). While the
data is Offline, Reconnecting (after the grace period) or Paused, a banner under the header says so with the action
that fits. It never shows on a first paint that loads normally, so it is never a layout shift on load.

## Checklist before merging

1. No new navigation CSS; rows and headings are `NavItem`/`NavGroup`.
2. Labels and headings share a start edge at 100% and 200% zoom, both schemes (look at it; do not infer).
3. `aria-current` is on exactly one link; focus ring is visible; hover is visible.
4. Ten section switches with the page scrolled halfway: `scrollY` unchanged, no layout shift, no spinner flash.
5. A long list (many plugin tabs) scrolls inside the nav with the heading sticky.
6. A page outside a cluster has the estate sidebar and a trail from Estate; a cluster page has its views, never an estate entry; the switcher is in the header and nothing sits above the views.
7. Tests assert roles, names and `aria-current`, and that `window.scrollTo` was not called.
