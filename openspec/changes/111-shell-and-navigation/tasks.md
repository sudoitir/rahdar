# Tasks

Every web test runs alone: `cd web && npx vitest run <file>` (a `*.browser.test.tsx` file runs in the browser
project through the same command). Tests query by role and accessible name. No full suite, no `just verify`.

## 1. Decisions, rule and skill (the session)

- [x] 1.1 ADR-0270 "The header carries the place; the sidebar carries the views" in `docs/adr/`, with the "superseded in part by" / "amended by" status lines on ADR-0235, ADR-0052, ADR-0109 and ADR-0163 and the README index row; verify `git diff --stat docs/adr` shows only those files
- [x] 1.2 `.claude/rules/20-frontend.md` (navigation, freshness, hidden-feature palette line) and `.claude/skills/rahdar-navigation-and-layout/SKILL.md` (the shell section, the heading edge in Geometry, the checklist) describe ADR-0270; verify by reading both against design.md sections 1 to 7
- [x] 1.3 `openspec validate 111-shell-and-navigation --strict` passes

## 2. The header carries the place

- [x] 2.1 `web/src/kernel/slots.ts`: add `'shell.context': object` and reword `shell.navbar` and `cluster.header` as in design.md "Component and slot contracts"; `web/src/kernel/plugins/validate.ts`: refuse a plugin contribution to `shell.context` with "it contributes to shell.context, and the place in the header is <product>'s own"; verify with `web/src/kernel/plugins/validate.test.ts` (a plugin contributing to `shell.context` is refused with that reason; one contributing to `shell.navbar` is accepted)
- [x] 2.2 `web/src/kernel/shell/RootLayout.tsx` and `RootLayout.module.css`: place zone (brand, divider, `shell.context`), `UpdateChip` and `shell.header` moved to the status zone, `FreshnessBar` slot left for group 4, the navbar without a built-in contribution; verify with `web/src/kernel/shell/RootLayout.test.tsx` (the banner landmark order, "All clusters" button in the `banner` role on `/`, the plugin `shell.navbar` stub renders inside the navigation landmark above the views)
- [x] 2.3 `web/src/features/clusters/ClusterSwitcher.tsx` and `ClusterSwitcher.module.css`: the header trigger (anatomy, truncation, 200 % zoom), the menu (All clusters first, environment groups, empty and error copy, Register cluster disabled without `cluster:write`), the trigger states (loading box, list failed, unknown cluster), prefetch on option intent; `web/src/features/clusters/feature.ts` contributes it to `shell.context`; `web/src/features/clusters/api.ts` exports `clusterOptions`; remove the monogram and the collapsed face; verify with `web/src/features/clusters/ClusterSwitcher.test.tsx` (button named "Cluster prod-eu, Production, 3 nodes, Healthy. Switch cluster"; "All clusters" on the estate; option list by environment; keyboard open, type, Enter, Escape returns focus; Register disabled with "Needs the cluster:write permission"; failed list shows the cause and "Try again"; lastPlace return) and `web/src/features/clusters/ClusterSwitcher.browser.test.tsx` (the trigger's box does not change size between loading and loaded)
- [x] 2.4 `web/src/features/clusters/ClusterHeader.tsx` and `ClusterHeader.module.css`: no context line; degraded, split-brain and stale-features notices only, read with `useSuspenseQuery(clusterOptions(id))`; `web/src/kernel/shell/ClusterLayout.tsx` and `ClusterLayout.module.css`: one `Suspense` round the header contributions and the `Outlet`, fallback `LoadingState label="Loading the cluster"`, every contribution on its own row; verify with `web/src/features/clusters/ClusterHeader.test.tsx` (healthy: no `status`/`alert`; degraded: `status` "This cluster is degraded" with "Open Topology"; split-brain: `alert` "Two nodes are live in one pair") and `web/src/kernel/shell/ClusterViewNav.test.tsx` (the view's `heading` level 1 and the notice appear together; a 404 cluster renders the route error)
- [x] 2.5 `web/src/kernel/shell/EstateNav.test.tsx`: the estate sidebar holds no switcher and starts with the Overview heading; verify that file passes

## 3. Sidebar geometry

- [x] 3.1 `web/src/theme.css`: `--as-nav-icon-w` and `--as-nav-heading-inset`; `web/src/kernel/shell/NavItem.module.css` `.leading` uses `--as-nav-icon-w`; `web/src/kernel/shell/NavGroup.tsx` heading is a plain `span` and `NavGroup.module.css` uses `--as-nav-heading-inset`; `RootLayout.module.css` `.navbar` sets the inset to the label edge; first confirm in the browser test why the heading's padding is lost today; verify with a new `web/src/kernel/shell/NavGroup.browser.test.tsx` (in the sidebar and in a `SectionNav`, each heading's text box starts within 0.5 px of its rows' label boxes, at 100 % and 200 % zoom)
- [x] 3.2 `web/src/kernel/shell/NavToggle.tsx` and `NavToggle.module.css`: a full-width footer row on the `NavItem` geometry with label and `Kbd` hint, icon-only on the rail, forced state unchanged; `RootLayout.module.css` `.navFooter` hairline; verify in `NavGroup.browser.test.tsx` (the toggle's icon and label share the rows' edges) and `web/src/kernel/shell/RootLayout.test.tsx` (button "Collapse sidebar" with `aria-expanded`, "Expand sidebar" on the rail)
- [x] 3.3 Ten view switches and ten section switches keep `scrollY` and the sidebar's scroll and show no `LoadingState`; verify with `web/src/kernel/shell/SectionNav.browser.test.tsx` (extended with the sidebar case)

## 4. Freshness mark and banner

- [x] 4.1 `web/src/kernel/stream/sse.ts`: `reconnectStreamsNow()`; `useClusterStream.ts` and the estate stream hook subscribe, clear their backoff timer and connect at once; verify with `web/src/kernel/stream/useClusterStream.test.ts` (or the file that tests the backoff today: a reconnect request during backoff opens a new `EventSource` at once)
- [x] 4.2 `web/src/kernel/shell/FreshnessMark.tsx` (replaces `FreshnessBar.tsx`, styles moved to `FreshnessMark.module.css`) and `useFreshnessState`: dot, word, focusable tooltip with the state line and "Last update at …", no ticking text, pause control unchanged; verify with `web/src/kernel/shell/FreshnessMark.test.tsx` (renamed from `FreshnessBar.test.tsx`: each state's word; focusing the mark shows the absolute time; "Offline" never says "updated 0s ago"; nothing in the header changes over 5 s of fake time)
- [x] 4.3 `web/src/kernel/shell/FreshnessBanner.tsx` and `.module.css`, mounted first in `AppShell.Main` above `BreakGlassBanner`: copy per state, Retry now (busy until settled) and Resume, 3 s grace, precedence, one hidden `role="status"` announcing transitions once, grid-rows motion on the duration tokens; verify with `web/src/kernel/shell/FreshnessBanner.test.tsx` (offline at once; reconnecting only after 3000 ms; a 2 s drop shows nothing; paused with and without new data; Retry now calls the refetch and the reconnect and is busy; Resume resumes and moves focus to the mark; the status region says each transition once; no banner on a normal first render)

## 5. Command palette

- [x] 5.1 `web/src/kernel/shell/paletteRank.ts`: `rankPalette(query, groups, sourced)` with the scores in design.md section 7; verify with a new `web/src/kernel/shell/paletteRank.test.ts` (empty query keeps order; equals > starts with > word start > contains > description > sourced; a hidden row scored like a real one; groups ordered by best score; Console last)
- [x] 5.2 `web/src/kernel/shell/recents.ts`: scope `'estate'`; `RootLayout.tsx` records estate pages; verify with a new `web/src/kernel/shell/recents.test.ts` (estate and cluster scopes kept apart, newest first, eight at most)
- [x] 5.3 `web/src/kernel/shell/CommandPalette.tsx`: group order, hidden features in their sidebar group with the `StatusBadge` tag and reason, disabled rows with "Needs the … permission", `Kbd` shortcut hints, estate recents, `filter={rankPalette}`, copy; verify with `web/src/kernel/shell/CommandPalette.test.tsx` (typing "sche" on a cluster without a registry lists the "Schemas" option under its heading with "Not on this cluster" and Enter navigates to Supported features; a real view that starts with the query is above it; a 1-character query lists no hidden row; a no-permission view is a disabled option with its reason; options show "g" "t"; estate recents on `/`)

## 6. Shortcuts help and the error, not-found and unavailable pages

- [x] 6.1 `web/src/kernel/keyboard/ShortcutsHelp.tsx` and `.module.css`: grouped by level, only the cluster's views, the "<n> views are not on this cluster" line with its link; verify with `web/src/kernel/keyboard/ShortcutsHelp.test.tsx` (in a cluster: groups "Everywhere", "This cluster · Observe", …, no Schemas, the line and its link; on the estate: "In a cluster · …")
- [x] 6.2 `web/src/kernel/shell/RouteNotFound.tsx`: title, the address in `Code`, "Go to the estate"; verify with `web/src/kernel/shell/RouteNotFound.test.tsx`
- [x] 6.3 `web/src/kernel/shell/RouteError.tsx`: API error with Retry and "Go to the estate"; defect with "Try again" and "Go to the estate"; focus on the h1; verify with `web/src/kernel/shell/RouteError.test.tsx`
- [x] 6.4 `web/src/kernel/plugins/PluginUnavailable.tsx` on `EmptyState` with "Open Plugins" for administrators and "Go to the estate" otherwise; `web/src/kernel/shell/FeatureUnavailable.tsx` unchanged but checked against the layout; verify with `web/src/kernel/plugins/PluginUnavailable.test.tsx` and `web/src/kernel/shell/FeatureRoute.test.tsx`

## 7. Public layout for the sign-in screens

- [x] 7.1 `web/src/kernel/auth/PublicLayout.tsx` and `.module.css` (contract in design.md section 10: top-anchored card, brand row, `PageHeader` with the step line, never-shrinking height, footer); verify with a new `web/src/kernel/auth/PublicLayout.test.tsx` (one `main`, the product name, `heading` level 1, "Step 2 of 2" when given, footer rendered)
- [x] 7.2 `web/src/kernel/auth/LoginView.tsx` on `PublicLayout` with `Notice` for session ended, failure, 429, restart and no method; `web/src/kernel/auth/SecondFactorForm.tsx` "Code not accepted" as `Notice`; delete the local notice and failure CSS; verify with `web/src/kernel/auth/LoginView.test.tsx` (the same "Sign-in failed" alert for a wrong password and a locked account; 429 status "Too many attempts"; "Step 2 of 2" and focus in the code field; no request on the sixth digit; Back keeps the username and focuses the password) and `web/src/kernel/auth/StepUp.test.tsx` (no trust-device checkbox; a refused code is an alert)
- [x] 7.3 `web/src/features/identity-local/ChangePasswordView.tsx` and `EnrolSecondFactorView.tsx` on `PublicLayout` (narrow and wide; "Back to your account" only on a voluntary change; "Sign out" footer on enrolment); remove `.screen`, `.card`, `.wide` and an unused `.failure` from `Identity.module.css`; verify with `web/src/features/identity-local/ChangePasswordView.test.tsx` and `web/src/features/identity-local/EnrolSecondFactorView.test.tsx`
- [x] 7.4 The card keeps its height from the password step to the second factor and back; verify with a new `web/src/kernel/auth/PublicLayout.browser.test.tsx` (the card's block size never decreases across the three steps)

## 8. Design-system page entries

- [x] 8.1 `web/src/kernel/shell/DesignSystemView.tsx` and `DesignSystemViewParts.tsx`: the freshness mark in its five states, the banner in its three states, the public layout, the sidebar heading edge; verify with `web/src/kernel/shell/DesignSystemView.test.tsx` (each entry's heading and states are listed) and `npm run lint` on the changed files

## 9. Sweep, reviews and fixes

- [ ] 9.1 Sweep scenes for every row of design.md "Capture matrix" in `web/scripts/sweep/shell.ts`, registered in `web/scripts/sweep/routes.ts`; verify with `cd web && npx vitest run scripts/sweep/designSystem.test.ts` and `npm run sweep -- --list` naming the shell scenes
- [ ] 9.2 On the isolated QA stack (`df -h / /tmp` first, `just qa-up` with its own name and port): sweep `--label before` on main and `--label after` on the branch, light and dark, 1920, 1440, 1280 and 200 % zoom; open the captures; every state axe clean, no overflow, CLS ≤ 0.01; drive the flows listed in design.md and record them for the PR
- [ ] 9.3 `ui-designer` (Opus) reviews the captures and the code and applies its improvements (UI code only); recapture the changed states
- [ ] 9.4 `ux-reviewer` judges the captures and flows; fix every finding in one round, recapture, and list the findings with their fixes for the PR
- [ ] 9.5 Grep: no `.notice`, `.failure`, `Alert` or `Title order` left in `kernel/shell`, `kernel/auth` and `features/identity-local`; no `data-context-line` anywhere in `web/src`; `npm run lint` and `npm run format:check`; the SDK export check (raise `Contract.VERSION` and mark the commit `!` only if it flags `SlotProps`); `just qa-down`

## 10. Archive

- [ ] 10.1 Every box above is ticked and `openspec validate 111-shell-and-navigation --strict` passes
- [ ] 10.2 `openspec archive 111-shell-and-navigation` merges the deltas into `openspec/specs/operator-ui`, `data-freshness` and `identity-and-sessions`; verify with `openspec validate --specs --strict` and that `openspec/changes/` no longer lists the change
