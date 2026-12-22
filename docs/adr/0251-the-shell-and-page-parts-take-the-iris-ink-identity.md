# ADR-0251: The shell and the page parts take the iris-ink identity

- **Status**: accepted, amended by [ADR-0286](0286-the-identity-is-the-lane-in-teal-and-overpass.md)
- **Date**: 2026-12-06
- **Deciders**: Mahdi Amirabdollahi
- **Amends**: ADR-0163 (the page parts), ADR-0188 (navigation)

## Context

ADR-0249 made the tokens the only source of size, weight, colour and edge, and ADR-0250 chose the identity. The shell and
the shared parts still carried the old look: a header that put the search beside the status controls, a sidebar on the
page surface with an accent tint on the open row, a breadcrumb drawn by the shell outside the page, and parts that spelled
their weights, edges and colours as literals.

## Decision

We will reshape the shell and the parts on the tokens. No screen's layout or content changes, and no prop of a part the
SDK exports is removed or renamed.

- **Header.** Three zones on one control height: the place (brand and the context switcher), a wide command search in
  the middle, then freshness, inbox, shortcuts and the user menu. An environment colour is always paired with its name.
- **Sidebar.** On `--as-surface-sunken` with a hairline. The open row has an accent bar at its inline start
  (`--as-border-w-strong`) and a neutral tint, so colour marks only the bar. Group headings use the eyebrow style: `xs`,
  `--as-tracking-label`, medium weight, dimmed, uppercase. `SectionNav` uses the same row and so the same indicator.
  The `--as-nav-*` tokens stay the single geometry.
- **PageHeader.** The breadcrumb moves inside it, above the one h1, through the `PageTrail` context that the shell
  provides (`ui/` imports nothing of the app). The h1 takes the display weight and `--as-tracking-tight`, a dimmed meta
  row follows it, then the description at a readable measure, and a divider closes the header. A header outside the
  shell draws no trail.
- **Section** has a tighter gap from heading to body; its card variant is a raised, bordered surface.
- **DataTable.** The header is small, strong and dimmed, in sentence case: capitals are wider, and the subscriptions table must still fit every column at 1280 pixels. The width solver measures the header with the same style.
- **Notice, StatusBadge, ErrorState** take the tone tokens (text on its tint, with its edge). **Stat** takes the display
  weight. **HoldToConfirm** takes the danger tone and the accent fill.
- **Motion.** Controls use transitions, never keyframes, with the ease-out curve and the fast duration; a press scales
  to 0.98; nothing animates for a keyboard-initiated action; reduced motion zeroes the durations.

## Consequences

- The sidebar's open row no longer reads as an accent-coloured block; the bar carries the accent.
- The breadcrumb appears only on a page with a `PageHeader`, which every page has (ADR-0163).
- A cluster's layout draws only its context line above the view.
- Header and table captures change; the pull request groups them by part.
