# Rule: releases

Versions are CalVer (`YYYY.MM.PATCH`), derived from git tags by CI and never written into `pom.xml` (ADR-0042).
Pull requests carry the verification; `main` is published nightly as `:nightly`; a stable release is
`gh workflow run release.yml -f ref=main`, and Maven Central gets one only through `publish-central.yml`. Release
notes are the commit messages (`05-commits.md`). The details, and what each workflow refuses, are in the
`rahdar-release` skill.
