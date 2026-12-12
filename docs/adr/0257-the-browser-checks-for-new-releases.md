# ADR-0257: The browser checks for new releases

- **Status**: accepted
- **Date**: 2026-12-12
- **Deciders**: Mahdi Amirabdollahi

## Context

Admins do not learn that a newer release is out, so installs fall behind on fixes, and breaking changes surprise them
after an upgrade. Rahdar is often deployed on a server with no internet access, while the admins' browsers usually
reach it. The Content-Security-Policy ([ADR-0122](0122-studio-sends-a-content-security-policy.md),
[ADR-0168](0168-xss-is-defended-at-output-and-in-the-browser.md)) restricts `connect-src` to Rahdar's own origin, as a
defence against a script that gets in anyway: it has nowhere to send what it reads.

GitHub's releases API was the first candidate source. It answers cross-origin reads, but it also accepts
cross-origin `POST`, `PATCH` and `DELETE` with an `Authorization` header, so allowing it would let an injected
script post the console's data to a gist of the attacker's own. Docker Hub's API sends no CORS header at all.

## Decision

1. **The browser checks, the server never does.** An admin's browser (a holder of `settings:write`) reads the
   release list at most once a day and caches the answer, or the failure, in `localStorage`. Rahdar's server makes no
   outbound call for it.
2. **The source is the project site's `https://rahdar.dev/releases.json`**, written by the site build from the GitHub
   releases; the release workflow rebuilds the site after every release, so the list trails a release by minutes.
3. **`connect-src` gains exactly that origin**: `connect-src 'self' https://rahdar.dev`. It is static hosting that
   accepts no writes; what a script could send there lands in logs only the project reads. Nothing else in the
   policy changes, and the list is fetched without credentials.
4. **Only stable CalVer releases count.** Drafts, prereleases and nightly tags are ignored, and a nightly or local
   build does not check. A release is breaking when its notes have a `### Breaking` heading
   ([ADR-0051](0051-changelog-generated-from-commits.md)).
5. **A failed check is said quietly.** When the list cannot be read, an admin sees a muted header chip that names the
   cause and offers to try again or hide it for a week; nothing else changes. Administration → Updates has the detail.
6. **The upgrade guide names exact versions.** The console opens `https://rahdar.dev/guide/upgrading?from=<running>&to=<newest>`,
   and the guide fills its commands with that CalVer tag, never `:latest`. Without parameters the guide reads the
   newest release from GitHub's API, then its own list: a static page holds nothing to steal, and guide pages carry no
   CSP of their own ([ADR-0256](0256-blog-pages-carry-a-content-security-policy.md) covers the blog only).
7. **An installation-wide setting turns it off**, `updates.check-for-releases` (default on).

## Consequences

- An install with no internet still tells admins about releases, as long as their browser reaches rahdar.dev.
- Once a day, each admin's browser reveals its address to GitHub Pages. The setting's hint says so, and the setting
  turns the check off.
- The console learns of a release minutes after it is cut, once the site is rebuilt; a failed site build delays it.
- A change to the list's shape is a change to the console's reader; both live in this repo, and `schema` versions it.
