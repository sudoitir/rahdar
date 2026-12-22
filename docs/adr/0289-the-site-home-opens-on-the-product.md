# ADR-0289: The site home opens on the product

- **Status**: accepted
- **Date**: 2026-12-22
- **Deciders**: Mahdi Amirabdollahi
- **Supersedes**: [ADR-0246](0246-the-site-home-follows-one-message-down-a-road-built-from-vitepress-components.md), decisions 1, 3 and 4

## Context

The home told a story: one made-up order down a drawn road through three brokers. It was 13,345 pixels tall at 1440 wide and
1,840 words long. The first picture of the product came after eight illustrated scenes, the headline named no broker and
counted three where Rahdar connects four, and the command that starts Rahdar with sample brokers stood at the very end.
The console has since taken an identity of its own ([ADR-0286](0286-the-identity-is-the-lane-in-teal-and-overpass.md)),
which the site did not share.

## Decision

1. **The first screen answers three questions**: what it is (the four systems by name), how to try it (the command) and what
   it looks like (the Dashboard on an incident). Everything else is below, and short.
2. **Pictures of the product replace illustrations.** The Dashboard and the cluster overview are the real application
   over a fixed sample dataset (`npm run captures` in `web/`), and the caption says so. Two parts stay drawn in the page: a
   delete the reader can hold, because holding explains itself better than a picture of it, and an assistant's transcript.
3. **The site wears the console's identity**: its ink, teal and surfaces, Overpass and Overpass Mono, and the lane's shape,
   with the first and the last corner cut round.
4. **No scroll-linked motion.** Nothing on the page moves until the reader acts.

What ADR-0246 decided about the build stays: Vue components in the VitePress theme, server-rendered, checked by
`check-home.ts`, with no third-party origin.

## Consequences

- The page is 5,336 pixels tall and 712 words long.
- When the Dashboard or the overview changes visibly, their captures are taken again: they are the first thing a visitor sees.
- A reader on a phone sees the part of a capture that says what is wrong, not the whole screen.
- The Persian and Chinese homes keep the default theme's layout, with the same headline and the Dashboard.

## Alternatives considered

**Keep the story under a new opening.** It would leave eight scenes in the old identity between the product and how to install it.
