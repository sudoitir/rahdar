# ADR-0270: The header carries the place; the sidebar carries the views

- **Status**: accepted
- **Date**: 2026-12-19
- **Deciders**: Mahdi Amirabdollahi
- **Supersedes**: [ADR-0235](0235-an-estate-level-above-the-clusters-has-its-own-sidebar.md) item 4 in part (the cluster switcher heads both sidebars)
- **Amends**: [ADR-0052](0052-freshness-indicator-and-stream-reconnection.md) (the indicator's form), [ADR-0109](0109-navigation-aids-and-single-key-shortcuts.md) item 3 (the palette), [ADR-0163](0163-pages-are-built-from-shared-page-parts.md) (the cluster context strip)

## Context

The shell frames every screen, so its flaws are seen on every visit. Inside a cluster it said where the operator was
three times: the switcher card at the top of the sidebar ("1 node · Healthy"), a context line above the breadcrumb
("1 node · healthy"), and the breadcrumb. The place took the first rows of the sidebar, which pushed every view down,
and it scrolled away with the views on a long list.

The freshness indicator sat in the header as a word, a ticking "updated 0s ago" and a pause button. It moved every
second while the data was current, which is when nothing needs attention, and it could read "Offline · updated 0s
ago", which contradicts itself. When the data was stale, the only sign was the same small word in the corner.

The palette listed a feature the cluster cannot do only in a separate group under the real results. An operator who
typed its name saw the hit below everything else, or not at all once the list scrolled.

## Decision

1. **The header carries the place.** Its first zone holds the brand, then the context switcher: "All clusters" on an
   estate page, and in a cluster that cluster's name, environment, node count and health. The switcher is still the
   one way to pick a cluster, and choosing one from the estate still returns to the view last left on it (ADR-0235
   item 4 otherwise stands). It is contributed through a new kernel slot, `shell.context`. `shell.navbar` stays for
   plugins.
2. **The sidebar carries the views.** It lists the estate's entries or the open cluster's views, and nothing above
   them. A cluster's context line above the breadcrumb is removed: its facts are in the switcher. `cluster.header`
   keeps only notices that need a row of their own, such as an unreachable node or split-brain.
3. **Freshness is a quiet mark and a banner.** The header shows a dot and one word, with the time of the last update
   on its tooltip and no ticking text. While the data is Offline, Reconnecting (after a short grace period) or
   Paused, a banner under the header says so in words, with the one action that fits (Resume, Retry now), and is
   announced once. The state names of ADR-0052 are kept, but Offline is narrowed: it means the server does not
   answer (no response, a proxy's 502, 503 or 504, a stream that gave up), or every request on the page fails. One
   view's own failure while the rest of the page is current stays in that view's error state, and the banner
   then says nothing; ADR-0052's "any active query in error puts the indicator into Offline" no longer holds.
4. **The palette ranks a hidden feature inline.** A feature the cluster cannot do that matches the query is ranked
   with the real results by the same match, marked "Not on this cluster" with its reason, and opens its row in
   Supported features. Recents cover estate pages as well as cluster views.
5. **The public screens share one layout.** Sign-in, the second factor, changing the password and enrolling a second
   factor use one centred layout, with failures and notices as the shared `Notice` part.

## Consequences

- The place stays visible while the views scroll, and the sidebar starts with the first view.
- Operators relearn where the switcher is: it is in the header, left of the search, on every page.
- A banner moves the page down when the data goes stale. It never appears on the first paint of a page that loads
  normally, so it is not a layout shift on load. When it appears, that is the signal.
- A plugin that contributed to `shell.navbar` keeps working. The new `shell.context` slot is the kernel's, for the
  switcher.
- `rahdar-navigation-and-layout` and `.claude/rules/20-frontend.md` describe the new shell.

## Alternatives considered

- **Polish the existing layout and keep the switcher in the sidebar.** Operators would relearn nothing, but the place
  stays repeated three times and keeps taking the top of the sidebar.
- **A freshness popover behind a compact chip.** It is quiet when current, but just as quiet when stale. A banner
  makes stale data impossible to miss.
- **Hidden features in their own group at the bottom of the palette.** Real results can never be outranked, but a
  feature typed by name is found last, or not at all.
- **Rename `shell.navbar` to `shell.context`.** That breaks plugins that contribute there, for no gain to the
  product.
