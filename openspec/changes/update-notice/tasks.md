## 1. Server

- [x] 1.1 `UpdateCheckSettings`: `updates.check-for-releases`, BOOLEAN, default true, declared by `SettingsModule`
- [x] 1.2 `ManifestView.productVersion` from `RahdarVersion`; regenerate `schema.d.ts`
- [x] 1.3 CSP `connect-src 'self' https://api.github.com https://rahdar.dev`; ADR-0257

## 2. Console

- [x] 2.1 `kernel/updates/releases.ts`: GitHub and site readers, CalVer, breaking flag, fallback
- [x] 2.2 `useReleaseCheck`: gating, daily cache, skip, check now
- [x] 2.3 `UpdateChip` with its popover in the header
- [x] 2.4 Administration → Updates panel
- [x] 2.5 Tests: releases, chip, panel

## 3. Site and docs

- [x] 3.1 `prepare-docs.ts` writes `releases.json`
- [x] 3.2 `guide/upgrading.md` in en, fa and zh, in the Operate sidebar
- [x] 3.3 README `## Upgrading` links to the guide
- [x] 3.4 The guide fills its commands from `?from=&to=` or the newest release (`UpgradeRelease`)

## 4. Finish

- [ ] 4.1 Narrow checks, captures of every state in light and dark, ux review, code review
- [ ] 4.2 Archive
