# Rule: how work happens here

## OpenSpec for every feature

No feature or behaviour change is implemented without an OpenSpec change. A change runs
from propose to merged PR in one go, with no pause for review (`openspec-git-discipline`).

1. `/opsx:propose` — create `openspec/changes/<name>/` with `proposal.md`,
   `tasks.md`, `design.md` (when it has design weight), and `specs/` deltas.
2. `/opsx:apply` — implement the checklist in `tasks.md`, straight after propose.
3. `/opsx:archive` — move the change to `openspec/changes/archive/` and merge its
   deltas into `openspec/specs/`.

`openspec/specs/` is the living source of truth. `openspec/changes/` holds in-flight
work only. `/opsx:explore` is for no-stakes thinking first.

## Numbered changes

Planned work is tracked outside this repo, and `openspec/changes/` holds only work that has
started. A change is named `NN-<slug>`: the number is the planned issue's, shared across repos
(a letter suffix when it was inserted between two, so numbers never shift). It is written when
its work starts: `/opsx:propose` from the issue's requirements, then brainstorm, `/opsx:apply`,
verify, merge, archive. Unplanned work (a bug fix that grows into a feature, for example) gets a
plain `<slug>` name.

## One git worktree per change

Changes run in parallel sessions, so each one works in its own git worktree and never in
the main checkout, which stays on `main` for whoever else is using it:

```bash
git fetch
git worktree add -b <branch> ../worktrees/rahdar-<NN-slug> origin/main
# … work, verify, PR, merge …
git worktree remove ../worktrees/rahdar-<NN-slug> && git branch -D <branch>
```

Two changes run in parallel only when neither depends on the other. Before the PR, rebase
onto the latest `main`. When two parallel changes both bump `Contract.VERSION` or add
Liquibase changesets, the second to merge rebases and renumbers its own. A session that
runs Rahdar for screenshots uses its own ports and compose project name, so parallel
sessions do not share a dev stack.

**Merging is automatic** (ADR-0170): once the PR is ready, `gh pr merge <n> --merge --auto`. The
`pr-auto-update` workflow keeps one PR with auto-merge on up to date at a time, oldest auto-merge
first; CI re-runs on it and it merges when green, then the next is updated. A PR that is up to date and whose `ci-ok`
failed is skipped until its author pushes a fix, so nobody updates a branch by hand. Wait for the merge with
`gh pr view <n> --json state,mergedAt`.

**A change is finished only when it is cleaned up:** the PR is merged, the worktree is
removed, the branch is deleted locally and on the remote, anything it started is stopped
(its compose stack, dev servers, test containers), and the main checkout is pulled with
`git pull --ff-only` when it is on `main` and clean. `git worktree list` no longer shows the
worktree.

Bug fixes and pure refactors do not need a proposal. Anything that changes what
the product does, does.

## ADRs for every significant decision

`docs/adr/`, English, Nygard style (`docs/adr/000-template.md`). Adding a
technology, changing a pattern, or departing from a recorded convention needs a
new sequential ADR before or with the change. Never edit an accepted ADR's
decision — supersede it and mark the old one superseded with a link.

OpenSpec proposals reference the ADRs they depend on.

## Library facts via ctx7, never memory

Any question about a library, framework, SDK, or CLI — including ones you think
you know — goes through the `ctx7` CLI:

```
npx ctx7@latest library "<name>" "<what to look up>"
npx ctx7@latest docs "<id>" "<what to look up>"
```

Max 3 calls per question. One concept per `docs` call. Training data on versions
and API signatures is stale; this project has already been bitten by it
(Testcontainers 2.x artifact rename, Boot 4 per-module auto-configuration).

## SonarQube Cloud: the gate and the real defects

Sonar reports defects, not style (ADR-0236, amending ADR-0140). A change is done, as far as Sonar goes, when `ci-ok`
is green (its `sonar` job waits for the quality gate) and the PR adds no issue Sonar types as a bug or a
vulnerability. Check it once CI has analysed the PR: `search_sonar_issues_in_projects` with the PR's
`pullRequest` key (from `list_pull_requests`), `issueStatuses` OPEN and CONFIRMED and
`impactSoftwareQualities` RELIABILITY and SECURITY, and `get_project_quality_gate_status`.

- Fix a bug or a vulnerability in code. Fix a code smell only when it points at a real defect.
- Do not chase the rest. The size, style and taste rules are scoped out in `pom.xml` (`smell<number>` entries),
  so a smell that still appears is one that can hide a defect (a dead store, an unused parameter); read it, and
  fix it if it is one.
- A genuine false positive among the rules that stay is marked false positive in SonarQube Cloud with a comment
  saying why. A rule that conflicts with a recorded convention is scoped out in `pom.xml`
  (`sonar.issue.ignore.multicriteria`, rule and path) with its reason in an ADR. Never "accept" to make a list
  shorter.
