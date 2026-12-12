# ADR-0257: The browser checks for new releases

- **Status**: accepted
- **Date**: 2026-12-12
- **Deciders**: Mahdi Amirabdollahi

## Context

Admins do not learn that a newer release is out, so installs fall behind on fixes, and breaking changes surprise them
after an upgrade. Rahdar is often deployed on a server with no internet access, while the admins' browsers usually
reach it. The Content-Security-Policy ([ADR-0122](0122-studio-sends-a-content-security-policy.md),
[ADR-0168](0168-xss-is-defended-at-output-and-in-the-browser.md)) restricts `connect-src` to Rahdar's own origin.

## Decision

1. **The browser checks, the server never does.** An admin's browser (a holder of `settings:write`) reads the
   release list at most once a day and caches it in `localStorage`. Rahdar's server makes no outbound call for it.
2. **GitHub first, the project site second.** The browser reads `https://api.github.com/repos/sudoitir/rahdar/releases`,
   and `https://rahdar.dev/releases.json` when GitHub refuses (its anonymous limit is 60 requests an hour per address)
   or cannot be reached. Docker Hub is not a source: its API sends no CORS header. The site build writes
   `releases.json` from the releases it already fetches; the release workflow already rebuilds the site.
3. **`connect-src` gains exactly those two origins**:
   `connect-src 'self' https://api.github.com https://rahdar.dev`. Nothing else in the policy changes. Both answer
   with `Access-Control-Allow-Origin: *` and are fetched without credentials.
4. **Only stable CalVer releases count.** Drafts, prereleases and nightly tags are ignored, and a nightly or local
   build does not check. A release is breaking when its notes have a `### Breaking` heading
   ([ADR-0051](0051-changelog-generated-from-commits.md)).
5. **The upgrade guide names exact versions.** The console opens `https://rahdar.dev/guide/upgrading?from=<running>&to=<newest>`,
   and the guide fills its commands with that CalVer tag, never `:latest`, reading GitHub's API (then the site's own
   list) when no version was passed. Guide pages carry no CSP of their own ([ADR-0256](0256-blog-pages-carry-a-content-security-policy.md) covers the blog only).
6. **An installation-wide setting turns it off**, `updates.check-for-releases` (default on).

## Consequences

- An install with no internet still tells admins about releases, as long as their browser is online.
- Once a day, each admin's browser reveals its address to GitHub (or GitHub Pages). The setting's hint says so, and
  the setting turns the check off. The CSP still allows the two origins while it is off: a script that gets in could
  reach them, but it could only read public release data there.
- A change to the release list's shape on the site is a change to the console's fallback reader; both live in this
  repo.
