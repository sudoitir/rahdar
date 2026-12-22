# ADR-0278: A pull request is brought up to date by its author

- **Status**: accepted; decision 2 superseded by [ADR-0280](0280-a-pull-request-merges-on-its-own-green-check.md); supersedes [ADR-0170](0170-auto-update-keeps-pull-requests-up-to-date.md) and keeps the
  up-to-date rule of [ADR-0126](0126-pull-requests-verify-main-releases-what-changed.md)
- **Date**: 2026-12-21
- **Deciders**: Mahdi Amirabdollahi

## Context

[ADR-0170](0170-auto-update-keeps-pull-requests-up-to-date.md) added a workflow that merged `main` into the pull
requests with auto-merge on, one at a time. Its amendment of 2026-12-06 stopped the use of auto-merge, because a merge
the moment `ci-ok` is green comes before Sonar's findings. Since then the workflow has had nothing to update, and it
still started on every push to `main`, on every finished CI run and every half hour, with a personal access token that
can push to every branch.

## Decision

1. **`pr-auto-update.yml` is deleted.** Auto-merge stays off.
2. **The author rebases a pull request onto `main` right before it is merged**, waits for `ci-ok` and Sonar, and
   merges it with `gh pr merge <n> --merge`. The ruleset still refuses a branch that is behind `main`.
3. **The `PR_UPDATE_TOKEN` secret has no reader** and is to be deleted, with the token behind it.

## Consequences

- One long-lived credential and about thirty workflow runs a day fewer.
- With several pull requests ready at once, each merge puts the others behind, and each is rebased by hand. With one
  maintainer and few open pull requests that is cheap; a merge queue still needs an organisation-owned repository.
