# design-sync notes

- Source is the Rahdar console app (`web/`), a private package with no dist, no Storybook. Shape `package`, synthesized entry from `web/src/ui` (`srcDir`). Only `.tsx` files in `src/ui` become components; `.ts` helpers (`notify`, column factories) are not in the bundle.
- The converter looks the package up as `node_modules/rahdar-web`. Fix per clone: `ln -sfn .. web/node_modules/rahdar-web` (gitignored).
- Run from the repo root: `cd web && npm ci && npm run gen:api` first (schema.d.ts is generated), Node from nvm. Build: `node .ds-sync/package-build.mjs --config .design-sync/config.json --node-modules ./web/node_modules --out ./ds-bundle` (or the driver, `resync.mjs`).
- `.design-sync/provider.tsx` is an `extraEntries` module (path is `../../../.design-sync/provider.tsx` because PKG_DIR is the symlink): `RahdarProvider` (MantineProvider + theme + query client), the CSS imports (Mantine, fonts, `theme.css`) and a curated set of Mantine primitives.
- `dtsPropsFor` is hand-extracted from the TS types (a throwaway ts-morph script that read each exported component's first parameter type; it is not committed, so redo it by hand or rewrite it): the synth entry yields empty `.d.ts` otherwise. `EmptyState` is a discriminated union (`nodes` required for `unreachable`), so its body is hand-written; re-check after prop changes. Generic and cross-module types (`Column<T>`, `GateVerdict`, `CodeDiagnostic`) were inlined.
- Excluded internals via `componentSrcMap` null: Measurer, HeaderCell, GridTable, Row, Rows, StateSlot, FocusableScroll, ColumnsMenu, GridFind, DiagramView, ActionMenuItem, AnchoredMenu, DialogActions.
- 17 core components have authored previews, graded good; the rest ship floor cards. Kernel components (nav rows, `NavItem`, shell) are not included: they live outside `src/ui`.
- Overlay card: ConfirmDialog is `cardMode: single`; its [RENDER_THIN] (0px height, portal) is benign, the captured sheet shows the dialog.

## Re-sync risks

- Props in `dtsPropsFor` go stale when a component's props change; no automatic check.
- `.ds-sync/` needs `esbuild ts-morph @types/react playwright@1.65.1` (matches cached chromium-1255).
- Bundle is about 8.7 MB (Mantine, CodeMirror, shiki inlined).
