# Design system

Rahdar's interface is built from one set of tokens, a small set of shared parts and a short list of rules. This guide is
the human-readable side of three things that are kept true by code:

- **The tokens** are `web/src/theme.ts` (primitives) and `web/src/theme.css` (the `--as-*` semantic variables). Every
  value on this page is read from them.
- **The parts** are `web/src/ui/` plus the shell's own rows. They are shown in every state they can reach at
  `/design-system` in the running product, open to every signed-in user, with the part and the state in the address
  (`?part=stat&state=unavailable`). The page makes no API request.
- **The guard** is `web/src/designSystem.guard.test.ts`. It fails a component that carries a value of its own.

Decisions: [ADR-0249](adr/0249-one-documented-design-system-enforced-by-one-test.md) (one system, one test),
[ADR-0250](adr/0250-iris-and-ink-identity.md) (the identity),
[ADR-0251](adr/0251-the-shell-and-page-parts-take-the-iris-ink-identity.md) (the shell and the page parts) and
[ADR-0252](adr/0252-the-plugin-sdk-carries-the-design-system.md) (the plugin SDK).

## Principles

1. **The operator is tired and about to do something they cannot undo.** Every rule exists to keep them from misreading.
2. **Words first, colour second.** A state is always written ("Degraded", "Stopped"); colour only repeats it, and a
   healthy view is near-monochrome. Colour never carries meaning alone.
3. **Unknown is not zero, and unavailable is not hidden.** An absent number says Unavailable and why. A control a
   connection cannot use stays visible with its reason; a permission the user lacks stays visible and disabled.
4. **Tokens, never literals.** A component names a token. A colour, length, weight, line height or icon size written in
   a component is a defect the guard reports.
5. **Contrast is measured, in both schemes.** Text is 4.5:1 and non-text marks 3:1 against the surface they sit on, the
   accent is at least 0.12 away in OKLab from every status and chart colour, and `theme.contrast.test.ts` fails below
   the floor.
6. **Motion explains, and never gets in the way.** Transitions only, ease-out, short; nothing animates for a keyboard
   action; reduced motion removes it.
7. **Desktop only, logical properties.** Layout uses `inline-start` and `block-end`, never `left` and `right`.

## Tokens

Values are as of the identity of ADR-0250. The gallery's token sections read the live custom properties, so if this page
and the product ever disagree, the product is right and this page is stale.

### Colour ramps

Ten steps each, the same in both schemes. `ink` feeds Mantine's `gray`, `inkDark` its `dark`; `blue`, `red` and
`yellow` are aliases of `iris`, `signal` and `amber`, so a plugin's `color="red"` resolves to the tone, not to
Mantine's default.

| Ramp | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| iris (accent) | #F4F7FC | #DFEAFE | #C4D8FD | #9FC1FF | #77A4F6 | #3C71D5 | #376ACF | #2855AD | #1D438C | #122D62 |
| ink (gray) | #F8F9FB | #EEF0F3 | #DFE3E8 | #C9CCD1 | #787D83 | #6C7076 | #575B60 | #3E4146 | #25282C | #111417 |
| inkDark (dark) | #E7EAED | #CBCFD4 | #A7ABB1 | #82878C | #6A6F75 | #262B30 | #16191C | #0F1215 | #0A0C10 | #06080A |
| lagoon (info, code strings) | #EEF9FB | #D2EEF1 | #B2E2E7 | #83D4DD | #57C3CF | #2CB2BF | #158A95 | #045F68 | #095258 | #05373C |
| amber (warning) | #FDF5EC | #FCE8CF | #FCD7AB | #F9CB92 | #F7BF77 | #E09F45 | #AD720D | #784E08 | #6B4300 | #482C00 |
| signal (danger) | #FFF4F3 | #FFE4E1 | #FDCDC9 | #FDB5AF | #F87E77 | #E45D58 | #BE222A | #7C000F | #72020E | #530309 |
| orchid (second series, code numbers) | #FCF4FA | #F5E1F0 | #EEC6E4 | #E3A8D5 | #D68AC6 | #C26BB1 | #A44A94 | #8B397C | #6D2961 | #501A47 |

### Surfaces and text

| Token | Light | Dark | Use |
| --- | --- | --- | --- |
| `--as-surface` | #F5F7F9 | #0F1215 | The page |
| `--as-surface-raised` | #FBFCFD | #16191C | Cards, tables, controls |
| `--as-surface-sunken` | #EEF0F3 | #0A0C10 | Wells, code, the sidebar |
| `--as-surface-overlay` | #FFFFFF | #1D2125 | Menus, popovers, dialogs |
| `--as-text` | #111417 | #E7EAED | Body text |
| `--as-text-dimmed` | #575B60 | #A7ABB1 | Secondary text |
| `--as-link` | #2855AD | #77A4F6 | Links, always underlined |
| `--as-border` | #C9CCD1 | #262B30 | A hairline; decoration only |
| `--as-border-strong` | #6C7076 | #82878C | The edge of a control (3:1) |
| `--as-accent` | #376ACF | #77A4F6 | Focus, the open row, selection marks |
| `--as-accent-fill` / `--as-accent-fill-hover` | #376ACF / #3C71D5 | #376ACF / #3C71D5 | The primary button; hover lifts |
| `--as-selected` | iris at 16% | iris at 32% | A selected row |
| `--as-row-hover` | #EEF0F3 | #262B30 | A row under the pointer |

### Status tones

Text on its own tint, with an edge. There is no green tone: healthy is quiet.

| Tone | Light fg / bg / border | Dark fg / bg / border |
| --- | --- | --- |
| info (lagoon) | #045F68 / #EEF9FB / #B2E2E7 | #83D4DD / #09262B / #16505A |
| warning (amber) | #784E08 / #FDF5EC / #FCD7AB | #F7BF77 / #2B1F0D / #63471C |
| danger (signal) | #7C000F / #FFF4F3 / #FDCDC9 | #F87E77 / #371818 / #773736 |

`--as-ok`, `--as-live` (text colour), `--as-stale` (dimmed), `--as-offline` (the warning) and `--as-warning`,
`--as-danger` (the tone text) are the marks components use.

### Type

Atkinson Hyperlegible Next, and Atkinson Hyperlegible Mono for identifiers and code, both bundled. Hierarchy comes
from weight and size, not from another face.

| Token | Value | Use |
| --- | --- | --- |
| `--as-font-size-xs` | 0.75rem | Captions, trails, badges |
| `--as-font-size-sm` | 0.8125rem | Dense body, table cells, labels |
| `--as-font-size-md` | 0.875rem | Body |
| `--as-font-size-lg` | 1rem | Lead text |
| `--as-font-size-xl` | 1.25rem | Display figures |
| `--as-font-weight-regular` | 400 | Body |
| `--as-font-weight-medium` | 500 | Labels |
| `--as-font-weight-strong` | 600 | Headings, emphasis |
| `--as-font-weight-display` | 700 | The page title, figures |
| `--as-tracking-tight` | -0.01em | Large headings |
| `--as-tracking-label` | 0.04em | The eyebrow style: group headings and statistic labels |

Headings: h1 1.375rem, h2 1.125rem, h3 1rem, h4 0.875rem, h5 0.8125rem, h6 0.75rem, weight 600; the page's one h1 takes the
display weight.

### Spacing, radius, borders, elevation

| Spacing | Value | Radius | Value |
| --- | --- | --- | --- |
| xxs | 0.125rem | xs | 0.125rem |
| xs | 0.25rem | sm (`--as-radius-control`) | 0.25rem |
| sm | 0.5rem | md (`--as-radius-surface`) | 0.375rem |
| md | 0.75rem | lg | 0.5rem |
| lg | 1rem | xl | 0.75rem |
| xl | 1.5rem | | |
| xxl | 2rem | | |

Border widths: `--as-border-w` 1px (every hairline) and `--as-border-w-strong` 2px (a mark that must be seen, such as
the sidebar's open-row bar). Elevation: `--as-elevation-1` (a raised card), `-2` (a menu), `-3` (a dialog). The focus
ring is `--as-focus-ring` (0.125rem solid accent) at `--as-focus-offset` (0.125rem), on every control.

### Icons

`ICON` in `ui/icons.ts`, mirrored by `--as-icon-*`: `xs` 0.75rem (12), `sm` 0.875rem (14), `md` 1rem (16) beside
text, `lg` 1.125rem (18) alone in a control. An icon never carries meaning alone; the control's label does.

### Motion

| Token | Value | Use |
| --- | --- | --- |
| `--as-duration-fast` | 120ms | Press feedback, a tooltip |
| `--as-duration-base` | 180ms | A menu or dialog opening |
| `--as-duration-slow` | 240ms | A drawer, a progress bar |
| `--as-ease-out` (`--as-ease`) | cubic-bezier(0.23, 1, 0.32, 1) | Entering and responding |
| `--as-ease-in-out` | cubic-bezier(0.77, 0, 0.175, 1) | Moving across the screen |

A press scales a control to 0.97 (the search field to 0.98); a disabled or loading control does not move. Under
`prefers-reduced-motion` the durations are zero.

### Charts

`--as-chart-1` text colour, `-2` orchid (step 4 dark, step 6 light), `-3` dimmed, `-4` the warning, `--as-chart-threshold`
the danger tone, `--as-chart-grid` the hairline, `--as-chart-axis` dimmed. The sequential ramp is
`--as-chart-seq-1..3`, orchid steps 6, 4, 2 in the dark scheme and 6, 7, 8 in the light one.

## Parts

Each part has a state-by-state page in the gallery. The sentence below is its contract; the guard and the sweep keep
it honest.

| Part | Contract |
| --- | --- |
| `Page` | The frame of a page: parts in one column on the spacing scale. |
| `PageHeader` | The page's one h1, with the breadcrumb above it (from the shell), meta and description below, actions at the end and a divider under the whole. |
| `Section` | A titled region named by its heading, h2 by default and h3 inside another; `card` is a raised bordered panel. |
| `Toolbar` | The labelled row of controls above a view; `arrowNavigation` only for a row of several. |
| `EmptyState` | Says what the resource is, why there are none and what to do; `filtered` offers to clear, `unreachable` names the nodes. |
| `ErrorState` | Names the cause and the next step, is announced as an alert, and offers Retry only where trying again can help. |
| `LoadingState` | Names what loads and reserves its size, so nothing moves when it arrives; never a bare spinner. |
| `Notice` | A titled fact to read before going on; `danger` is an alert, the other tones a status. |
| `StatusBadge` | A state in words; the tone only emphasises it. |
| `Stat` | A labelled figure in tabular numerals; `null` reads Unavailable with its reason, never 0. |
| `DescriptionList` | Terms and values in a native description list, never a key and value table. |
| `FieldRow` | Fields that belong on one line keep their input boxes aligned. |
| `ConfirmDialog` | States the consequence first and names the action on its button; `danger` renders `HoldToConfirm`. |
| `HoldToConfirm` | An irreversible action is armed by pressing and holding. |
| `DataTable` | The one table, grid or static, with its states in place of its rows and columns from a kind and a priority. |
| `CapabilityGate`, `CapabilityReason` | A control the connection cannot use stays visible and explains itself, with the change that enables it. |
| `Pager` | Previous and Next over a server page, with the position stated even on a single page. |
| `NodeOutcomeSummary` | A cluster-wide result as one object, the verdict first, every node in words. |
| `CodeEditor`, `DiagramView` | A labelled editor, and a named diagram whose node states are said in words. |
| `NavItem`, `NavGroup`, `SectionNav` | The one navigation row, its group heading and the list of a page's sections; a blocked row stays focusable and says why. |
| Buttons and inputs | One primary per view; the `danger` variant is the tone, never a solid fill; every field has a visible label and a reserved message line. |

## Do and don't

| Do | Don't |
| --- | --- |
| `padding: var(--mantine-spacing-md)` | `padding: 12px` |
| `color: var(--as-tone-danger-fg)` | `color: #7C000F`, or `c="red"` |
| `font-weight: var(--as-font-weight-strong)` | `font-weight: 600` |
| `<IconSettings size={ICON.md} />` | `<IconSettings size={16} />` |
| `<LoadingState label="Loading queues" />` | `<Loader />` or a local skeleton outside `ui/` |
| `<ErrorState error={error} onRetry={refetch} />` | A red `Alert` |
| `<Button variant="danger">Delete queue</Button>` | A solid red button |
| Write the state ("Degraded") and tone it | Show a coloured dot with no word |
| Show an absent number as Unavailable with its reason | Show 0 |
| Keep a blocked control visible with its reason | Hide it |
| `<Page>`, `<PageHeader>`, `<Section>` | `<Title order={1}>` in a view |
| Add the part to `ui/gallery/registry.ts` and a demo per state | Export a shared component the gallery does not show |

## What changed in 101 and why

| Element | Before | After | Reason |
| --- | --- | --- | --- |
| Accent | Cobalt (fill #496CDF; dark accent #86A2FF), several colours borrowed from Mantine's defaults | Iris (fill #376ACF in both schemes, hover #3C71D5 that lifts; dark accent #77A4F6), every colour a measured tuple | One calmer accent that means something (the open row, focus, the primary action) and that the contrast test can measure |
| Neutrals | Graphite, a hairline and a strong edge almost the same value | Ink, `--as-border` decorative and `--as-border-strong` 3:1 against the page | A control's edge is now visible; selection and hover differ by at least 1.1:1 |
| Surfaces | Page and raised only | Sunken and overlay added; dark separates by lightness | Wells, the sidebar and menus get their own level |
| Tones | A coloured outline on a warning or danger badge; no tints | Text on a tint with an edge for info, warning and danger, each measured 4.5:1 | A tone reads on any surface in both schemes and never rests on colour alone |
| Type hierarchy and weights | Literal 600 in components; one heading weight | `--as-font-size-*`, `--as-font-weight-*`, `--as-tracking-*`; the h1 takes the display weight, labels the eyebrow style | The hierarchy comes from the weight axis of one typeface, set in one place |
| Border widths | `1px` written in each stylesheet | `--as-border-w` and `--as-border-w-strong` | One hairline, one strong mark |
| Icon sizes | A number per call site | `ICON` and `--as-icon-*` | Four sizes, one source, shared with plugins |
| Spacing | xs to xl | `xxs` (0.125rem) and `xxl` (2rem) added | Fits inside a control and around a page without a literal |
| Press feedback and motion | Colour and border transitions on the linear default | A press scales to 0.97 on the strong ease-out, off when disabled or under reduced motion | The interface answers the finger without moving on a keyboard action |
| Header zones | Brand and controls spread on one line | Three zones on one control height: the place, a wide command search, status and user controls | The search is found, and a changing word cannot reflow the band |
| Sidebar bar | A filled row for the open entry | An accent bar at the inline start and a neutral tint, on a sunken surface; group headings in the eyebrow style | Colour marks only the bar, and `SectionNav` shows the same indicator |
| Page header breadcrumb | A trail in the shell, above the page | Inside `PageHeader`, above the h1, through `PageTrail`; a divider closes the header | One orienting block; a header outside the shell draws no trail |
| The danger button | A red Mantine variant | `variant="danger"`: tint, tone text, mixed edge | Dark tone text cannot carry a white label on a solid fill |
| The guard | Conventions in a rule file | `designSystem.guard.test.ts` with typed exemptions, failing on a literal | A rule that a test checks does not drift |
| The gallery | None | `/design-system`, open to every signed-in user, every part in every state, in the address; the sweep derives its captures from the same list | A part cannot ship unseen, and plugin authors see what they build against |
| The SDK | Parts only | Also `theme`, `cssVariablesResolver`, `ICON`, `tokens`, `cssVar` and `theme.css` | A plugin renders like a host page; a misspelt token fails to compile (ADR-0252) |

## Adding to the system

- A new token: add it to `theme.ts` or `theme.css`, to `web/src/sdk/tokens.ts` (or mark it internal there), and to a
  section in `ui/gallery/registry.ts`; a test fails until all three agree, and `theme.contrast.test.ts` measures it.
- A new shared part: export it from `ui/`, add an entry with its states to `ui/gallery/registry.ts` and one demo per state
  (`ui/gallery/demos.tsx`, or `kernel/shell/DesignSystemViewParts.tsx` for the shell's own). A state without a demo does not
  compile; a part without an entry fails `designSystem.test.ts` and the sweep, naming it.
- A value that cannot be a token (a canvas coordinate) goes in `designSystem.exemptions.ts` with its reason; an entry that no
  longer breaks its rule fails the guard.
