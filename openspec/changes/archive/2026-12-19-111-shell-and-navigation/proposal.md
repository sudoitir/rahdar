# Proposal: the shell, navigation, command palette and sign-in feel like one product

## Why

Every screen sits inside the shell, so its flaws show on every visit. Inside a cluster the console says where the
operator is three times (the switcher card at the top of the sidebar, a loose "1 node · healthy" line above the
breadcrumb, and the breadcrumb itself); the freshness text ticks every second and can contradict itself ("Offline ·
updated 0s ago"); the sidebar's group headings start on a different edge from the rows under them; a feature the
cluster cannot do is found last in the palette, in a group of its own; and the four sign-in screens carry hand-made
notice and failure styles instead of the page parts. Issue 102 changed what the sidebar and the palette list, and
this redesign follows on from it. The user chose to restructure the shell rather than polish it (2026-12-19).

## What Changes

- **BREAKING (UI): the header carries the place.** The cluster switcher leaves the top of the sidebar and becomes
  the header's context switcher, after the brand: "All clusters" on an estate page, and the open cluster's name,
  environment, node count and health inside one. It is still the one way to pick a cluster, and choosing a cluster
  from the estate still returns to the view last left on it. It is contributed through a new kernel slot,
  `shell.context`, which is Rahdar's own: a runtime plugin's contribution to it is refused with a reason.
- **BREAKING (UI): the sidebar carries the views of the level only.** No switcher card, no collapsed monogram. The
  group headings start on the row labels' edge, and the collapse control is a footer row on the rows' geometry.
  `shell.navbar` stays for plugins, rendered above the level's views.
- **BREAKING (plugin layout):** the cluster context line above the breadcrumb is removed. `cluster.header` holds
  only notices that need a row (the cluster is degraded, two nodes are live in one pair, its features are from its
  last check); a contribution marked `data-context-line` no longer shares a line and takes a full row like every
  other. Entering a cluster renders its notices, its breadcrumb and its view in one paint, so nothing moves when the
  cluster arrives.
- **Freshness is a quiet mark and a banner.** The header shows a dot and one word (Live, Polling, Reconnecting,
  Offline, Paused) and the pause control, with no ticking text; the time of the last update is on the mark's
  tooltip, which focus opens too. While the data is Offline, Reconnecting (after a 3 s grace) or Paused, a banner
  under the header says what that means in words with the one action that fits (Retry now, Resume), announced once.
  It never appears on the first paint of a page that loads normally.
- **The command palette ranks a hidden feature inline.** A feature the cluster cannot do that matches the query is
  ranked with the real results by the same score, in its own sidebar group, dimmed and tagged "Not on this cluster"
  with its reason; Enter opens its row in Supported features. A view without permission stays disabled with its
  reason. View rows show their `g` shortcut. Recents cover estate pages. The palette opens with no animation.
- **The shortcuts help** is grouped by level (Everywhere, this cluster's views by group, estate pages) and lists
  only the shortcuts of views the open cluster has, with a line saying how many it does not.
- **Error, not-found and unavailable pages share one layout**: `PageHeader` with the breadcrumb, then one
  `EmptyState` or `ErrorState` with one primary action. Not found keeps the address and offers "Go to the estate".
- **The public screens share one layout** (`PublicLayout`): sign-in, the second factor ("Step 2 of 2"), changing
  the password and enrolling a second factor. Notices and failures are `Notice`, the card keeps its height between
  the steps, and the safety model is unchanged (generic failure words, no submit on the sixth digit, no trust offer
  on a step-up).
- The design-system page shows the freshness mark, the banner, the public layout and the sidebar heading edge.

No backend, HTTP API, database, MCP or OpenBroker change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `operator-ui`: the header holds the place and the sidebar only the level's views; entering a cluster does not move
  the page; the palette ranks hidden features inline; shortcuts are grouped by level; error, not-found and
  unavailable pages share one layout; a plugin cannot take the header's place.
- `data-freshness`: the indicator is a mark with its time on a tooltip; a banner states Offline, Reconnecting and
  Paused with the action that fits, announced once, never on first load.
- `identity-and-sessions`: the sign-in screens share one public layout with failures as notices; the second
  factor states its step and keeps the card's height; the abuse cases stay as they are.

## Impact

- **Web** (`web/src`): `kernel/shell/RootLayout.tsx` and its CSS (header zones, `shell.context`, the
  banner host); `kernel/slots.ts` (`shell.context`, docs of `shell.navbar` and `cluster.header`);
  `kernel/plugins/validate.ts` (refuses `shell.context` from a plugin); `kernel/shell/ClusterLayout.tsx`
  (one paint on entry); `features/clusters/{ClusterSwitcher,ClusterHeader,feature,api}`;
  `kernel/shell/FreshnessBar.tsx` replaced by `FreshnessMark.tsx` and `FreshnessBanner.tsx`;
  `kernel/stream` (a "reconnect now" signal); `kernel/shell/{CommandPalette,paletteRank,recents,NavGroup,NavToggle,
  RouteError,RouteNotFound}`; `kernel/plugins/PluginUnavailable.tsx`; `kernel/keyboard/ShortcutsHelp.tsx`;
  `kernel/auth/{PublicLayout,LoginView,SecondFactorForm}`; `features/identity-local/{ChangePasswordView,
  EnrolSecondFactorView}`; `theme.css` (two navigation tokens); `kernel/shell/DesignSystemView*`; the sweep's
  shell scenes.
- **Plugin SDK:** `SlotProps` gains `shell.context` (additive). A plugin's `cluster.header` contribution marked
  `data-context-line` renders on its own row. `Contract.VERSION` stays 21 unless the SDK's export check flags the
  change, in which case it is raised and the commit is marked breaking.
- **Docs:** ADR-0270 "The header carries the place; the sidebar carries the views" (written by the session), which
  supersedes ADR-0235 item 4 in part and amends ADR-0052, ADR-0109 item 3 and ADR-0163's cluster context strip; the
  frontend rule and the `rahdar-navigation-and-layout` skill.
- No release is needed: the nightly image carries it.
