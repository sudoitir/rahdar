## 1. Foundation
- [x] 1.1 Add the tokens of design.md D2 to `theme.ts` and `theme.css` in both schemes
- [ ] 1.2 Render two or three identity directions on the gallery and one real page; rank them; lock one
- [x] 1.3 Extend `theme.contrast.test.ts` (luminance band, every tone and chart tuple, accent distance) and `theme.motion.test.ts`
- [x] 1.4 Add `ui/icons.ts`, `ui/a11y.module.css`, press feedback and the Button `danger` variant
- [x] 1.5 Add `designSystem.guard.test.ts` and `designSystem.exemptions.ts` (report mode until 3 and 4 are done)
- [x] 1.6 Write ADR-0249 (supersedes 0157) and ADR-0250 (supersedes 0158, amends 0189)

## 2. Shell and parts
- [x] 2.1 Reshape the header, sidebar, `NavItem`, `NavGroup` and `SectionNav`; ADR-0251
- [x] 2.2 Restyle `PageHeader` (breadcrumb inside), `Section`, `Toolbar`, `Notice`, `StatusBadge`, `Stat`, `DataTable` header and the other `ui/` parts; update their browser tests

## 3. Apply the system to the product
- [ ] 3.1 Remove every raw colour, px length, numeric weight, icon size and gap in `features/` and `kernel/`; list canvas exemptions with reasons
- [ ] 3.2 Replace local loading, empty, error and unavailable states with the shared parts or the form message pattern

## 4. Gallery, sweep and guide
- [x] 4.1 Add `ui/gallery/registry.ts`, `DesignSystemView`, the route, the user-menu and palette entries
- [x] 4.2 Derive the sweep's design-system routes from the registry; test that the registry covers every exported part
- [x] 4.3 Write `docs/design-system.md`, including what changed and why

## 5. Plugin SDK
- [x] 5.1 Export `theme`, `cssVariablesResolver`, `ICON` and `tokens`; ship `theme.css` from `build.mjs`
- [x] 5.2 Extend the npm publish filter in `release.yml`
- [x] 5.3 Update the plugin template and the plugin docs; ADR-0252 with the notes on ADR-0100 and ADR-0102

## 6. Verify and deliver
- [ ] 6.1 Switch the guard to fail mode; lint, format check and type-check clean
- [ ] 6.2 Run the sweep (design-system, shell and a sample of feature routes), open the captures, and run the expert panel; one fix round and recapture
- [ ] 6.3 Archive the change, rebase, open the pull request, review, Sonar, merge
- [ ] 6.4 Release the SDK and publish Rahdar to Central; re-sync and publish the Claude Design artifact
