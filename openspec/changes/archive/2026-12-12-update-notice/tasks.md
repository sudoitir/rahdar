## 1. Server

- [x] 1.1 `UpdateCheckSettings`: `updates.check-for-releases`, BOOLEAN, default true, declared by `SettingsModule`
- [x] 1.2 `ManifestView.productVersion` from `RahdarVersion`; regenerate `schema.d.ts`
- [x] 1.3 CSP `connect-src 'self' https://rahdar.dev`; ADR-0257

## 2. Console

- [x] 2.1 `kernel/updates/releases.ts`: the site reader, CalVer, breaking flag (review: no GitHub in the console)
- [x] 2.2 `useReleaseCheck`: gating, daily cache, skip, check now
- [x] 2.3 `UpdateChip` with its popover in the header
- [x] 2.4 Administration → Updates panel
- [x] 2.5 Tests: releases, chip, panel, grants loading, blocked storage
- [x] 2.6 A failed check: muted chip, Try again, Hide for 7 days, cached for a day
- [x] 2.7 UX review fixes: named breaking releases, visible skip, panel toolbar, states without false promises

## 3. Site and docs

- [x] 3.1 `prepare-docs.ts` writes `releases.json`
- [x] 3.2 `guide/upgrading.md` in en, fa and zh, in the Operate sidebar
- [x] 3.3 README `## Upgrading` links to the guide
- [x] 3.4 The guide fills its commands from `?from=&to=` or the newest release (`UpgradeRelease`)

## 4. Finish

- [x] 4.1 Narrow checks; every state captured in light and dark with axe (`UpdateNotice.browser.test.tsx`); ux review and code review, each fix round re-reviewed; the new tabs join the sweep (`web/scripts/sweep/routes.ts`), whose full run is on the maintainer's machine
- [x] 4.2 Archive
