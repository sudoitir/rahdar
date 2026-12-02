## 1. Decision and specs

- [ ] 1.1 Write ADR-0235 and mark ADR-0188 item 4 superseded; amendment notes on ADR-0034, ADR-0070, ADR-0109 (verify: files present, links resolve)
- [ ] 1.2 `openspec validate 38-estate-and-cluster-shell --strict` passes

## 2. Estate shell

- [ ] 2.1 `ESTATE_NAV_GROUPS`, `EstateNavContribution`, `RahdarFeature.estateNav`, kernel entries (Dashboard, Inbox, Approvals, Administration) and `estateNavGroups` (verify: `registry.test.ts`)
- [ ] 2.2 `EstateNav` with permission-disabled rows and badges; `RootLayout` renders it outside a cluster; `GlobalContext` deleted; brand to `/` (verify: `EstateNav.test.tsx`, `RootLayout.test.tsx`)
- [ ] 2.3 `matchView` estate branch, breadcrumb at both levels, document titles (verify: `app/currentView.test.ts`, `RootLayout.test.tsx`)
- [ ] 2.4 Switcher reads "All clusters" outside a cluster and returns to the last place; user menu loses Administration (verify: `ClusterSwitcher.test.tsx`, `UserMenu.test.tsx`)

## 3. Dashboard and Clusters

- [ ] 3.1 `estate.dashboard` slot; dashboard holds subscriptions across clusters and the empty estate (verify: `HomeView.test.tsx`, `EstateView.test.tsx`)
- [ ] 3.2 `/clusters` page with Register cluster; `RegisterSection` removed (verify: `ClustersPage.test.tsx`, `app/router.test.tsx`)

## 4. Settings split

- [ ] 4.1 Slots `settings.sections` (cluster) and `estate.settings.sections`, group lists, plugin validation (verify: `slots.test.tsx`, `kernel/plugins/validate.test.ts`)
- [ ] 4.2 Estate `/settings` page with categories, draft and notification channels (verify: `SettingsPage.test.tsx`)
- [ ] 4.3 `ClusterSettingsPage` in clusters with Connection, Capabilities, Message index, plugin sections, Remove last (verify: `ClusterSettings.test.tsx`)
- [ ] 4.4 SDK exports, `CONTRACT` and `Contract.VERSION` 19, template and plugin docs (verify: the Java contract test, `sdk` tests)

## 5. Estate alerts

- [ ] 5.1 `AlertService.firingAcross`, `GET /alerts/firing` list, counts at `/alerts/firing/counts`, 403 for none (verify: the alerting web test class)
- [ ] 5.2 `openapi.json` and `schema.d.ts` regenerated; `useFiringCounts` path
- [ ] 5.3 `EstateAlertsView` with every state; firing total links to `/alerts` (verify: `EstateAlertsView.test.tsx`)

## 6. Keyboard and palette

- [ ] 6.1 `g e`, Events `g v`, estate letters on estate pages, palette Estate group, shortcuts help (verify: `app/hotkeys.test.ts`, `CommandPalette.test.tsx`)

## 7. Docs and rules

- [ ] 7.1 `.claude/rules/20-frontend.md`, `.claude/skills/rahdar-navigation-and-layout`, `docs/architecture.md`, plugin docs (verify: no "sidebar is for a cluster" left: `grep -rn`)

## 8. Verification

- [ ] 8.1 Narrow checks pass: the vitest files above, the Java test classes, lint and format on changed files
- [ ] 8.2 Browser sweep of every estate page and a cluster's Settings, light and dark, desktop widths, axe clean; captures reviewed and fixed

## Workflow follow-up

- Reviewer pass on the diff (routing, permissions), PR, CI green, Sonar list empty, merge, archive.
