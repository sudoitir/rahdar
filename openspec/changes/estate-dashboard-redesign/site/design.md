# rahdar.dev: art direction and build specification, "Follow one message"

Status: ready to build. Source of the story and copy: `site/story.md` in this folder (the final screenplay).
This file decides how it looks, moves and is built. Where this file changes the story, it says so in
section 9 ("Changes to the story") and the reason is given.

Design read: a product landing page for platform and SRE engineers who distrust landing pages, told as one
scroll-driven road at night, in the brand's own geometry, with native CSS motion and no library.
Dials: DESIGN_VARIANCE 7, MOTION_INTENSITY 7, VISUAL_DENSITY 4. Motion is high because the road is the
story; everything around the road is quiet.

---

## 0. Decisions in one screen

1. **The home becomes a VitePress page built from Vue SFCs** in the existing theme, replacing the
   hand-written `site/src/public/index.html`. It is server-rendered at build (VitePress SSG), so every
   word is in the HTML before any script runs. It shares tokens, fonts and the light/dark toggle with the
   docs. Rejected: another hand-written static file. It cannot share the docs theme, its internal links are
   checked by nothing, and nine scenes of inline CSS and JS in one 2,000-line file is a maintenance trap.
2. **Identity: "the road at night".** The brand mark is a road cut as negative space through two blocks.
   The page is that mark, stretched into a road the reader scrolls down. The road is never drawn in a
   colour; only the message (one dot) carries the accent. No gradients as decoration, no glows, no cards
   for their own sake.
3. **One family, two cuts:** Atkinson Hyperlegible Next for everything a person reads, Atkinson
   Hyperlegible Mono for what a machine reads (queries, commands, offsets in panels). Both already ship in
   `site/src/public/fonts/` under the SIL OFL. No other font.
4. **One accent: Keeper teal.** `#0b7285` on light, Glow `#7ceaf5` (the dot, links, focus) and Bright
   teal `#22b8cf` (filled buttons, Night text on it) on dark. Amber and signal red appear only where the
   product itself would show them (a disk alarm, a destructive hold). The docs' brand colour moves to the
   same values; today's `#0c8599` fails AA for link text on white (4.35:1).
5. **Motion: CSS scroll-driven animations first** (`animation-timeline: view()` / `scroll()`),
   IntersectionObserver plus the Web Animations API where unsupported, and a designed still page under
   `prefers-reduced-motion`. No animation library, no third-party origin, no new npm dependency.
6. **Captures are 16:10 everywhere** (1600x1000 WebP, light and dark). The hero has no screenshot; the
   first real screen appears at scene 8, where the story has earned it.

---

## 1. Visual direction

### 1.1 The idea in one paragraph

Message brokers are infrastructure people see at night: a queue that grows while nobody looks, a pair where
one node is live and one waits, a reader marker crawling along a partition. The page borrows nothing from
SaaS marketing. It borrows from road signage and night driving: a dark field, a channel of empty space
between two tinted walls, small reflective signs at each stop, one moving light. The sky lightens by a few
percent per scene until the close, where the road ends in the brand symbol at dawn. Panels beside the road
are drawn like the product's own surfaces (real tables, real buttons, the product's words), never like
mock dashboards built from grey rectangles.

What this page will not look like: a centred hero over a mesh gradient; three equal feature cards; purple
anything; a logo wall; glassmorphism; a fake browser window around screenshots; an eyebrow above every
heading; floating stat counters.

### 1.2 Palette

All pairs measured with the WCAG 2 formula (script in this session, values rounded down).

**Dark scheme (default when the system is dark)**

| Token | Name | Hex | Use | Contrast |
|---|---|---|---|---|
| `--sky-0` | Night | `#0b1418` | Background at the hero (brand Night) | base |
| `--sky-1` | Small hours | `#0f1a20` | Background, scenes 4 to 6 | |
| `--sky-2` | Pre-dawn | `#1a2632` | Background at the close | |
| `--wall` | Wall | `#1c2f37` | The two blocks either side of the road; screenshot mat | 1.34:1 on Night, decorative only (the road is read from its signs, see 1.6) |
| `--surface` | Panel | `#101d23` | Panels beside the road | |
| `--line` | Hairline | `rgb(228 238 240 / 0.10)` | Panel borders, table rules | |
| `--ink` | Paper | `#e4eef0` | Body and headings | 15.78:1 on Night, 13.01:1 on Pre-dawn |
| `--ink-2` | Fog | `#93a8ae` | Secondary text, captions, grey dots | 7.50:1 on Night, 6.18:1 on Pre-dawn |
| `--ink-3` | Haze | `#5b7178` | Idle (dashed) road, disabled control borders. Never text | 3.62:1 on Night (passes 3:1 for UI) |
| `--accent` | Glow | `#7ceaf5` | The dot, links, focus ring, the reader's own audit rows | 13.25:1 on Night, 10.93:1 on Pre-dawn |
| `--accent-fill` | Bright teal | `#22b8cf` | Filled primary button, hold fill (non-destructive) | Night text on it 7.83:1 |
| `--warn` | Amber | `#f0b54a` | Disk alarm band, the word "Disk alarm" | 10.12:1 on Night |
| `--crit` | Signal | `#ff9180` | Destructive hold border and fill | 8.53:1 on Night; fill text `#2a0b08` |

**Light scheme**

| Token | Name | Hex | Use | Contrast |
|---|---|---|---|---|
| `--sky-0` | Frost | `#f1f6f7` | Background at the hero (cool) | base |
| `--sky-1` | Morning | `#f4f7f4` | Scenes 4 to 6 | |
| `--sky-2` | Day | `#f6f7f2` | The close (a degree warmer, still not cream) | |
| `--wall` | Wall | `#d4e2e5` | Road blocks, screenshot mat | 1.22:1, decorative |
| `--surface` | Panel | `#ffffff` at 72% over the sky, solid fallback `#fbfdfd` | Panels | |
| `--line` | Hairline | `rgb(11 20 24 / 0.10)` | Borders | |
| `--ink` | Night | `#0b1418` | Text | 17.09:1 on Frost, 17.21:1 on Day |
| `--ink-2` | Slate | `#4a5e65` | Secondary text | 6.25:1 on Frost, 6.30:1 on Day |
| `--ink-3` | Mist | `#8aa0a6` | Idle road, disabled borders. Never text | measure: must reach 3:1 on Frost, darken to `#7d939a` if not |
| `--accent` | Teal | `#0b7285` | The dot, links, focus | 5.12:1 on Frost, 5.16:1 on Day |
| `--accent-fill` | Teal | `#0b7285` | Filled button | `#f4feff` text on it 5.44:1 |
| `--warn` | Dark amber | `#8a5a00` | Disk alarm | 5.48:1 on Day |
| `--crit` | Signal | `#b42318` | Destructive hold | 6.03:1 on Frost; fill text `#ffffff` |

Rules:

- The accent appears on the dot, links, focus, the primary button and the reader's own rows in the audit
  end card. Nowhere else. Panels are near-monochrome until something is wrong, as in the product.
- Status is never colour alone: "Disk alarm" is a word on a band; the hold says "delete" in its label.
- No pure `#000` or `#fff` as a background. White is allowed as text on Signal and inside the light
  panel only.
- Scheme follows VitePress' appearance switch (`html.dark`), which follows the system until the reader
  picks, and is the same switch the docs use. The old home's own `localStorage` key and inline script go.

### 1.3 Typography

Faces (already committed, OFL, `site/src/public/fonts/OFL.txt`):

- `atkinson-next.woff2` (34 KB). fc-query lists named instances from ExtraLight to Bold, so it carries
  the weight axis; declare it with `font-weight: 200 800`. Implementer check: confirm the axis range
  with `fc-query` or fontTools before relying on 650.
- `atkinson-mono.woff2` (18 KB), `font-weight: 200 800` likewise.

`@font-face` with `font-display: swap`, plus fallback faces (`Atkinson Fallback`: local Arial /
Helvetica with `size-adjust`, `ascent-override`, `descent-override`, `line-gap-override` computed
from the woff2 with `fontkit`-style metrics, or taken from the product's own fallback if `web/src`
already carries one, `grep -rn size-adjust web/src`). The fallback is what keeps CLS at 0.

Type scale (1440 / 390). Figures are `font-variant-numeric: tabular-nums` everywhere a number can change
or be compared. Identifiers (`QUOTE.REQUEST`, `rabbit@dispatch-2`) stay in Next, not Mono (ADR-0158:
Mono is 15 to 25% wider).

| Role | Face, weight | Size / line-height / tracking at 1440 | At 390 |
|---|---|---|---|
| Display (hero headline) | Next 650 | 76 / 0.98 / -0.028em | 46 / 1.0 |
| Scene headline (h2) | Next 600 | 46 / 1.06 / -0.02em | 30 / 1.1 |
| Section headline (h2, supporting sections) | Next 600 | 36 / 1.1 / -0.015em | 26 / 1.15 |
| Lead | Next 400 | 21 / 1.5 | 18 / 1.5 |
| Body | Next 400 | 17 / 1.6, max 62ch | 16 / 1.6 |
| Panel text | Next 400 | 15 / 1.45 | 14 / 1.45 |
| Panel figure | Next 500 tabular | 15 / 1.45 | 14 |
| Road sign | Next 600 | 14 / 1.25 / +0.01em, sentence case | 13 |
| Caption | Next 400, `--ink-2` | 13 / 1.45 | 13 |
| Code, query, command | Mono 400 | 15 / 1.6 | 13.5 / 1.6, horizontal scroll inside its block |

Rules: sentence case everywhere; no all-caps labels; no tracked-out eyebrows except the single hero line
(which is sentence case too); emphasis inside a headline is never used. The headline is the type treatment:
three two-word lines stacked like signs on a gantry.

### 1.4 Grid and spacing

- Content box: `max-width: 1280px`, inline padding `clamp(20px, 4vw, 64px)`.
- Desktop: 12 columns, 24 px gutters. The road owns a **lane** (see 1.6). Copy and panels sit either side.
- 390: one column, a 24 px road rail on the inline-start edge (x = 20 px), copy starts at 56 px.
- Spacing scale (px): 4, 8, 12, 16, 24, 32, 48, 64, 96, 128, 192. Scenes are `min-height: 100svh` with
  `padding-block: 128px` at 1440, 96 px at 390. Supporting sections use 128 / 64.
- Breakpoints: 720 px (rail layout below it), 1024 px (two-column scene layout from here), 1280 px.
- Logical properties only (`inline-start`, `block-end`), per the repo's non-negotiable 8.

### 1.5 Radii, elevation, iconography

Radius rule, applied everywhere:

- **On the road, pills.** Service pills (`checkout`, `warehouse`), road signs, chips, buttons:
  `border-radius: 999px`. They are things the road passes through.
- **Beside the road, 12 px.** Panels, the confirmation card, code blocks, screenshot frames.
- **The road itself follows the brand.** Bend inner radius = road width, outer = 2x road width.
- Inputs inside panels: 8 px (the only exception, and only inside a 12 px panel).

Elevation: dark has no shadows; a panel is `--surface` with a 1 px `--line` border and a 1 px top inner
highlight `inset 0 1px 0 rgb(228 238 240 / 0.04)`. Light: `0 1px 0 rgb(11 20 24 / 0.04),
0 16px 40px -20px rgb(11 114 133 / 0.22)` (shadow tinted toward the accent, never grey).
z-index scale, one file: sky 0, road 1, panels 2, pinned scene 3, header 10, skip link 20.

Iconography: **none.** Every control is a word (`Copy`, `GitHub`, `Install`). The theme toggle reuses
VitePress' own `VPSwitchAppearance` so its icon is the docs' icon. Arrows in links are not used.

### 1.6 The road (the one bold device)

- Width `--road: 28px` at 1440, `20px` at 390. Walls are `--wall` blocks `3 x --road` wide on each side
  at desktop, `2px` at 390 (the rail is just the channel edges).
- Drawn per scene as an inline SVG **segment** that starts at the top edge and ends at the bottom edge of
  its scene at a declared lane, so nine segments of different heights stitch into one continuous road.
  Implementation: a `<mask>` with a white rect and the road path stroked black at `--road`; the walls
  are a rect filled `--wall` under that mask. The road shows the sky; it is never painted.
- Lanes at desktop (percent of the content box): **A = 58%**, **B = 42%**, **H = 78%** (hero only).
  Segment changes lane with one S-bend (two arcs at centre-line radius `1.5 x --road`).
- **The dot** is a 12 px circle in `--accent`, with a 2 px ring of the current sky colour so it reads
  over walls. It rides the segment's path with `offset-path: path(...)`; its `offset-distance` is
  scroll-linked. Each segment has its own dot; only one is visible at a time (opacity 0 outside its
  scene's `entry 100%` to `exit 0%` range), so the hand-off is invisible.
- **Grey dots** (other messages) are 8 px `--ink-2` at 70% opacity. Ours is larger and is the only
  coloured mark. The difference is size and colour, never colour alone.
- **Signs** stand beside the road at each stop: a pill plate, `--surface` fill, 1 px `--line`, the
  road-sign type style. "Stop 1" on the first line, "Kafka, events" on the second. These replace the
  story's eyebrow labels, so the page carries one eyebrow (the hero), not four.
- **Idle road** (the skipped-hold branch): the remainder of the road after scene 7 gets a dashed
  `--ink-3` centre line, 4 / 8 dash, and no dot.

### 1.7 How product screenshots are framed

- Always 16:10 (`aspect-ratio: 16 / 10` on the frame, image `width="1600" height="1000"`), WebP.
- Frame: 12 px radius, 1 px `--line`, sitting on a 10 px **mat** of `--wall` (the frame is cut into
  the wall as the road is). No fake browser chrome, no device mockup, no tilt, no reflection.
- Light and dark captures both exist; the frame shows the one matching `html.dark` (two `<img>`, the
  hidden one `display: none` and `loading="lazy"` so it is never fetched).
- Caption under the frame, outside it, in the caption style. Never a pill or label on the image.
- Callouts (scene 8 only): numbered markers are justified because they key the shot to an ordered list
  below it. Marker: 24 px pill, 1.5 px `--accent` outline, `--surface` fill, number in Next 600,
  positioned by percentage coordinates; the list under the shot carries the text, so the marker is never
  the only carrier.

---

## 2. Page architecture

Order: header, 1 Departure (hero), support strip, 2 Written, 3 In line, 4 Closed gate, 5 No reply,
6 Found, 7 Your hand on it, 8 Arrival and pull-back, 9 Someone else on the road, A Real screens,
B Three systems, C Four rules, D The short list of no, E Also there, Close, Footer.

Layout families used (so no two adjacent sections share one): split with road lane (2, 4, 5), lane plus
queue strip (3), centred stage with dimmed road (6), card beside road with table below (7), pinned
full-bleed (8), narrow column card (9), tabbed full-width media (A), three text columns (B), ordered
two-by-two (C), two-column grouped list (D), inline link run (E), centred finale (Close).

Copy is the story's, verbatim, unless section 9 changes it. Placement only is given here.

### Header (sticky, 64 px)

```
1440
+----------------------------------------------------------------------------------------------+
| [Rahdar lockup, 24px tall]                    Guide   Reference   GitHub   [◐]   ( Install ) |
+----------------------------------------------------------------------------------------------+
390
+--------------------------------------+
| [lockup]            Guide  ( Install )|
+--------------------------------------+
```

- Transparent over Night until the hero's headline leaves the viewport, then `--sky-0` at 86% with
  `backdrop-filter: blur(12px)` and a bottom hairline (solid fallback without backdrop-filter). Driven
  by a scroll timeline on the header itself (`animation-timeline: scroll(root)`, range 0 to 240 px).
- Lockup: `brand/rahdar-horizontal-light.svg` / `-dark.svg`, copied by `prepare-docs` to
  `src/public/brand/`. Never retyped.
- `Install` jumps to `#install` (the close). It is the page's single "install" intent; the hero's
  secondary action uses the same label.
- A visually hidden `Skip to install` link is the first focusable element.

### 1. Departure (hero)

```
1440 (viewport 1440x900)
+----------------------------------------------------------------------------------------------+
| col 1-6                                                   | col 8-12                         |
|                                                           |        ( checkout )●             |
|  Open source, Apache-2.0                                  |              ||                  |
|                                                           |              ||  Kafka           |
|  One message.                                             |              ||                  |
|  Three brokers.                                           |              \__                 |
|  Follow it.                                               |                  ||  RabbitMQ    |
|                                                           |                  ||              |
|  Rahdar is an operations console for Apache Kafka®,       |                  ||  Artemis     |
|  RabbitMQ and Apache ActiveMQ® Artemis. Every number      |                  ||              |
|  says how sure it is. Nothing destructive runs before     |                  ||              |
|  you have seen what it will do.                           |          Made-up names.          |
|                                                           |          Real behaviour.         |
|  ( Follow order 48213 )   Install it                      |                  ||              |
+----------------------------------------------------------------------------------------------+
   support strip: Apache Kafka® 2.8+     RabbitMQ 3.13+     Apache ActiveMQ® Artemis 2.33.0+

390
+--------------------------------------+
|| Open source, Apache-2.0             |
||                                     |
|| One message.                        |
|| Three brokers.                      |
|| Follow it.                          |
||                                     |
|| Rahdar is an operations console ... |
||                                     |
|| ( Follow order 48213 )              |
|| Install it                          |
|●  checkout                           |
+--------------------------------------+
```

- Copy block: vertically centred at 44% of the viewport (slightly high), `padding-top` capped at 96 px.
- Road: starts at lane H inside a `checkout` pill at 22% from the top, bends once to lane A, leaves the
  bottom. The three waypoints are road-sign plates beside the road, not text floating in space.
- The story's footnote ("The clusters, names and numbers in this story are made up. The behaviour is not.")
  becomes the road's illustration caption, set under the road in the caption style: first line "Made-up
  names. Real behaviour." (microcopy 10), with the full sentence as its `title` and in the SR label.
- Support strip: a 56 px band right under the hero, outside it, three items separated by 48 px of space
  (no middle dots), in Fog, tabular. On 390 it wraps to three lines.
- Primary: `Follow order 48213` (filled, accent-fill). Secondary: `Install it` as a text link. Labels
  fit one line at every width down to 320.

### 2. Written (Kafka)

```
1440
+----------------------------------------------------------------------------------------------+
| col 1-5: copy                  | lane A: road enters    | col 8-12: topic browse panel       |
|                                |  [Stop 1 / Kafka,      | orders    Partition 4              |
| It lands on partition 4,       |   events]              | +--------------------------------+ |
| offset 81,204,116.             |  ═══ p0 ════════       | | Offset      Key    Time        | |
|                                |  ═══ p1 ══════         | | 81,204,114  48207  01:58:51    | |
| Browse a topic by partition,   |  ═══ p2 ═════════      | | 81,204,115  48211  01:58:52    | |
| offset or time. Rahdar reads   |  ═══ p3 ═══════        | |▌81,204,116  48213  01:58:52  ◀ | |
| without joining a consumer     |  ═══ p4 ══════════●    | +--------------------------------+ |
| group, so looking changes      |  ═══ p5 ══════         |                                    |
| nothing.                       |                        |                                    |
| Kafka in Rahdar                |                        |                                    |
+----------------------------------------------------------------------------------------------+
```

- Six partition lanes are thin 4 px strokes, `--ink-3`, each a different log length, drawn across the
  road lane and the panel gap. The road widens into them (the walls part) and narrows back to lane A
  after p4. Our dot drops into lane 4 at its end.
- Panel: a real `<table>` (caption visually hidden: "Records on orders, partition 4"). The selected row
  has a 3 px accent bar at its inline-start edge plus `aria-current="true"`; the bar is the redundant
  cue, the bold weight is the primary one. Two neighbouring rows are illustrative context; their keys
  and times are made up and consistent.
- 390: panel moves under the copy at full width; the lanes shrink to a 6-line glyph beside the rail.

### 3. In line (Kafka lag)

```
1440
+----------------------------------------------------------------------------------------------+
|  It is 12,480th in line. Roughly.                                     (copy, col 1-6)        |
|  Kafka lag is the gap between where a group committed ...                                     |
|                                                                                              |
|  p4  ──[fulfilment]▶ ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ● ●  ◉ (ours)        |
|      full-width queue strip, the road runs along it at lane A                                  |
|                                                                                              |
|  +-------------------------------------------+   +----------------------------------------+   |
|  | Partition  Committed     End          Lag  |   | ( Move this record )  disabled         |   |
|  | 4          81,191,637  81,204,117  ≈ 12,480|   | Unavailable: a Kafka record is         |   |
|  | Updated 4 s ago                            |   | immutable and shared by every reader.  |   |
|  +-------------------------------------------+   +----------------------------------------+   |
|  You cannot jump the queue. The console says so instead of hiding the button.                 |
+----------------------------------------------------------------------------------------------+
```

- The queue strip is the only full-bleed horizontal element on the page: 28 grey dots stand for
  12,479 (a caption "Each dot is about 450 records" keeps the chart honest, dataviz rule). The reader
  marker is a short accent-outlined pill labelled `fulfilment`.
- The disabled control is a real `<button disabled>` with the reason as visible text next to it and
  `aria-describedby` pointing at it; the reason is also reachable without hover (it is just text).
- 390: the strip becomes vertical along the rail (dots stacked down the rail, the marker moving down).

### 4. The closed gate (RabbitMQ)

```
1440
+----------------------------------------------------------------------------------------------+
| col 1-5: copy                     | lane B          | col 8-12: three node boxes             |
| One node is out of disk.          | [Stop 2 /       |  +-----------------+ rabbit@dispatch-1 |
| Every publisher waits.            |  RabbitMQ,      |  | Running         | Memory: Not rep.  |
|                                   |  dispatch]      |  +-----------------+                   |
| A memory or disk alarm on any ... |  ● ● ● ●        |  +=================+ rabbit@dispatch-2 |
|                                   | ━━━━━━━━━━━━━   |  | Disk alarm      | (amber band)      |
| Freeing the disk happens in your  |  shipments      |  +=================+                   |
| deployment. Rahdar tells you      |                 |  +-----------------+ rabbit@dispatch-3 |
| which disk, so you stop looking   |                 |  | Running         |                   |
| at the other two.                 |                 |  +-----------------+                   |
| RabbitMQ in Rahdar                |                 |                                        |
+----------------------------------------------------------------------------------------------+
```

- The road moves to lane B with one S-bend between scenes 3 and 4.
- The barrier is a bar across the road at the `shipments` sign: `--warn` 4 px stripe on `--surface`,
  with the word "Blocked" in road-sign type beside it (colour is not the carrier).
- Node boxes: 12 px panels, the alarmed one has a 6 px `--warn` band on its inline-start edge and the
  state word in `--warn` weight 600. "Not reported" is set upright in Fog, styled as a value, never as an empty
  cell or a 0.
- Honest line: body style, Fog, a 2 px `--line` rule on its inline-start edge.

### 5. No reply (Artemis)

```
1440
+----------------------------------------------------------------------------------------------+
| col 1-5: copy                       | the loop at lane A to H              | pair chip (top) |
| It asked a question.                |  [Stop 3 / Artemis, quotes-ha]        | artemis-a Backup|
| Nothing came back.                  |   out ════════● ● ● ● ●  ╮            | artemis-b Live  |
|                                     |                          │ QUOTE.REQUEST               |
| On an address you trace, ...        |   back ───────────────── ╯  (empty)   |  ◔ 2 s          |
|                                     |                                                         |
| 48213   Unanswered   expected within 2 s   (trace row)                                         |
| Matched exactly because capture is on ... (footnote)                                          |
|                                                                                              |
| Flow strip, full content width:                                                              |
| ( shipping ) ── QUOTE.REQUEST ──▶ [ QUOTE.REQUEST  ██████████ 413 waiting, oldest from 01:12 ]  |
|                                     ──▶ ( quote-service )                                    |
|                                     The other 412 predate the order. Nobody was looking.     |
| Flow    Message capture                                                                      |
+----------------------------------------------------------------------------------------------+
```

- The road forks: an out-lane (the road) and a return lane (a second, narrower channel, `0.6 x --road`).
  The return lane stays empty through this scene; it carries the reply dot in scene 7.
- Timer arc: a 28 px ring, `--ink-3` track is not drawn (no filled tracks), the arc stroke in `--ink-2`,
  label "2 s" beside it. When it stops, the label reads "2 s, no reply".
- The backlog bar on the box has no background track: just a bar whose length is the backlog against the
  box width, with its value as text. The aside sits under the label in Fog.
- Pair chip: a small two-row pill-ended chip at the scene's top inline-end corner; "Asked of each node,
  never read from configuration." is its caption.

### 6. Found (SQL console)

```
1440
+----------------------------------------------------------------------------------------------+
|                    (road continues behind at 30% opacity, grey dots visible)                  |
|                          Ask for it by name.          (centred above the stage)               |
|          +--------------------------------------------------------------------+               |
|          | SELECT * FROM "QUOTE.*" WHERE props.orderId = '48213' LIMIT 50      |               |
|          | Pushdown: the broker filters. No scan.                             |               |
|          |--------------------------------------------------------------------|               |
|          | QUOTE.REQUEST   artemis-b   1 row                                   |               |
|          +--------------------------------------------------------------------+               |
|          Read-only SQL over live messages. ... (body under the panel, 62ch)                   |
|          SQL console                                                                          |
+----------------------------------------------------------------------------------------------+
```

- The only centred scene: the console is the stage. Panel width 8 columns. Query in Mono with SQL
  keywords in `--ink` 600 and literals in `--accent` (the only place accent touches text that is not a
  link, because the literal is our order).
- 390: the query wraps at `WHERE` and `LIMIT` (manual line breaks in a `<pre>`, never mid-token).

### 7. Your hand on it

```
1440
+----------------------------------------------------------------------------------------------+
| col 1-5: copy                  | lane A                 | col 8-12: confirmation card        |
| Nothing is deleted until you   |  ● ● ● ● ● ● ◉         | Selector  [ replay = true       ]  |
| have seen what goes.           |  (column ahead of us)  | Dry run: delete from QUOTE.REQUEST |
|                                |  return lane (empty)   |  ≈ 412 messages match              |
| Every destructive call can run |                        |  on artemis-b                      |
| as a dry run ...               |                        |  Order 48213 does not match        |
|                                |                        |  Nothing has run yet.              |
|                                |                        | The count is the broker's, at this |
|                                |                        | moment. This cannot be undone.     |
|                                |                        | [ Hold to delete 412 messages    ] |
|                                |                        | Press and hold. Space or Enter ... |
+----------------------------------------------------------------------------------------------+
| Audit table, col 1-12:  When  Who  What  Where  Outcome   (header only until the hold)         |
+----------------------------------------------------------------------------------------------+
```

- The card is the product's danger dialog, redrawn in the page: selector input is read-only and shows
  `replay = true`; the preview block is a definition list; the hold button is full card width, 52 px,
  pill radius, `--crit` border and label.
- Audit table: a real `<table>`, five columns, rows appear after the hold. "you" and the two rows the
  reader caused carry a 3 px accent bar (their own actions); the third, greyed non-row is set in Haze
  italic with "Not Rahdar's to record. It is in the trace." Keep it (see 9).
- The skipped state replaces the card's hint with "Still 413th in QUOTE.REQUEST. You did not hold." and
  a `Go back and hold` link that scrolls to the card and focuses the button.

### 8. Arrival and the pull-back

```
1440, pinned for 80vh of scroll
+----------------------------------------------------------------------------------------------+
|                         ( warehouse )●  Order 48213, delivered to warehouse                  |
|                                                                                              |
|      That was one message. You have a few billion.        (headline, col 2-8, top third)      |
|                                                                                              |
|   +----------- 16:10 Dashboard capture, col 2-11, on its mat -------------------------+      |
|   |  (1)                                (2)                                            |      |
|   |                                                                                    |      |
|   |                     (3)                                                            |      |
|   +------------------------------------------------------------------------------------+      |
|   1 Needs attention: alerts firing, unreachable, degraded, approvals waiting                  |
|   2 Exact or estimate, stated on every total                                                  |
|   3 A cluster that could not be read is named, not skipped                                    |
|   Body paragraph (62ch)                    The Dashboard                                      |
+----------------------------------------------------------------------------------------------+
390 and reduced motion: no pin. Arrival line, headline, shot, list, body, link, stacked.
```

- The pill text uses a comma, not a middle dot: "Order 48213, delivered to warehouse".
- The threads: 36 thin roads (1.5 px, `--ink-3` at 40%) generated in code from a seeded function so
  the SVG is deterministic across SSR and client. Our road is the 19th, drawn at full width.

### 9. Someone else on the road (assistant)

```
1440
+----------------------------------------------------------------------------------------------+
|  col 2-6: headline + body                    | col 8-11: transcript card (narrow, 420px)      |
|  An assistant can drive it.                  |  > diagnose quotes-ha, QUOTE.REQUEST           |
|  Same grants, same gate.                     |    413 waiting, 1 consumer, oldest from 01:12  |
|                                              |  > message_action delete, dry run              |
|  Rahdar is an MCP server. ...                |    ≈ 412 match on artemis-b. Nothing ran.      |
|  The MCP server                              |  > message_action delete, confirm ...          |
|                                              |    [ Held for approval ] Waiting for a person. |
+----------------------------------------------------------------------------------------------+
```

- The road runs at lane B, thin, past this scene. Transcript in Mono, call lines `--ink`, results
  `--ink-2`. "Held for approval" is a pill chip with a 1.5 px `--warn` outline (a held state, not an
  error).

### A. Real screens

```
1440
+----------------------------------------------------------------------------------------------+
|  Nothing above was staged, except the order.                                                  |
|  [Dashboard] [Kafka group lag] [RabbitMQ topology] [Artemis topology] [Flow] [SQL console]    |
|  +--------------------------- 16:10 frame on its mat, col 1-12 --------------------------+    |
|  |                                                                                        |    |
|  +----------------------------------------------------------------------------------------+    |
|  Captured from a running estate with traffic.     (caption, plus the tab's own one-liner)    |
+----------------------------------------------------------------------------------------------+
390: tabs become a horizontally scrolling pill row with scroll-snap; frame full width.
```

- A proper ARIA tabs widget (`role="tablist"`, arrow keys, Home/End, roving tabindex). Changing tab
  crossfades the image (opacity 180 ms ease-out, the old one blurred 2 px while it leaves). Tab labels
  are pills; the active one is `--accent` text on `--surface` with a 1.5 px accent outline.
- Every `<img>` has `width="1600" height="1000"` and specific alt text written per capture.

### B. Three systems

Three text columns at 1440 (col 1-4, 5-8, 9-12), each headed by the system name at h3, a version line in
Fog tabular, a short paragraph, then two links (its guide, Supported versions). No logos. The OpenBroker
line sits under the three columns, full width, Fog. At 390 the columns stack with 48 px between.

### C. Four rules

A two-by-two grid at 1440, each cell a numbered rule (numbers justified: the story calls them four rules,
and they are referenced by number in the docs' architecture text). The number is set large (Next 300,
64 px, `--ink-3`), the rule's title at h3, one sentence. Cell backgrounds alternate `--surface` and the
sky so the grid has rhythm (bento background diversity). 390: one column.

### D. The short list of no

Two columns at 1440, grouped into three chunks with one soft divider each: "Numbers and controls"
(not 0, not hidden), "Brokers" (Kafka record, group with members, RabbitMQ classic/quorum browse, stream
backlog, recreated resource, oversized query), "Your deployment" (disk, consumers, brokers, schema
before stable). Each line starts with the verb phrase in 600 weight. No bullets, no hairline under each
row.

### E. Also there

One paragraph of inline links separated by commas, wrapping naturally. Not a grid.

### Close

```
1440
+----------------------------------------------------------------------------------------------+
|                            (road's last bend ends in the brand symbol, 160px)                 |
|                              Put your own clusters on the road.                               |
|                      Rahdar and its Postgres, from the published image. ...                   |
|          +--------------------------------------------------------------------+               |
|          | base=https://raw.githubusercontent.com/sudoitir/rahdar/...  [Copy] |               |
|          | ... (all nine lines, verbatim from README.md)                      |               |
|          +--------------------------------------------------------------------+               |
|          Open http://localhost:8080 and sign in as admin. ...                                 |
|          Minimum 2 vCPU and 2 GB for Rahdar, the same for PostgreSQL 18.                      |
|          ( Star on GitHub )   Quickstart, step by step   Follow it again                      |
|          [skipped only] Order 48213 is still waiting. Go back and hold.                       |
+----------------------------------------------------------------------------------------------+
```

- `id="install"`, `tabindex="-1"` so the header's Install moves focus here.
- The symbol is built from the brand path, split into its two subpaths (the two blocks), `fill:
  currentColor` in `--ink`. It is the only large appearance of the mark.
- Code block: Mono 15, horizontal scroll inside the block at every width, never wrapping a command.
  `Copy` is a pill button pinned to the block's top inline-end corner.

### Footer

Two rows. Row 1: Docs, GitHub, Releases, Verify releases, Licence (Apache-2.0), as a single line of
links. Row 2: both trademark paragraphs from `NOTICE` verbatim, Fog, 13 px, max 80ch, then
"Illustrations are drawn in the page. Screenshots are captured from a running estate."

---

## 3. Motion system

### 3.1 Tokens (`theme/home/tokens.css`)

```css
--ease-out: cubic-bezier(0.23, 1, 0.32, 1);      /* entries, reveals, settle */
--ease-in-out: cubic-bezier(0.77, 0, 0.175, 1);  /* things moving on screen: dot hops, barrier, blocks */
--ease-drawer: cubic-bezier(0.32, 0.72, 0, 1);   /* the pull-back's screenshot settle (IO fallback) */
--dur-press: 140ms;   --dur-fast: 180ms;  --dur-ui: 240ms;  --dur-scene: 400ms;  --dur-travel: 600ms;
--hold: 1500ms;       /* ADR-0186; part of the control, kept under reduced motion */
--stagger: 60ms;
```

Scroll-linked animations use `linear` timing: the reader's scroll is the easing. Stops are made with flat
keyframe stretches (the dot holds still across a range of scroll), not with curves. No `ease-in` anywhere
(the story asked for ease-in on the barrier; it uses `--ease-in-out` instead so it still feels heavy but
answers at once). Nothing bounces. Only `transform`, `opacity`, `offset-distance` and `clip-path`
animate; `clip-path` only on the hold fill and the query reveal.

### 3.2 Three tiers, chosen once at start-up

`theme/home/motion.ts` sets `data-motion` on the home root before the first frame (in `onMounted`,
synchronously; SSR renders the reduced tier so a no-JS page is complete):

| Tier | Condition | What runs |
|---|---|---|
| `timeline` | `CSS.supports('animation-timeline: view()')` and no reduced motion | CSS scroll-driven animations; WAAPI only for timed beats |
| `io` | No timeline support, no reduced motion | Each scene plays its "arrive" sequence once on entry with WAAPI; the dot jumps to the scene's stop with one `--dur-travel` hop |
| `still` | `prefers-reduced-motion: reduce`, or JS off | The designed static page (3.5). Hold keeps 1500 ms |

A `matchMedia('(prefers-reduced-motion: reduce)')` change listener switches tiers live (to `still`
immediately; back to `io`/`timeline` on the next scene entry).

CSS in the timeline tier is wrapped in
`@supports (animation-timeline: view()) { @media (prefers-reduced-motion: no-preference) { ... } }`
and keyed off `[data-motion="timeline"]`, so a browser that half-supports it falls to `io`.

### 3.3 Global choreography

- **Sky.** `Sky.vue` is a `position: fixed` layer with three stacked full-viewport divs (sky-0, sky-1,
  sky-2). Their opacity is driven by `animation-timeline: scroll(root)`: sky-1 fades in over 25 to 45% of
  the page, sky-2 over 70 to 92%. Opacity on fixed layers is compositor-only, no repaint per frame. In
  `io` the sky changes per scene entry with a 400 ms opacity crossfade. In `still` there is no fixed
  layer: each section paints its own background token (stepped tones).
- **Dot per segment.** `offset-distance` keyframes per scene, `animation-timeline: view()` of the
  scene, `animation-range: entry 0% exit 100%`. Each scene declares its stop as a keyframe plateau.
  Example for scene 2 (stop at 62% of the path, held from 40% to 75% of the range):
  ```css
  @keyframes s2-dot { 0% {offset-distance:0%} 40% {offset-distance:62%} 75% {offset-distance:62%} 100% {offset-distance:100%} }
  ```
- **Text reveals.** Each scene's headline lines rise 12 px and fade in, `--dur-scene`, `--ease-out`,
  `--stagger` between lines, triggered by `view()` with `animation-range: entry 20% entry 60%` and
  `animation-fill-mode: both`. Body and panels follow at +120 ms. That is the one generic reveal on the
  page; every other motion is specific to its scene.
- **Interruption.** Scroll-linked motion is reversible by nature. Timed beats (typing, timer arc, audit
  rows, transcript lines) are WAAPI animations kept in a per-scene list; when the scene leaves the
  viewport before they end, they `finish()` instantly, so a reader who scrolls back sees the end state,
  never a half-typed query. They never replay.

### 3.4 Per scene

Durations in ms. "Range" is the `view()` animation range of that scene unless stated.

| Scene | What moves | Trigger | Duration, easing | Stagger / notes | `io` tier |
|---|---|---|---|---|---|
| Header | Background and hairline appear | `scroll(root)` 0 to 240 px | linear | | toggled by IO on the hero headline, 180 ms ease-out |
| 1 Departure | The two road blocks part 8 px to open the channel | page load | 400, ease-out | | same |
| 1 | Headline lines rise 12 px and fade in | load, after fonts or 300 ms | 400, ease-out | 60 per line; lead +120, actions +180 | same |
| 1 | Dot pulses once: a ring scales 1 to 2.4, opacity 0.5 to 0 | after headline | 600, ease-out | once, never loops | same |
| 1 | Dot leaves the pill, pill label dims to Fog | first 15% of page scroll | linear | | on first scroll, 600 ease-in-out |
| 2 Written | Partition lanes draw from the inline-start (`scaleX` 0 to 1, origin start) | range entry 10% to contain 20% | linear | 40 per lane offset | 400 ease-out, 40 stagger |
| 2 | Dot settles at the end of lane 4 | plateau at 40 to 75% | linear | | 600 ease-in-out hop |
| 2 | Selected row bar and weight | dot reaches its plateau (CSS: same range, 120 ms of scroll later) | 180, ease-out | | +120 after the hop |
| 3 In line | "≈" fades in, then the number | entry | 150 then 180, ease-out | number +150 | same |
| 3 | Reader marker advances along the strip, grey dots it passes fade to 0 | range contain 0% to 70% | linear | each dot's fade keyed to marker position (`--i` per dot) | marker jumps to our dot, 600 ease-in-out; dots fade 12 stagger |
| 3 | Dot leaves the lane | range exit | linear | | n/a |
| 4 Closed gate | Barrier lowers (`translateY(-100%)` to 0 inside a clip) | range crossing 50% of viewport (`contain 0%` to `contain 10%`) | 240 feel, ease-in-out | waiting dots close up, 40 apart | IO at 50%: 240 ease-in-out |
| 4 | Band clears, label crossfades to "Running", barrier lifts, dots release | range contain 60% to contain 80% | linear | dots 60 apart | second IO at 85%: 400 ease-out, 60 stagger |
| 5 No reply | Dot runs the out-lane and stops behind the column | plateau 45 to 80% | linear | | 600 hop |
| 5 | Timer arc fills | WAAPI when the dot plateau starts (view range event via `IntersectionObserver` on a sentinel at the stop) | 2000, linear (time is constant motion) | once | same |
| 5 | Trace row, then aside | after arc ends | 240 ease-out; aside +300 | | same |
| 6 Found | Road layer dims to 30% | range entry | linear | | 240 ease-out |
| 6 | Query types itself: `clip-path: inset(0 calc(100% - var(--n) * 1ch) 0 0)` with `steps(64)` | on entry (WAAPI) | 64 chars at 28/s = 2290, steps | Mono makes `ch` exact | same |
| 6 | Cost line fades in; result row rises 6 px and fades in | after typing | 200 delay then 240 ease-out; row +120 | | same |
| 6 | Our dot returns to full opacity with one ring pulse | with the row | 600 ease-out | once | same |
| 7 Hold | See 3.6 | | | | same |
| 8 Arrival | Pinned pull-back: road group `scale(1)` to `scale(0.2)` from the dot's position; threads fade in 0 to 0.6 then out; screenshot opacity 0 to 1 and `scale(1.04)` to 1 | `view-timeline` on the 180vh tall wrapper, `animation-range: contain 0% contain 100%` | linear | callouts at 33, 55, 75% of the pin, each 180 ease-out | no pin: arrival line, then screenshot fades in 400 `--ease-drawer`, callouts 60 stagger |
| 9 Assistant | Transcript lines reveal | entry | 240 ease-out | 120 per line | same |
| 9 | "Held for approval" chip settles: `translateY(-1px)` to 0 | after last line | 180 ease-out | | same |
| A Screens | Tab crossfade | click / arrow key | 180 ease-out, old image blur 2 px | interruptible (transition, not keyframes) | same |
| Close | Symbol's two blocks close 8 px to rest (reverse of the hero) | range entry 30% to contain 30% | linear | | 400 ease-out |
| Close | `Copy` to `Copied` | click | label swap with 180 ms blur crossfade; back after 1500 | | same |
| Buttons | Press | `:active` | `scale(0.97)`, 140 ease-out | hover lift only under `(hover: hover) and (pointer: fine)` | same |

### 3.5 Reduced motion: the still page

Designed, not stripped. Each scene renders its "end of the stop" frame:

1. Road open, dot resting on the `checkout` pill.
2. Lanes drawn, dot at the end of lane 4, row highlighted.
3. Marker drawn at our dot, grey dots ahead of the marker shown dimmed, table static.
4. Two stills side by side, captioned "Alarm raised" and "Alarm cleared" (two small node-and-barrier
   drawings, the same component rendered twice with a `state` prop).
5. Dot at the back of the column, arc full and labelled "2 s, no reply", all labels shown.
6. Query, cost line and row present; dot lit.
7. The card as designed; the hold keeps 1500 ms; the fill is replaced by a numeric readout
   "0.6 s of 1.5 s" updated every 100 ms (`aria-hidden`; the live region announces only the outcome).
   On success the column is shown removed and the reply dot drawn in the return lane, without travel.
8. No pin, no zoom: arrival line, headline, screenshot, callouts all shown.
9. All transcript lines shown.

Opacity crossfades of 150 ms remain for state changes the reader caused (hold outcome, tab change, Copy),
because they aid comprehension and do not move anything.

### 3.6 The hold (scene 7)

`HoldButton.vue`, a real `<button type="button">`.

- Visual: the label, and an `aria-hidden` fill layer (a second copy of the label on `--crit`) revealed
  by `clip-path: inset(0 100% 0 0)` to `inset(0 0 0 0)`, mirrored in RTL by `inset(0 0 0 100%)`.
- Press: `pointerdown` (primary button only, `setPointerCapture`), or `keydown` Space/Enter with
  `event.repeat` ignored. Starts a WAAPI animation on the fill, 1500 ms, `linear`, `fill: forwards`.
  The button also gets `scale(0.97)` while held. Hint changes to "Keep holding…".
- Release before the end (`pointerup`, `pointercancel`, `lostpointercapture`, `keyup`, `blur`):
  `animation.reverse()` with `playbackRate = -10` so it drains in at most 150 ms; the live region says
  "Released. Nothing ran." Slow where the reader decides, fast where the system answers.
- Completion: `animation.finished` resolves only if not cancelled. Then: button disabled with the label
  "Succeeded: 412 deleted on artemis-b" (the story's "Succeeded · 412 deleted on artemis-b" without the
  dot), live region announces the same, and the sequence runs:
  1. grey column ahead of our dot fades out front to back, 12 ms apart, 180 ms each, ease-out;
  2. our dot travels to `quote-service`, 600 ms ease-in-out (WAAPI on `offset-distance`);
  3. a reply dot runs the return lane back, 600 ms ease-in-out;
  4. the small trace row appears: "48213, Answered, 184 ms", 240 ease-out;
  5. audit rows fill one at a time, 120 ms apart, each `translateY(6px)` to 0 and fade, 240 ease-out;
  6. scrolling resumes the road normally (nothing is scroll-locked at any point).
- Touch: `touch-action: none` and `user-select: none` on the button; `contextmenu` prevented on it so a
  long press does not open a menu.
- Focus stays on the button after completion (it is disabled, so move focus to the outcome text, which is
  `tabindex="-1"`, to avoid losing focus to `body`).

### 3.7 The story state

`useStory.ts` provides one reactive object to the page: `{ held: boolean, skipped: boolean }`, in memory
only (a reload restarts the story).

- `held` becomes true on hold completion.
- `skipped` becomes true when a sentinel at the bottom of scene 7 leaves the viewport upward
  (IntersectionObserver, `boundingClientRect.top < 0`) while `held` is false. It becomes false again on
  a later hold.
- Consumers: scene 7 (hint line, idle road), scene 8 (pill line), the close (extra line), the audit table
  (one row or two).
- SSR renders the held-agnostic default: the card unheld, scene 8 and the close in their neutral text
  ("Order 48213, delivered to warehouse" is not rendered until `held`; before it, the pill reads
  "Order 48213" alone), so no-JS readers never see a contradiction.

### 3.8 Performance budget

| Metric | Budget | How |
|---|---|---|
| LCP | under 1.8 s on a mid laptop, 4G | LCP element is the hero headline (text). Preload `atkinson-next.woff2` only; Mono loads on demand |
| CLS | 0 | Fallback font metrics; every image has width/height; panels have fixed min-heights for their end state; the header is fixed height; the skipped/held text swaps use reserved lines |
| INP | under 100 ms | The only handlers are hold, tabs, copy, CTA scroll |
| Home JS (own code) | 14 KB gzip max | Plain Vue SFCs, no library. VitePress' own runtime is shared with the docs and not counted |
| Home CSS | 18 KB gzip max | Scoped styles plus tokens |
| Images above the fold | 0 | Captures load lazily from scene 8 on |
| Fonts | 52 KB (existing two files) | No new font |
| Main thread per scroll frame | no script | Scroll motion is CSS; IO callbacks only toggle classes or start WAAPI |

Forbidden: `window.addEventListener('scroll')`, `requestAnimationFrame` loops reading `scrollY`,
animating `width`/`height`/`top`/`left`, any `will-change` left on after an animation ends.

### 3.9 Keyboard, focus, screen readers

- Skip link "Skip to install" first in the tab order.
- Focus ring: 2 px solid `--accent`, 3 px offset, on every interactive element, both schemes. Never
  removed.
- `Follow order 48213` scrolls to scene 2 (smooth unless reduced motion) and moves focus to scene 2's
  heading (`tabindex="-1"`, `focus({ preventScroll: true })` after the scroll starts).
- Each scene is `<section aria-labelledby="sN-h">`. The road segment SVG is `aria-hidden`; each scene
  has one visually hidden sentence that states what the drawing shows at its stop ("Order 48213 waits on
  partition 4 of orders, about 12,480th behind the group fulfilment."), so the story reads complete as
  text.
- Panels are real HTML: tables are `<table>` with `<caption>`, previews are `<dl>`, the transcript is an
  `<ol>`. Illustrative drawings carry "An illustration, drawn in the page." as a visible caption once per
  scene group (scenes 2 to 7), not on every drawing.
- Typing query: the full query is in the DOM from the start; the clip is visual only.
- One `aria-live="polite"` region on the page, inside the hold card. Nothing else announces.
- Heading order: one `h1` (hero), `h2` per scene and section, `h3` inside sections.

---

## 4. Components and files

### 4.1 Layout in the VitePress theme

The home is `site/src/index.md` with frontmatter `layout: road` (and `title`, `description`, a
`head` entry for `og:title`/`og:description`). The theme's `Layout.vue` renders `RoadHome` when
`frontmatter.layout === 'road'` and `DefaultTheme.Layout` otherwise. This is plain VitePress theming
(custom `Layout` in `theme/index.ts`), no plugin. Implementer check: confirm the custom-Layout pattern
and `useData()` against current VitePress 1.6 docs through ctx7 before writing it.

`site/src/public/index.html` is deleted (a file in `public/` would shadow the route).
`themeConfig.logoLink`'s `target: '_self'` stays (it is harmless and still avoids a client navigation
from docs to the home, which mounts a heavier page).

```
site/src/
  index.md                                   new: frontmatter only (layout: road)
  public/index.html                          deleted
  .vitepress/
    config.ts                                theme-color per scheme; head font preload; description
    theme/
      index.ts                               extends DefaultTheme; Layout = Layout.vue; imports styles
      Layout.vue                             road | default switch
      styles/
        fonts.css                            @font-face for Next and Mono + fallback faces
        tokens.css                           palette, type, spacing, radii, motion tokens (both schemes)
        docs.css                             replaces custom.css: VitePress var mapping + RTL rules kept
      home/
        RoadHome.vue                         page shell: SiteHeader, Sky, scenes, sections, SiteFooter; provides story state
        content.ts                           every string and link of the home, typed; the one place copy lives
        quickstart.ts                        the nine README lines (checked against README.md at build)
        motion.ts                            tier detection, finishOnLeave(), once(), reduced-motion listener
        useStory.ts                          held / skipped state (provide/inject)
        useScene.ts                          IO fallback: arrive(), sentinel(), registers timed beats
        road.ts                              path builder: segment(fromLane, toLane, height, stops) -> d string; seeded threads()
        chrome/
          SiteHeader.vue
          SiteFooter.vue
          Sky.vue
        road/
          RoadSegment.vue                    masked walls + dot on offset-path; props: from, to, height, stops, idle
          RoadSign.vue                       the stop plate
          ServicePill.vue                    checkout / quote-service / warehouse
          QueueDots.vue                      grey dot column or strip; props: count, orientation, ours index
        scenes/
          S1Departure.vue
          S2Written.vue
          S3InLine.vue
          S4ClosedGate.vue                   NodeBox rendered inline; state prop for the reduced-motion pair
          S5NoReply.vue
          S6Found.vue
          S7Hold.vue
          S8Arrival.vue
          S9Assistant.vue
        sections/
          RealScreens.vue
          ThreeSystems.vue
          FourRules.vue
          ShortListOfNo.vue
          AlsoThere.vue
          CloseInstall.vue
        parts/
          HoldButton.vue
          ShotFrame.vue                      16:10 frame on its mat; light/dark pair; optional callouts
          CodeBlock.vue                      pre + Copy button (navigator.clipboard, with a select-all fallback)
          Panel.vue                          the 12 px panel surface
site/scripts/
  prepare-docs.ts                            also copies brand/rahdar-horizontal-{light,dark}.svg to src/public/brand/
  check-home.ts                              new: every internal link in content.ts resolves to a page under src/; quickstart.ts lines appear verbatim in README.md; no http(s) origin outside the allowlist
site/package.json                            build: prepare-docs && check-home && vitepress build src
```

Twenty-odd small files, each with one job, rather than one 1,500-line component: the scenes are
independent and reviewable, and `content.ts` keeps copy reviewable without reading markup. No component
is generic beyond what two scenes share.

### 4.2 Docs refresh (light touch)

`docs.css` maps the tokens onto VitePress variables and changes nothing structural:

- `--vp-c-brand-1/2/3`: light `#0b7285` / `#0a6475` / `#095868`; dark `#7ceaf5` / `#5fdde9` /
  `#22b8cf`. `--vp-button-brand-bg`: light `#0b7285` with `#f4feff` text; dark `#22b8cf` with
  `#0b1418` text.
- Dark backgrounds move to the night family: `--vp-c-bg: #0b1418`, `--vp-c-bg-alt: #0f1a20`,
  `--vp-c-bg-soft: #13222a`, `--vp-c-divider: rgb(228 238 240 / 0.10)`. Light keeps VitePress' white
  page with `--vp-c-bg-alt: #f1f6f7` (Frost) for the sidebar.
- `--vp-font-family-base: 'Atkinson Hyperlegible Next', 'Atkinson Fallback', ui-sans-serif, system-ui,
  sans-serif`; `--vp-font-family-mono: 'Atkinson Hyperlegible Mono', ui-monospace, monospace`.
- The purple hero gradient variables go. The `/zh/` and `/fa/` homes keep `layout: home` with a solid
  `--vp-home-hero-name-color: var(--vp-c-brand-1)`.
- Docs screenshots get the same 12 px radius and hairline as the home's frames (mat omitted in docs).
- RTL rules from `custom.css` are kept unchanged. Persian still has no bundled face (open question 3).

### 4.3 Assets

**Product captures** (16:10, 1600x1000 WebP, light and dark, quality about 82, into `docs/img/home/`,
named `<id>-<scheme>.webp`). The build will have PNGs under this change's `captures/home/` and
`captures/readme/`; map them by id, converting with `cwebp -q 82 -resize 1600 1000` (or ImageMagick
if cwebp is missing). Implementer: confirm the exact PNG filenames in those folders; the ids below are
what the page needs.

| Page id | Used in | Source capture (expected) |
|---|---|---|
| `dashboard` | Scene 8, Screens tab 1 | the estate Dashboard (redesigned) |
| `kafka-group-lag` | Screens tab 2 | consumer group with per-partition lag opened |
| `rabbitmq-topology` | Screens tab 3 | RabbitMQ nodes, ideally one with an alarm |
| `artemis-topology` | Screens tab 4 | live/backup pair |
| `flow` | Screens tab 5 | Flow view of an address |
| `sql-console` | Screens tab 6 | a query with its cost line and results |

Scene 8 callout coordinates are set in `content.ts` as percentages, measured on the final capture.

**Drawn in code** (inline SVG or HTML, no image files): road segments and walls; dots and rings; six
partition lanes; queue strip / column; reader marker; three node boxes and the barrier; the fork, return
lane and timer arc; Flow strip; pair chip; the 36 threads of the pull-back; the brand symbol split into
its two blocks (from `brand/rahdar-symbol-currentcolor.svg`'s single path: subpath 1 `M0 90 ... Z`,
subpath 2 `M105 240 ... Z`). The SQL console, confirmation card, audit table and transcript are real
HTML, not drawings.

**Derived images** (taken from the built home, so they match it):

- `docs/img/story.webp`: the hero at a 1600x1000 viewport, dark scheme, 1x, for the README's "Why"
  section. It joins the 16:10 set (today 1600x900).
- `docs/img/og-image.png`: 1200x630, the hero's headline and road on Night, captured from a small
  `site/scripts/og.html` that imports `tokens.css` and the fonts (rendered once with Playwright, committed;
  not built in CI).
- README captures: `docs/img/readme/*` re-captured at 1600x1000 (`register-kafka` loses `fullPage`),
  so every README image is 16:10.

---

## 5. ADR to record

**ADR-0243 (renumber on rebase if taken): The site home follows one message down a road, built from
VitePress components.** Supersedes ADR-0217's story (one on-call night across Kafka and Artemis) and
ADR-0121's decision that the English home is one hand-written static file. The home now follows a single
illustrative order across Kafka, RabbitMQ and Artemis on a scroll-driven road drawn in the brand mark's
own geometry, and is built as Vue single-file components inside the VitePress theme, server-rendered at
build, sharing the docs' tokens, fonts and colour-scheme switch; its internal links and its copy of the
README quickstart are checked at build by `site/scripts/check-home.ts`. The rules of 0217 are kept: no
third-party origin of any kind (no CDN, font service or analytics, and any dependency is bundled from
npm), self-hosted OFL fonts, every scene a labelled illustration with every claim traceable to a guide, a
complete still page under `prefers-reduced-motion`, and the 1.5 s hold of ADR-0186 kept in every tier.
Motion is CSS scroll-driven animation with an IntersectionObserver and Web Animations fallback, and no
animation library. Product captures shown by the site and the README are one ratio, 16:10 at 1600x1000.
Consequences: the home costs VitePress' runtime (shared with the docs) where the static page cost none;
the old `localStorage` theme key is dropped for VitePress' own; ADR-0217 and ADR-0121 are marked
superseded with a link.

---

## 6. Build order (for the implementer)

1. Tokens, fonts, `docs.css`; check the docs in both schemes (contrast of links, buttons, code).
2. `Layout.vue`, `RoadHome.vue`, header, footer, `content.ts`, `check-home.ts`; delete
   `public/index.html`. Build passes with an empty story.
3. `road.ts` and `RoadSegment.vue` with the still tier only; stitch nine segments; verify continuity at
   1440 and 390.
4. Scenes 1 to 9 and sections A to F in the still tier (this is the reduced-motion page, finished first).
5. Hold and story state.
6. `timeline` tier per scene, then the `io` tier.
7. Captures, derived images, README grid, `zh`/`fa` tagline, ADR.

---

## 7. Finish line

```bash
cd site && npm ci && npm run build                     # prepare-docs, check-home and vitepress build all pass
test ! -e site/src/public/index.html
grep -rnoE 'https?://[^"'"'"' )]+' site/src/.vitepress/theme/home site/src/index.md \
  | grep -vE 'rahdar\.dev|github\.com/sudoitir|raw\.githubusercontent\.com/sudoitir|localhost:8080'   # prints nothing
grep -rniE 'coming next|3\.0 and later|—|–' site/src/.vitepress/theme/home   # prints nothing (no em or en dashes in copy)
for f in docs/img/home/*.webp docs/img/readme/*.webp docs/img/story.webp; do
  identify -format '%w x %h %f\n' "$f"; done | grep -v '^1600 x 1000'            # prints nothing
npx vitepress preview site/src --port 4180                                     # then the browser pass below
```

Browser pass (Chromium via Playwright, against the preview), each of 1440x900 and 390x844, light and dark,
reduced motion on and off, and once with `animation-timeline` disabled
(`--disable-blink-features=CSSScrollTimeline` or a forced `data-motion="io"`) for the fallback tier:

- zero requests to any origin other than the preview's;
- no horizontal scroll (`scrollWidth <= innerWidth`);
- axe-core with no serious or critical violations (injected from `node_modules`, not a CDN);
- CLS measured with a `PerformanceObserver` over a full scroll: 0;
- the hold completes by mouse, by touch emulation and by keyboard (Space held), announces its outcome, and
  an early release announces "Released. Nothing ran.";
- scrolling past scene 7 without holding shows the skipped lines in scenes 7, 8 and the close; holding
  afterwards clears them;
- screenshots of every scene in each matrix cell, opened and reviewed by eye (overlap, truncation, road
  continuity at segment joins, focus rings), fixed and recaptured.

Docs: `/guide/quickstart`, `/zh/` and `/fa/guide/` captured in both schemes to confirm the refresh
broke nothing (sidebar, code blocks, RTL).

---

## 8. Copy rules applied to the story (house style for the build)

- Zero em dashes and en dashes anywhere visible. Ranges use a hyphen.
- The middle dot is not used in display copy, signs, pills or captions. The story's
  `Open source · Apache-2.0` becomes "Open source, Apache-2.0"; `Order 48213 · delivered to warehouse`
  becomes "Order 48213, delivered to warehouse"; `Succeeded · 412 deleted on artemis-b` becomes
  "Succeeded: 412 deleted on artemis-b"; the support line becomes three spaced items. Inside data panels
  (trace row, transcript, tables) values sit in their own cells or are separated by commas.
- `→` stays only inside the transcript, where it means "returned", and is `aria-hidden` with a visually
  hidden "returns".
- Trademark marks (`®`) on first use of Apache Kafka and Apache ActiveMQ Artemis in the hero and in
  section B only.

---

## 9. Changes to the story, with reasons

1. **Header links: `Guide`, `Reference`, `GitHub`** instead of `Docs`, `Guide`, `GitHub`. Docs and
   Guide are the same intent and lead to the same place.
2. **The hero's footnote and support line move out of the hero box.** The footnote becomes the road's
   caption ("Made-up names. Real behaviour."), the support line a strip right under the hero. The hero
   keeps four text elements: eyebrow, headline, lead, actions.
3. **Scene labels become road signs beside the road**, not eyebrows above headlines, so the page has one
   eyebrow.
4. **The barrier lowers with ease-in-out, not ease-in**, so it answers at once.
5. **"Each dot is about 450 records"** is added under the scene 3 strip so 28 dots do not pretend to be
   12,479.
6. **Scene 8 pill text before the hold** reads "Order 48213" only, so the server-rendered page never
   claims a delivery nobody caused.
7. **The audit end card keeps its third, greyed non-row.** Styled in Haze italic, it reads as a scope
   joke and repeats a real rule (Rahdar records what it does). Cut it in review if it confuses testers.
8. **Callout 3 in scene 8:** kept as the story wrote it ("A cluster that could not be read is named, not
   skipped"). If the Dashboard redesign in this same pull request documents the chart gap in
   `guide/dashboard.md`, the swap the story allows is fine; this spec does not depend on it.

---

## 10. Open questions for the user

1. **Kafka floor on the page.** The page prints 2.8+ (the shipped minimum in `guide/supported-versions.md`
   and the README); the workspace's standing decision says 2.0 and later. Which should rahdar.dev say?
2. **Scene 9's "Held for approval" on `message_action delete`.** The gate holds it in code, but
   `guide/mcp.md` names only the `kafka_*` holds. Add the sentence to the guide in this change, or drop
   the line?
3. **Persian face.** `docs.css` keeps naming Vazirmatn, which is not bundled, so `/fa/` falls back to
   system faces. Bundle Vazirmatn (OFL, about 45 KB subset) in this change, or leave it?
