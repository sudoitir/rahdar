## Context

Admins should learn of a newer release without the server reaching the internet: Rahdar is often deployed
offline, while the admins' browsers usually are online.

## Decisions

| Decision | Options weighed | Chosen, and why |
| --- | --- | --- |
| Source | GitHub Releases API; Docker Hub API; `rahdar.dev/releases.json`; npm registry | `rahdar.dev/releases.json` only. GitHub's API accepts cross-origin writes, so allowing it in `connect-src` would give an injected script a way out (found in review; the user chose the site only). Docker Hub sends no CORS header. npm has no notes or breaking flag. The release workflow rebuilds the site, so the list trails a release by minutes. |
| Audience | everyone; everyone sees, admins act; admins only | Admins only (`settings:write`): an on-call operator cannot upgrade and should not be distracted. |
| Placement | banner; Inbox item; user-menu dot; Settings card only; top-bar chip | A top-bar chip with a popover, plus an Administration tab. A banner is loud and shifts the layout; an Inbox item is server state; a dot or a card is missed. |
| A failed check | silent; an error in the panel only; a quiet chip | A quiet, muted chip with the cause, Try again and Hide for 7 days (the user asked to be told, without harming the experience); the failure is cached for a day like a success. |
| Upgrade link | README anchor; GitHub release page; a guide page on rahdar.dev | A guide page on rahdar.dev, in every language, linked from the README. The release page is the second link. |
| Frequency | every load; daily; weekly | Daily, cached in `localStorage`: 60 requests an hour per IP is shared behind a NAT, and weekly would delay security releases. |
| Off switch | setting; startup property; both | A setting, "Check for new releases" under Updates in the Settings tab: no restart, visible to admins. The CSP stays static. |
| Skip | per browser; per user on the server; snooze | Per version, per browser: no schema change for a convenience. |
| Breaking warning | parse `### Breaking`; none | Parse it: it is the only compatibility signal CalVer gives (ADR-0051). |
| Nightly builds | check; don't | Don't: a nightly runs ahead of the newest release. |

## How it works

- `web/src/kernel/updates/releases.ts` reads the site's list into one list of `{version, publishedAt, url, breaking}`,
  stable CalVer releases only, newest first.
- `useReleaseCheck` runs only for a holder of `settings:write` (not while grants load), when the manifest's
  `productVersion` is CalVer and the setting `updates.check-for-releases` is not false. It caches the result for
  24 h in `localStorage`, and a failure for 24 h too.
- `UpdateChip` sits in the header's start column, after the product name, which keeps its width. A failed check
  shows there as a muted chip an admin can hide for a week; Administration → Updates has the detail.
- The console opens the guide as `/guide/upgrading?from=<running>&to=<newest>`. The guide's `UpgradeRelease` component
  fills its commands with that exact version (never `:latest`) and lists the releases in between with their breaking
  flag. Without parameters it reads the newest release from GitHub's API, then the site's own `releases.json`, and
  shows the build's copy until either answers.
- `site/scripts/prepare-docs.ts` writes `releases.json` from the releases it already fetches for the changelog;
  `release.yml` already dispatches `pages.yml` after each release.

## Risks

- A browser that cannot reach rahdar.dev: a muted chip says so once a day at most, and can be hidden for a week.
- Privacy: an admin's browser reveals its address to GitHub Pages once a day. It is stated beside the
  switch, and the switch turns it off.
