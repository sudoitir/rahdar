# ADR-0249: One documented design system, enforced by one test

- **Status**: accepted
- **Date**: 2026-12-06
- **Deciders**: Mahdi Amirabdollahi

## Context

ADR-0157 gave every value one source: primitives in `theme.ts`, semantic `--as-*` variables in `theme.css`,
components reading only variables. It promised "a grep check" that fails the build on a raw colour, a px literal or a
colour-name prop. That check was never written, and the screens drifted: Mantine colour names and numeric `fz`,
`fw`, `size` and `gap` props are everywhere, CSS modules carry px lengths, literal weights and Mantine colour
variables, and features draw their own `Skeleton` and `Loader`. The layers also had holes. There was no
border-width, font-weight, icon-size or status-tone token, no sunken or overlay surface, and no written guide, so a
new screen could only copy an old one. The plugin SDK exported the parts but not the theme.

## Decision

We will keep the three layers of ADR-0157 and add what was missing, then enforce it with one test.

- **Tokens.** `theme.ts` and `theme.css` gain the surfaces `--as-surface-sunken` and `--as-surface-overlay`; the tones
  `--as-tone-{info,warning,danger}-{fg,bg,border}`; `--as-font-size-*`, `--as-font-weight-{regular,medium,strong,display}`
  (a `fontWeights` theme key, which Mantine 9 supports) and `--as-tracking-{tight,label}`; the spacing keys `xxs` and
  `xxl`; `--as-border-w`, `--as-border-w-strong`, `--as-radius-control` and `--as-radius-surface`;
  `--as-icon-{xs,sm,md,lg}`, mirrored by `ICON` in `ui/icons.ts`; `--as-ease-out` and `--as-ease-in-out`; and
  `--as-selected` and `--as-row-hover`. Visually hidden text is one class in `ui/a11y.module.css`.
- **Components.** Press feedback is `scale(0.97)` on the ease-out, off for a disabled control and under reduced motion.
  A Button `danger` variant is the danger tone (tinted background, tone text, an edge mixed from the two), never a
  solid fill: the dark scheme's tone text cannot carry a white label. Every Anchor is underlined, so a link is never
  carried by colour alone.
- **One guard.** `web/src/designSystem.guard.test.ts` reads the source with `node:fs` and the TypeScript compiler API.
  CSS modules fail on a colour literal, a non-zero px length, a literal `font-size`, `font-weight` or `line-height`,
  and `var(--mantine-color-*)`. TSX under `features/`, `kernel/` and `ui/` fails on a numeric `fw`, `fz`, `size`,
  `gap`, `p*`, `m*`, `w` or `maw`, on a Mantine colour name in `color` or `c`, on a `Skeleton` or `Loader` outside
  `ui/`, and on a coloured `role="alert"`. Patterns are bounded, with no nested quantifiers. Zero is allowed.
- **Exemptions** are typed entries `{ path, rule, reason }` in `designSystem.exemptions.ts`. An entry whose file no longer
  breaks its rule fails the test. The canvas and diagram files are exempt, because xyflow and ELK take numbers in their
  own coordinate space.
- **Contrast.** `theme.contrast.test.ts` measures every new token, tone and chart tuple, the accent's luminance band, and
  an OKLab distance of at least 0.12 between the accent and every tone and chart colour.
- **Rollout.** The guard reports first (a constant `GUARD_ENFORCE`) and fails once the screens are moved over.

## Consequences

- A raw value in a component fails a unit test, not a review, and the list of exceptions is short and says why.
- A plugin author can read the same system the product uses (the SDK carries it, ADR-0252).
- The guard is a regular-expression and syntax-tree check, not a type system. It misses a value built in a variable and
  passed to a prop. Review still catches those.
- Moving every screen onto the tokens is a large diff with no behaviour of its own, and every capture changes.
- A legitimate numeric prop (a third-party component's own unit) needs an edit to the exemptions file.

## Alternatives considered

- **Stylelint plus an eslint `no-restricted-syntax` rule.** Two tools, a new dependency, neither sees both CSS and TSX,
  and exemptions scatter as inline comments.
- **Keep the grep check of ADR-0157.** It was never written, and a grep cannot tell a zero from a size or read a JSX prop.
- **A guide without a test.** The guide of ADR-0157 was the code comments, and they drifted.
