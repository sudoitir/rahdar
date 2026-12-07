# Proposal

## Why

The console has the parts of a design system (three token layers, shared page parts, one data table) but not the system: nothing documents it, nothing enforces it, and it does not show. About 125 raw px values, 90 numeric font weights, 50 numeric icon sizes, 40 numeric gaps, ten raw colour uses and some thirty local loading, empty and error states sit outside it. There is no border-width, type-weight, icon-size or status-tone token. The shell and the page header look like defaults. Plugin authors get the parts but not the theme or the tokens. Every screen built after this change inherits whatever the system is, so it is settled first.

## What Changes

- A new identity on the existing token layers: a deeper accent, a neutral ramp, sunken and overlay surfaces, status-tone tokens, a type scale with a weight hierarchy and eyebrow labels, border-width, radius, icon-size and motion tokens, press feedback.
- A reshaped shell and page header: header zones, a sunken sidebar, the active-row accent bar in one family with the section list, the breadcrumb inside the page header.
- Every raw colour, raw px, numeric weight, numeric icon size, numeric gap and local state component outside the theme is replaced by a token, a theme key or a shared part. Canvas and diagram geometry are exempt, each with a stated reason.
- A permanent check, `designSystem.guard.test.ts`, with a typed exemption list that also fails when an entry is stale.
- A written guide, `docs/design-system.md`, with a record of what changed and why.
- A signed-in page, `/design-system`, that shows every shared part in every state. The visual sweep reads its list of parts, so a part with no entry fails.
- The plugin SDK carries the system: theme, variable resolver, icon sizes, a typed token map and `theme.css`. The release job now also publishes it when `web/src/ui` or the theme changes.
- Merging no longer uses `gh pr merge --auto` (own commit): the rules say to merge once the gate and Sonar have passed, and ADR-0170 carries an amending note.
- **BREAKING (visual):** every screen changes appearance. No prop of an exported part is removed or renamed, so the plugin contract does not change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `operator-ui`: the token, type, page-heading, section-navigation, motion and health-tone requirements, plus new requirements for the documented and shown system, the sweep of every part, contrast, accent separation and the plugin SDK carriage.

## Impact

`web/src/theme.ts`, `theme.css`, `ui/`, `kernel/shell/`, every feature folder that holds a violation, `web/src/sdk`, `web/packages/plugin-sdk`, `.github/workflows/release.yml`, `examples/plugin-template/web`, `web/scripts/sweep/`, `docs/`, `.design-sync/`. ADRs 0249 to 0252, with 0157 and 0158 superseded and 0100, 0102, 0163, 0170, 0188 and 0189 amended.
