# Rule: how work happens here

- **One git worktree per change**, off a fresh `origin/main`; the main checkout stays on `main`. A session that runs
  Rahdar uses its own ports and compose project name.
- **Rebase before the pull request** (`--rebase-merges` when the branch has merges). When two changes both take a
  `Contract.VERSION`, a changeset number or an ADR number, the second to merge renumbers its own.
- **Merge** with `gh pr merge <n> --merge` once `ci-ok` is green and Sonar has reported no bug or vulnerability, even when
  `main` has moved: merge `main` in only on a conflict or when it changed something the branch depends on. Never
  push to `main`, force-push, or enable auto-merge: it merges before Sonar's findings arrive.
- **Independent review** for a risky diff: security, data loss, a schema change, the plugin API or the public API.
- **Finished** means merged, worktree and branch removed locally and on the remote, and everything it started stopped.

## Sonar

Sonar reports defects, not style (ADR-0236). Read the pull request's open issues of type RELIABILITY and SECURITY and fix
them. A code smell matters only when it points at a defect. Mark a genuine false positive with its reason; scope a rule
that conflicts with a convention out in `pom.xml`. Never "accept" an issue to shorten a list.
