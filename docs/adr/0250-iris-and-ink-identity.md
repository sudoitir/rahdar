# ADR-0250: The identity is iris on ink

- **Status**: superseded by [ADR-0286](0286-the-identity-is-the-lane-in-teal-and-overpass.md)
- **Date**: 2026-12-06
- **Deciders**: Mahdi Amirabdollahi

## Context

ADR-0158 chose graphite, cobalt, amber and signal, with health as the absence of colour. The user asked for a new
identity. Several colours were also borrowed from Mantine's default ramps (grape, violet, cyan, indigo), so the contrast
test never measured them, and a measured review of the old palette found gaps: the plain hairline and the strong edge
were nearly the same value; the dark scheme's accent link was 2:1 against body text; the dark tone text could not carry
a white label; the fill's hover was a 1.1:1 step nobody sees; and a selected row and a hovered row differed by 1.07:1.

Three directions were rendered and ranked by a critic panel on the contrast, restraint and hierarchy they gave an
operator who needs to find the one thing that matters. The winner is "iris on ink".

## Decision

We will take the iris-ink identity, with the critic's fixes.

- **Ink** is a cool neutral of low chroma (ramp `ink`, feeding Mantine's `gray` and `dark`). Dark separates surfaces by
  lightness (sunken, page, raised, overlay); light uses a white-ish raised surface with a hairline.
- **Iris** is an indigo-blue at OKLCH hue 262 and chroma 0.165 (the old accent was 0.215), used where it means something:
  the open row, focus, the primary action, selection. Step 6 (#376ACF) is the fill in both schemes, and step 5 (#3C71D5)
  its hover, which lifts instead of darkening. Both sit in the luminance band of 0.144 to 0.179: 3:1 on the overlay
  surface of the dark scheme and 4.5:1 for a white label (`autoContrast`, threshold 0.179). Link text is step 7
  (#2855AD) on light and step 4 (#77A4F6) on dark. Every anchor is underlined.
- **Edges.** `--as-border` is a hairline under 3:1 and decoration only. `--as-border-strong` is 3:1 against the page and
  every row tint, and is the edge of a control.
- **Rows.** `--as-selected` is the accent tint and `--as-row-hover` a neutral step, at least 1.1:1 apart in luminance.
- **Tones** are text on a tinted background with an edge: info (lagoon), warning (amber), danger (signal), each measured
  4.5:1 on its own background and on every surface and row tint. Warning and danger are 1.5:1 apart in lightness, and
  there is no green tone. A tone's border is decoration; a Notice adds a mixed edge. The danger Button is the tone, not a
  solid fill.
- **Data.** `orchid` (magenta, hue 335) is the second chart series, the sequential ramp and the numbers of code; `lagoon`
  is the strings of code. Both have their own tuples, so the contrast test measures them, and the accent stays at least
  0.12 away in OKLab from every tone and chart colour in both schemes.
- **Typeface kept.** Atkinson Hyperlegible Next and Mono; the hierarchy comes from the weight axis.
- The ramp `cobalt` is renamed `iris` and `graphite` `ink`; the `red`, `blue` and `yellow` aliases stay.

This supersedes ADR-0158 and amends ADR-0189: the console's one easing curve is now the strong ease-out
(`--as-ease-out`, `cubic-bezier(0.23, 1, 0.32, 1)`), and a press scales to 0.97.

## Consequences

- Every capture changes. The pull request groups them by part and by shell.
- The accent is quieter than before, and a hovered fill is a lift of about 1.1:1 in luminance. Hover and press also
  carry a non-colour signal: the press scale, and the underline on links.
- A white label on a solid tone fill stays impossible in the dark scheme, so there is none.
- A change to the iris fill must stay inside the luminance band; the contrast test fails it otherwise.
- `medium` weight is 500, not Mantine's 600, so every control label is a little lighter.

## Alternatives considered

- **Keep cobalt and graphite.** The user chose a new identity.
- **Solid tone fills.** The dark tone text fails 4.5:1 with a white label; a dark-specific ramp doubles the tones.
- **A different fill in dark.** Mantine resolves `autoContrast` once, from one shade, so a per-scheme fill keeps the other
  scheme's label (see the comment on `primaryShade`).
- **Switching typeface.** It fails the identifier test of ADR-0158 or needs alternates the guard cannot see.
