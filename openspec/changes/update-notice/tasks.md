## 1. Server

- [ ] 1.1 `UpdateCheckSettings`: `updates.check-for-releases`, BOOLEAN, default true, declared by `SettingsModule`
- [ ] 1.2 `ManifestView.productVersion` from `RahdarVersion`; regenerate `schema.d.ts`
- [ ] 1.3 CSP `connect-src 'self' https://api.github.com https://rahdar.dev`; ADR-0257

## 2. Console

- [ ] 2.1 `kernel/updates/releases.ts`: GitHub and site readers, CalVer, breaking flag, fallback
- [ ] 2.2 `useReleaseCheck`: gating, daily cache, skip, check now
- [ ] 2.3 `UpdateChip` with its popover in the header
- [ ] 2.4 Administration → Updates panel
- [ ] 2.5 Tests: releases, chip, panel

## 3. Site and docs

- [ ] 3.1 `prepare-docs.ts` writes `releases.json`
- [ ] 3.2 `guide/upgrading.md` in en, fa and zh, in the Operate sidebar
- [ ] 3.3 README `## Upgrading` links to the guide

## 4. Finish

- [ ] 4.1 Narrow checks, captures of every state in light and dark, ux review, code review
- [ ] 4.2 Archive
