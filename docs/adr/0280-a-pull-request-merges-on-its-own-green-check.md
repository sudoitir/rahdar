# ADR-0280: A pull request merges on its own green check

- **Status**: accepted; supersedes decision 2 of [ADR-0278](0278-a-pull-request-is-brought-up-to-date-by-its-author.md)
  and the up-to-date rule of [ADR-0126](0126-pull-requests-verify-main-releases-what-changed.md)
- **Date**: 2026-12-22
- **Deciders**: Mahdi Amirabdollahi

## Context

The ruleset refused a pull request whose branch was behind `main`. With one or two open that was cheap. With eight,
each merge put the other seven behind, each update ran the whole of CI again, and the runs waited for each other's
runners. A merge queue would test the combination once, but it needs an organisation-owned repository.

## Decision

1. **The ruleset no longer requires a branch to be up to date.** `ci-ok` is still required.
2. **The author merges `main` in when it matters**: on a conflict, or when `main` changed something the branch depends
   on, such as a renamed type, `Contract.VERSION`, a changeset or ADR number, or a generated file.

## Consequences

- Pull requests merge independently, and a merge costs the others no CI run.
- The merge commit is no longer always a tree that CI tested. Two green pull requests can break `main` together, and
  `main` does not test again, so the next pull request finds it. Whoever finds it fixes `main` first.
