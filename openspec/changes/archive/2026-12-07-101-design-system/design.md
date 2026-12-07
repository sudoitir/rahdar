# Design

## Context

The console has three token layers (`theme.ts` primitives, `theme.css` semantic `--as-*` variables, components), shared page parts, one data table and contrast and motion tests (ADR-0157, ADR-0158, ADR-0163, ADR-0189). It has no border-width, weight, icon-size or status-tone token, no check on raw values, no gallery and no written guide. The plugin SDK exports the parts but not the theme.

## Decisions

### D1. One documented system, enforced by one test
The theme files stay the source. A guide in `docs/design-system.md` documents them, and one unit test, `web/src/designSystem.guard.test.ts`, enforces them (ADR-0249, supersedes ADR-0157).

- **Scan.** The test reads source with `node:fs` and the TypeScript compiler API. CSS modules fail on a hex or `rgb()`/`hsl()` colour, a raw `px` length, a literal `font-size`, `font-weight` or `line-height`, and `var(--mantine-color-*)`. TSX under `features/`, `kernel/` and `ui/` fails on a numeric `fw`, `fz`, `size`, `gap`, `p*`, `m*`, `w` or `maw`, on a Mantine colour name in `color` or `c`, on a `Skeleton` or `Loader` outside `ui/`, and on a coloured `role="alert"`. Patterns are bounded, with no nested quantifiers.
- **Exemptions.** `web/src/designSystem.exemptions.ts` lists `{ path, rule, reason }`. An entry whose file no longer breaks the rule also fails. Zero values and `miw={0}` are allowed. Exempt by file: canvas and diagram geometry (FlowCanvas, DiagramView, TopologyCanvas, RoutingCanvas), because xyflow and ELK take numbers in their own coordinate space.
- **Rejected.** Stylelint plus an eslint `no-restricted-syntax` rule: two tools, a new dependency, neither sees both CSS and TSX, and exemptions scatter as inline comments.

### D2. Token names (the seam for every slice)
All values live in `theme.ts` and `theme.css`. Names are fixed here; the identity's values are fixed by the foundation slice and recorded in ADR-0250.

- **Surfaces:** `--as-surface`, `--as-surface-raised` (kept), `--as-surface-sunken` (sidebar, canvases, code), `--as-surface-overlay` (menus, dialogs).
- **Tones:** `--as-tone-{info,warning,danger}-{fg,bg,border}`; `--as-ok` stays a text colour. There is no green tone.
- **Type:** `--as-font-size-{xs,sm,md,lg,xl}`; `--as-font-weight-{regular,medium,strong,display}`; `--as-tracking-{tight,label}`. Components take weight through the theme (a `fontWeights` key if Mantine 9 supports it, otherwise `Text` variants `strong`, `medium`, `eyebrow`).
- **Space and shape:** spacing keys gain `xxs` and `xxl`; `--as-border-w` and `--as-border-w-strong`; `--as-radius-control` and `--as-radius-surface`.
- **Icons:** `ICON = { xs, sm, md, lg }` in `ui/icons.ts`, mirrored as `--as-icon-{xs,sm,md,lg}`.
- **Motion:** `--as-ease-out`, `--as-ease-in-out`; the three durations stay. Press feedback is `scale(0.97)` on Button and ActionIcon through the theme; exits are faster than enters. All of it stops under reduced motion.
- **Visually hidden text:** Mantine's `VisuallyHidden`, or one shared class in `ui/a11y.module.css`.
- **Danger action:** a Button `danger` variant on the tone tokens replaces `color="red"`. An alert line is the console-forms message pattern, not `ErrorState`.

### D3. Identity (ADR-0250, supersedes ADR-0158, amends ADR-0189)
- **Accent.** An indigo-blue ("iris", hue about 262). Its fill sits in the luminance band that carries a white label at 4.5:1 and the fill at 3:1 on the raised surface in both schemes. The accent is used where it means something: the open row, focus, the primary action, selection.
- **Neutrals.** An OKLCH ramp with low chroma. Dark separates surfaces by lightness; light uses white raised surfaces with a hairline and a shadow.
- **Charts and code.** Chart colours and every borrowed Mantine colour get their own tuples, so the contrast test measures them. The sequential chart ramp leaves violet.
- **Choice by critique.** The foundation slice renders two or three accent and neutral directions on the design-system page and one real page, in both schemes, and the critic panel ranks them. The winner is locked in ADR-0250 and its captures go in the pull request.
- **Typeface kept.** Atkinson Hyperlegible Next and Mono pass the identifier test (ADR-0158); the hierarchy comes from the weight axis. A change of typeface is out unless a candidate passes the same test and is bundled under an open licence.
- **Tests.** `theme.contrast.test.ts` gains the luminance band, every tone and chart tuple, and an OKLab distance of at least 0.12 between the accent and every tone and chart colour.

### D4. Shell and page parts (ADR-0251, amends ADR-0163 and ADR-0188)
The shell and the shared parts change; no screen's layout or content does.

- **Header.** Three zones on one control height: the context switcher, a wide command search, then freshness, inbox, scheme and user. An environment colour is always paired with its name.
- **Sidebar.** On the sunken surface with a hairline. The open row has the accent bar at its inline start; the row tint becomes neutral. Group headings use the eyebrow style. `SectionNav` uses the same indicator. The `--as-nav-*` geometry stays the single source.
- **PageHeader.** The breadcrumb moves inside it, above the one h1; the h1 uses the display weight; a dimmed meta row; a divider beneath.
- **Section and DataTable.** Heading and body spacing from the scale; the table header takes the eyebrow style; density tokens are unchanged.

### D5. Gallery and sweep
A signed-in route `/design-system`, open to every signed-in user and listed in the user menu and the command palette. `ui/gallery/registry.ts` lists each shared part with its reachable states, built from fixtures that need no API. `kernel/shell/DesignSystemView.tsx` renders it, with `?part=&state=` in the address. `web/scripts/sweep/routes.ts` derives its design-system entries from the registry, so a part with no entry fails. A test checks that the registry covers every part exported by `ui/index.ts` and the SDK.

Rejected: capturing parts from the per-part browser tests. They run outside the sweep's widths, zoom, axe, overflow and layout-shift checks and do not exist in the product plugin authors build against.

### D6. The SDK carries the system (ADR-0252, amends ADR-0100 and ADR-0102)
- New exports from `web/src/sdk/index.ts`: `theme`, `cssVariablesResolver`, `ICON`, and a typed `tokens` map of `--as-*` names. The package also ships `theme.css` as `@rahdar/plugin-sdk/theme.css` (`build.mjs` copies it).
- At run time a plugin still takes Mantine and the host theme through Module Federation's shared scope. The `red`, `blue` and `yellow` colour aliases stay in the theme, so a plugin's `color="red"` resolves to the tone tokens instead of Mantine's default.
- **Contract.** ADR-0070 raises the contract only when a contribution type changes incompatibly. These exports and the restyling are additive: no bump. No prop of an exported part is removed or renamed. If one must be, `CONTRACT` and `Contract.VERSION` rise together and the commit is marked breaking.
- **Release.** The npm job in `release.yml` also publishes the SDK when `web/src/ui`, `web/src/theme.ts`, `web/src/theme.css` or `web/src/branding.ts` changed since the version on npm.
- **Template.** `examples/plugin-template/web` uses `tokens` and `ICON`, and its test renders with the SDK theme.
- **Corrections.** ADR-0100 says shared dependencies are `import:false` where `vite.config.ts` uses `singleton: true`; ADR-0102 still names `@artemis-studio/plugin-sdk`. Each gets an amending note.

### D7. Claude Design sync
The system is extracted from the current UI by the sync that ran in this session (`.design-sync/`, merged earlier). The sync stays one-way, from the repository. After this change merges, `.design-sync/props.mjs` (which regenerates `dtsPropsFor` from the TypeScript types) is committed, the previews are refreshed for the new identity, and the system is rebuilt and published to the existing artifact.

## Alternatives rejected
- A cleanup that keeps today's look: the user chose a new identity.
- Switching typeface: fails the identifier test or needs alternates the guard cannot see.
- Admin-only gallery: plugin authors and every operator benefit from seeing the parts, and it makes no API request.

## Risks
- Every capture changes. The pull request groups captures by part and by shell.
- Parallel sessions touching feature files. `theme.*` has one owner; rebase late and rerun the check.
- An accidental change to an exported part's props. The reviewer diffs the SDK exports against `main`.

## Migration
Visual only. Operators see a new look; plugin authors rebuild against the new SDK to get the theme and tokens, and nothing they wrote breaks.
