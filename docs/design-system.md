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
[ADR-0286](adr/0286-the-identity-is-the-lane-in-teal-and-overpass.md) (the identity),
[ADR-0251](adr/0251-the-shell-and-page-parts-take-the-iris-ink-identity.md) (the shell and the page parts, in part) and
[ADR-0252](adr/0252-the-plugin-sdk-carries-the-design-system.md) (the plugin SDK).

## Principles

1. **The operator is tired and about to do something they cannot undo.** Every rule exists to keep them from misreading.
2. **Words first, colour second.** A state is always written ("Degraded", "Stopped"); colour only repeats it, and a
   healthy view is near-monochrome. Colour never carries meaning alone.
3. **Unknown is not zero, and a gap has a reason.** An absent number says Unavailable and why. What the cluster cannot do
   is not shown, and Supported features lists it with the reason; a permission the user lacks stays visible and disabled.
4. **Tokens, never literals.** A component names a token. A colour, length, weight, line height or icon size written in
   a component is a defect the guard reports.
5. **Contrast is measured, in both schemes.** Text is 4.5:1 and non-text marks 3:1 against the surface they sit on, the
   accent is at least 0.12 away in OKLab from every status and chart colour, and `theme.contrast.test.ts` fails below
   the floor.
6. **Motion explains, and never gets in the way.** Transitions only, ease-out, short; nothing animates for a keyboard
   action; reduced motion removes it.
7. **Desktop only, logical properties.** Layout uses `inline-start` and `block-end`, never `left` and `right`.

## Tokens

Values are as of the identity of ADR-0286. The gallery's token sections read the live custom properties, so if this page
and the product ever disagree, the product is right and this page is stale.

### Colour ramps

Ten steps each, the same in both schemes. `ink` feeds Mantine's `gray`, `inkDark` its `dark`; `blue`, `red` and
`yellow` are aliases of `teal`, `signal` and `amber`, so a plugin's `color="red"` resolves to the tone, not to
Mantine's default. `iris` and `lagoon`, the names teal and petrol replaced, are still aliases of them, for installed plugins
only; the guard refuses them in the console's own code.

| Ramp | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| teal (accent) | #EAF7F9 | #CDECF1 | #9EDAE4 | #5FCBDC | #22B8CF | #0C8094 | #0B7A8D | #0B7285 | #0A6878 | #06414C |
| ink (gray) | #F7FAFB | #EDF3F5 | #DFE9EC | #CEDADE | #687E86 | #5C7179 | #4C6068 | #33454C | #1B2A30 | #0B1418 |
| inkDark (dark) | #E4EEF0 | #C6D5D9 | #93A9B0 | #6E858D | #536970 | #1D2D34 | #111D23 | #0B1418 | #081014 | #050B0E |
| petrol (lanes, information, the quiet series, code strings) | #EFF4F6 | #DAE5E9 | #BACCD2 | #9DB4BC | #86A0A9 | #7B8F95 | #547079 | #47616A | #334A52 | #22343B |
| amber (warning) | #FDF4E3 | #FBE6C2 | #F7D79E | #F4C677 | #F2B95C | #C98A24 | #A86200 | #8C5100 | #6B4000 | #472A00 |
| signal (danger) | #FFF2F0 | #FFE0DC | #FFC6BF | #FFA99E | #FA7466 | #E85B4E | #CC352B | #891310 | #6E0F0C | #4F0A08 |
| orchid (third series, sequence, code numbers) | #FCF4FA | #F5E1F0 | #EEC6E4 | #E3A8D5 | #D68AC6 | #C26BB1 | #A44A94 | #8B397C | #6D2961 | #501A47 |

### Surfaces and text

| Token | Light | Dark | Use |
| --- | --- | --- | --- |
| `--as-surface` | #F7FAFB | #0B1418 | The page |
| `--as-surface-raised` | #FFFFFF | #111D23 | Cards, controls |
| `--as-surface-sunken` | #EDF3F5 | #081014 | Wells, code, the sidebar |
| `--as-surface-overlay` | #FFFFFF | #18272E | Menus, popovers, dialogs |
| `--as-text` | #0B1418 | #E4EEF0 | Body text |
| `--as-text-dimmed` | #4C6068 | #93A9B0 | Secondary text |
| `--as-link` | #0A6878 | #22B8CF | Links, always underlined |
| `--as-border` | #CEDADE | #1D2D34 | A hairline; decoration only |
| `--as-border-strong` | #687E86 | #6E858D | The edge of a control (3:1) |
| `--as-accent` | #0B7285 | #22B8CF | Focus, the open row, selection marks |
| `--as-accent-fill` / `--as-accent-fill-hover` | #0B7A8D / #0C8094 | #0B7A8D / #0C8094 | The primary button; hover lifts |
| `--as-selected` | teal at 15% | teal at 15% | A selected row |
| `--as-row-hover` | #EDF3F5 | #13222A | A row under the pointer |
| `--as-row-open` | #E4EDF0 | #1B2C34 | The row open in a pane beside its list, with an accent edge |

### Status tones

Text on its own tint, with an edge. There is no green tone: healthy is quiet.

| Tone | Light fg / bg / border | Dark fg / bg / border |
| --- | --- | --- |
| info (petrol) | #22343B / #EFF4F6 / #BACCD2 | #BACCD2 / #121F26 / #2A3D45 |
| warning (amber) | #8C5100 / #FDF4E3 / #F7D79E | #F2B95C / #2A210F / #5C4519 |
| danger (signal) | #891310 / #FFF2F0 / #FFC6BF | #FA7466 / #33191A / #6E3431 |

`--as-ok`, `--as-live` (text colour), `--as-stale` (dimmed), `--as-offline` (the warning) and `--as-warning`,
`--as-danger` (the tone text) are the marks components use.

### Type

Overpass, drawn from the lettering of road signs, and Overpass Mono for keys, bodies and code, both bundled
(`web/src/fonts.css`). A resource's name is `--as-font-name`: Overpass with the dotted zero of Overpass Mono, so a 0 is
never read as an O. Ligatures are off for every element (`theme.css`), so "ffi" keeps its three letters and, in the monospace,
its three columns. Hierarchy comes from weight and size, not from another face.

| Token | Value | Use |
| --- | --- | --- |
| `--as-font-size-xs` | 0.75rem | Captions, trails, badges |
| `--as-font-size-sm` | 0.8125rem | Dense body, table cells, labels |
| `--as-font-size-md` | 0.875rem | Body |
| `--as-font-size-lg` | 1rem | Lead text |
| `--as-font-size-xl` | 1.375rem | Display figures |
| `--as-font-size-figure` | 2.75rem | The one number a page leads with |
| `--as-font-weight-regular` | 400 | Body |
| `--as-font-weight-medium` | 500 | Labels |
| `--as-font-weight-strong` | 600 | Headings, emphasis |
| `--as-font-weight-display` | 700 | The page title, figures |
| `--as-tracking-tight` | -0.01em | Large headings |
| `--as-tracking-label` | 0.04em | Statistic labels |

Headings: h1 1rem, h2 to h4 0.875rem, h5 0.8125rem, h6 0.75rem, weight 600. The h1 ends the trail on one line, so it is no
larger than the trail.

### Spacing, radius, borders, elevation

| Spacing | Value | Radius | Value |
| --- | --- | --- | --- |
| xxs | 0.125rem | xs | 0.125rem |
| xs | 0.25rem | sm (`--as-radius-control`) | 0.1875rem |
| sm | 0.5rem | md (`--as-radius-surface`) | 0.25rem |
| md | 0.75rem | lg | 0.375rem |
| lg | 1rem | xl | 0.5rem |
| xl | 1.5rem | | |
| xxl | 2rem | | |

Border widths: `--as-border-w` 1px (every hairline) and `--as-border-w-strong` 2px (a mark that must be seen, such as
the sidebar's open-row bar). Elevation: `--as-elevation-1` (a raised card), `-2` (a menu), `-3` (a dialog). The focus
ring is `--as-focus-ring` (0.125rem solid accent) at `--as-focus-offset` (0.125rem), on every control.

### The rhythm of a page

One scale of space for every page. The parts own it (`Page`, `PageHeader`, `Section`, `Toolbar`, `DataTable`, `FieldRow`), so a
page gets it by using them and sets no gap of its own between them. `rhythm.browser.test.tsx` measures it and the sweep fails
a capture whose controls or blocks touch.

| Token | Value | Between | Why |
| --- | --- | --- | --- |
| `--as-space-page-top` | 1rem | The application header and the title's line | A button on that line has the same air above it as below; touching the header it reads as part of it. |
| `--as-space-title` | 1rem | The title block and the first content; one block of a group and the next | The title belongs to the page, not to the first thing on it. |
| `--as-space-group` | 2rem | A group and the next group | Twice the largest space inside a group, so a group is seen before its heading is read. |
| `--as-space-heading` | 0.75rem | A heading and what it heads | Always less than what is above the heading: it belongs to what follows. |
| `--as-space-controls` | 0.75rem | A row of controls and what it controls | As a heading: the row speaks for the table under it. |
| `--as-space-control` | 0.5rem | Controls beside each other | One set, and still two targets. |
| `--as-space-label` | 0.25rem | A label and its field | One thing. |
| `--as-space-card` | 1.25rem | A card's or a dialog's edge and its content, on every side | More than any space inside it, so the card holds its content together. |
| `--as-space-page-end` | 2rem | The last content and the end of the page | The end is seen to be the end. A page that fills the window has none: its table runs to the edge. |

- **One height.** `--as-control-h` (1.875rem) is the height of every button, field, select and segmented control, whatever
  size a call site asks for, and `--as-radius-control` its one radius. A compact button is for a table's row; in a row of
  controls or beside a heading it takes the one height.
- **The title stands on one height on every page**, with or without actions, with one line of status or two. So does a
  section's heading: a control beside it stands out over the heading's line and moves no words. The line under a heading is
  `Section`'s `description`, or `SectionDescription` where the section is opened by another file.
- **One start edge.** A heading, its text, its filters, the column's header and the first value share it, on a page, in a
  section and in a card. The cells' padding and the selection boxes stand outside it. A first column of numbers starts there
  too. An empty state starts where the rows would. The rules of a table end on the end edge of its heading's actions.
- **One row of controls above a table.** Filters at the start (`toolbar.start`); a count and a pager (`end`), Columns, then the
  page's action (`primary`) at the end. A table with no filters of its own puts the rest in the line right above it: a
  `Toolbar`, a section's heading or the page's title. With anything between them, the controls stay with the table.
- **One place for the action that adds to a table**: the end of that row, through `primary`, never `PageHeader`'s `actions`.
  The title line takes an action of its own only on a page with no table.
- **A row of a table is at least `--as-row-h` tall, and text of two lines has 0.25rem above and below.** Every row has its rule,
  the header's and the last one too.
- **A long name shortens in its middle, on whole characters** (`MiddleTruncate`), and never pushes out the place it is found
  in: its cluster or its system stays whole beside it.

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

`--as-chart-1` text colour, `-2` petrol (step 5), `-3` orchid (step 4 dark, step 6 light), `-4` the warning, `--as-chart-threshold`
the danger tone, `--as-chart-grid` the hairline, `--as-chart-axis` dimmed. The sequential ramp is
`--as-chart-seq-1..3`, orchid steps 6, 4, 2 in the dark scheme and 6, 7, 8 in the light one.

`TimeChart` (`kernel/metrics`) is the one-measure chart: each line is named at its end instead of in a legend, a stretch with
no samples is hatched and, where there is room, says so, and the pointer and the arrow keys read a moment. Its times are cut on
the clock of the display zone, and the date stands where the day changes.

Several lines that are equals take `--as-line-1..5` and a legend; the sixth and later are grey. A line keeps its colour when
others come and go. `limits` draws the values a reader compares with, `onWindow` lets a stretch be chosen by dragging or with
Shift, the arrows and Enter, `bare` leaves only the line beside a figure, and the charts under one `ChartCursorContext` mark
the same moment.

### The lane

What arrives, waits and leaves, drawn as one strip (`ui/lane`). The scale is one step for every power of ten, from 1 to 1M,
and it is the same on every screen, so an amount is as long wherever it is drawn. The roads on either side are as heavy as
their rates. Only trouble has colour. A lane is a picture with a label that says the whole reading; its colours are
`--as-lane-*`, which are internal.

## Parts

Each part has a state-by-state page in the gallery. The sentence below is its contract; the guard and the sweep keep
it honest.

| Part | Contract |
| --- | --- |
| `Page` | The frame of a page: parts in one column, on the one rhythm. |
| `PageHeader` | One line: the way back to the cluster, the page's one h1, what qualifies it, what is wrong with the cluster, and the actions at the end. A description only where the title does not say what the page is. |
| `WithSide`, `FieldGroups`, `FormFoot` | A main column and a panel that stays in view, together exactly as wide as the page: a form and what it adds up to, a record and its facts. Fields go in groups, side by side when there is room, never one field across the page; the buttons that end the form stay in the window, with what stopped it over them. |
| `AdminPage` | A page below a section of Administration: the list of sections stays, with its own marked. |
| `Split`, `DetailHead` | A list and, beside it, what its open row holds; each scrolls on its own. Escape closes it, and moving in the list takes it along. |
| `Section` | A titled region named by its heading, h2 by default and h3 inside another; `card` is a raised bordered panel. |
| `Toolbar` | The labelled row of controls above a view: `start`, `end`, and `primary` last. A table right under it adds its count and Columns to the row. `arrowNavigation` only for a row of several. |
| `TabsRow` | A page's tabs, with the count and Columns of the table under them at the end of the same row. |
| `EmptyState` | Says what the resource is, why there are none and what to do; `filtered` offers to clear, `unreachable` names the nodes. |
| `ErrorState` | Names the cause and the next step, is announced as an alert, and offers Retry only where trying again can help. |
| `LoadingState` | Names what loads and reserves its size, so nothing moves when it arrives; never a bare spinner. |
| `Notice` | A titled fact to read before going on; `danger` is an alert, the other tones a status. |
| `ListGapNotice` | Why a list may be short, and what to grant: a quiet line when rows may be missing, a warning when they are known to be. |
| `StatusBadge` | A state in words; the tone only emphasises it, and nothing has a box. |
| `Lane`, `WideLane`, `LaneAxis` | What arrives, waits and leaves, on one scale. |
| `NodeGlyph` | A node as a tile: full, an outline or crossed out, with its words beside it. |
| `Stat` | A labelled figure in tabular numerals; `null` reads Unavailable with its reason, never 0. |
| `DescriptionList` | Terms and values in a native description list, never a key and value table; `aligned` where a page stacks several, `across` for the few facts that lead a page. |
| `FieldRow` | Fields that belong on one line keep their input boxes aligned. |
| `ChoiceCards` | A choice among things that differ in kind, each with its mark and what it is; `KindField` for short words. |
| `ConfirmDialog` | States the consequence first and names the action on its button; `danger` renders `HoldToConfirm`. |
| `HoldToConfirm` | An irreversible action is armed by pressing and holding. |
| `DataTable` | The one table, grid or static, with its states in place of its rows and columns from a kind and a priority. Its `toolbar` holds the page's own filters, count and action, so one row is enough. |
| `PermissionGate` | A control the user may not use stays visible, disabled and focusable, and names the missing permission. |
| `RemedyBlock` | How to turn on what a cluster cannot do yet: a release, a snippet, a plugin or the account's rights. |
| `Pager` | Previous and Next over a server page, with the position stated even on a single page. |
| `NodeOutcomeSummary` | A cluster-wide result as one object, the verdict first, every node in words. |
| `CodeEditor`, `DiagramView` | A labelled editor, and a named diagram whose node states are said in words. |
| `NavItem`, `NavGroup`, `SectionNav` | The one navigation row, its group heading and the list of a page's sections; a blocked row stays focusable and says why. |
| Buttons and inputs | One primary per view; the `danger` variant is the tone, never a solid fill, and every button of a page that starts a removal wears it (in a table's row it is a quiet one); every field has a visible label and a reserved message line. |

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
| `<DataTable toolbar={{ start: filters, end: pager, primary: action }} />` | A row of filters, and "Columns" on a row of its own under it |
| Add the part to `ui/gallery/registry.ts` and a demo per state | Export a shared component the gallery does not show |

## What changed in 101 and why

The table is the state of ADR-0250. ADR-0286 replaced its accent, neutrals, typeface, page header and sidebar.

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
