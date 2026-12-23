---
name: rahdar-release
description: Use when cutting or explaining a Rahdar release, the nightly image, Maven Central or npm publishing, CalVer numbering, or the release notes — what each workflow does and refuses, and the order to run them in.
---

# Rahdar releases

See [ADR-0042](../../../docs/adr/0042-calver-releases-on-docker-hub.md) for why.

## CalVer — `YYYY.MM.PATCH`

- `2026.09.0`, `2026.09.1`, … `2026.10.0`. `PATCH` is a counter that resets to `0`
  with the first release of each calendar month (UTC), not a day of the month.
- The version is **derived from git tags by CI** (`date +%Y.%m` + one past the
  highest existing `PATCH` for that month). It is never written into `pom.xml` —
  that stays `0.1.0-SNAPSHOT` in git and is set only in the CI working tree.
- Only tags matching `^[0-9]{4}\.[0-9]{2}\.[0-9]+$` are candidates when CI reads the
  highest `PATCH`, and the computed version is re-checked against that same pattern
  before anything is published. A tag of any other shape is ignored, not parsed.
- A version tag is **immutable on Docker Hub**, so it is never reused: CI refuses to
  release when the computed tag already exists on `origin`, and it tags the commit
  and pushes the tag *before* pushing the image. A failure after that burns the
  version number and the next release takes the following one. A gap in the
  sequence is expected and fine; a republished tag is not.
- Do not tag manually and do not add a version-bump commit.

## `main` is published each night as `:nightly`

Pull requests carry the whole verification; `main` does not re-test ([ADR-0126](../../../docs/adr/0126-pull-requests-verify-main-releases-what-changed.md)).
The ruleset requires the one `ci-ok` check, on a branch that may be behind `main`, so check that the newest pull
requests are green before a release. A ready PR is merged with `gh pr merge <n> --merge` once the gate and Sonar have passed, and
not before ([ADR-0280](../../../docs/adr/0280-a-pull-request-merges-on-its-own-green-check.md)).

`nightly.yml` runs at 02:17 UTC (and by hand, with `force` to build regardless). It publishes
`sudoit1/rahdar:nightly` when `main` changed what the image is built from (`src/`, `web/`, `clients/`,
`pom.xml`, the Maven wrapper, `Dockerfile`, `.dockerignore`) since the commit of the last nightly that
succeeded. A night with only docs, site or CI commits publishes nothing; those commits appear in the next
stable release's notes ([ADR-0248](../../../docs/adr/0248-images-are-published-as-nightly-and-stable-channels.md)).
It does that and nothing else:

- sets the project version to `nightly-<YYYYMMDD>-<sha7>` in the working tree and commits nothing (not a
  CalVer, so a plugin's version range is not checked against it);
- pushes `sudoit1/rahdar:nightly` (`linux/amd64` + `linux/arm64`) and writes the build cache, which lives in
  its own repository, `sudoit1/rahdar-cache:buildcache`, so the image's tag list holds only what people run;
- attests the image keylessly with `actions/attest` (ADR-0139). The signer workflow is `nightly.yml`.

No git tag, no GitHub Release, and no npm publish.

## A stable release is a maintainer's step

Actions → Release → Run workflow, with a commit on `main` (the default is `main`), or
`gh workflow run release.yml -f ref=main`. One run of `release.yml`:

- refuses a commit that is not on `main`;
- computes the CalVer, tags that commit and pushes only the tag, before the image. It commits
  nothing, so `main` never moves and no open pull request falls behind
  ([ADR-0129](../../../docs/adr/0129-releases-tag-the-merge-commit-and-commit-nothing.md));
- pushes one image as `:<version>` (immutable), `:<YYYY.MM>` (the month's newest) and `:latest` (the same
  digest). It does not move `:nightly` and does not write the build cache;
- attests the image and the jar (signer workflow `release.yml`), opens the GitHub Release
  "Rahdar <version>" (`prerelease: false`) with the notes and the assets (the jar, its provenance and SBOM, the image's SBOM,
  the OpenAPI document and the observability bundle), verifies the attestations, and dispatches `pages.yml`;
- publishes npm from this file: `@rahdar/plugin-sdk` when `web/packages`, `web/src/sdk`,
  `web/src/kernel`, `web/src/ui`, `web/src/theme.ts`, `web/src/theme.css`, `web/src/branding.ts` or the web manifests changed since the newest version on npm, and
  `@rahdar/client` on every stable release, from the release's `web/openapi.json` (ADR-0151).

npm trusted publishing is bound to the workflow file name. `@rahdar/plugin-sdk` and `@rahdar/client`
trust `release.yml` (repository `sudoitir/rahdar`, no environment). A release whose npm jobs fail
for that reason is re-run after the publisher is saved; the image and the GitHub Release are
already published.

The job summary prints `gh workflow run publish-central.yml -f version=YYYY.MM.N`.

`hub-description` in `ci.yml` pushes `docs/dockerhub.md` as the Docker Hub repository description
whenever that file changes on `main`. It does not wait for a stable release, and `release.yml` does
not update the page. That file is the Hub's landing page and is **not** `README.md`.
`DOCKERHUB_TOKEN` must be a PAT with **read, write and delete** scope: the description endpoint
rejects a repo-scoped token with `Forbidden`.

A pull request that changes the image inputs scans the built image with Grype and fails on a
critical or high finding that has a fix; bump the base-image digest or the dependency.

The compose fallback and `.env.example` run `:latest`; the QA and load stacks that need what is on
`main` run `:nightly`. `just setup` pins `RAHDAR_IMAGE` to the newest CalVer tag, which is a stable
release.

## Maven Central is a maintainer's step

Central limits how much a namespace publishes, so no release goes there on its own (ADR-0205). A
maintainer publishes a release when a plugin author or a Java client user needs it: Actions → Publish
to Maven Central → Run workflow with the release's version, or
`gh workflow run publish-central.yml -f version=YYYY.MM.N`. One run of `publish-central.yml` publishes:

- the plugin API, `io.github.sudoitir:rahdar`, when `src/main` or `pom.xml` changed since the newest
  version on Central, and attests the files it deployed. japicmp refuses an incompatible change to a `@PluginApi` type
  unless `Contract.VERSION` changed since that version;
- the Java client, `io.github.sudoitir:rahdar-client`, generated from the release's `web/openapi.json`, when that
  document or `clients/java` changed since the newest version on Central.

It refuses a version that is not a release tag. Runs do not overlap. A run that failed or timed out can be run again:
what Central already serves is skipped, and not attested, because jars built again are not the bytes it serves
(`scripts/ci/central-needed.sh`).

## Changelog

Each release's notes are its GitHub release body, generated from the commit messages
in that release. `changelog/` keeps the files of the releases up to 2026.09.61 as the
historical record, and the site's changelog lists every release: it fetches the notes
of those without a file from GitHub Releases when it builds.

- How to write the commit message, which types produce an entry, and how a breaking change is
  marked: [`05-commits.md`](../../rules/05-commits.md).
- `just changelog` renders what the next release will say.
- `release.yml` renders the notes with `git-cliff` (pinned in `cliff.toml` and
  `release.yml`) and splices `changelog/unreleased.md` when it changed
  since the previous release. Never hand-edit a released file or a release body — each
  is a historical record.