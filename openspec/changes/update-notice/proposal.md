## Why

Rahdar often runs on a server with no internet access, while the admins who use it browse from machines that have
it. Nothing tells them a newer release is out, so installs fall behind on fixes and security releases, and admins
learn about breaking changes only after upgrading.

## What Changes

- Admins (users who hold `settings:write`) see a quiet chip in the top bar when a newer stable release is out. It
  names the newest version and says "breaking" when any release they would skip has breaking changes. Its popover
  says how far behind the install is and links to the upgrade guide and the release notes. It also offers **Skip
  this version**.
- The check runs **in the browser only**, at most once a day, reading `rahdar.dev/releases.json`. The server never
  contacts it. Nightly and local builds are not checked. When the list cannot be read, a muted chip says so, with
  Try again and Hide for 7 days.
- Administration → **Updates** shows the running version, the newest release, when and how it was last checked, and
  why a check failed. It also has a **Check now** button.
- A new setting, *Check for new releases* under Updates in Settings (on by default), turns the check off for everyone.
- The manifest names the running release (`productVersion`).
- The Content-Security-Policy allows connections to `https://rahdar.dev` (ADR-0257).
- The docs site publishes `releases.json` and a new **Upgrading** guide in every language; the README links to it.

## Capabilities

### New Capabilities

### Modified Capabilities

- `operator-ui`: admins are told about newer releases.
- `identity-and-sessions`: the Content-Security-Policy allows the release list's origin.

## Impact

- Backend: `SecurityConfig`, `ManifestViews`/`ManifestController`, a new `UpdateCheckSettings`, `SettingsModule`.
- Web: `kernel/updates/`, `RootLayout`, `branding.ts`, `features/settings` (an Administration tab).
- Site: `scripts/prepare-docs.ts`, `guide/upgrading.md` (en, fa, zh), the guide sidebar. README.
- ADR-0257 amends the connection rule of ADR-0122 and ADR-0168. No schema change.
