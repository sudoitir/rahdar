# Contributing to Rahdar

Thanks for looking. Rahdar ships stable releases, and the API and plugin contract can still change between them.

## Before you write code

- **A bug fix or a small improvement:** open a pull request.
- **Something bigger:** open an issue first and say what an operator would be able to do. We agree on the outcome there.
- `docs/architecture.md` explains the design. `docs/adr/` records past decisions; you may propose a better one.

## Development

```bash
just            # list tasks
just up         # dev stack (Postgres + Artemis primary/backup + Rahdar)
just verify     # what CI runs
just fmt        # Palantir Java Format (Spotless) + oxlint --fix
```

- JDK 25, Node 26, Docker. Or open the dev container (`.devcontainer/`).
- Backend formatting is enforced (Spotless / Palantir) — `just fmt` before you
  commit, or CI will fail on the diff.
- Frontend: no raw colour/spacing literals in components — tokens only
  (`web/src/theme.ts` → `web/src/theme.css` → component). Logical CSS properties
  (`inline-start`, not `left`).
- Migrations: new Liquibase changeset in the owning module's changelog, never edit a
  released one.
- Code goes in its module: `kernel`, `platform` or a feature, on the backend and in
  `web/src` alike. `CLAUDE.md` ("Layout") and the site's
  [plugin guide](https://rahdar.dev/guide/plugins) say where;
  `just verify` fails on a boundary violation.

## Pull requests

- One logical change per PR. Reference the issue if there is one.
- `just verify` green locally. On the PR, CI runs only the checks your change
  touches, in parallel: backend (four shards), frontend, the web tests (three shards), the plugin template end to
  end, the image, the site, OSV for changed manifests and actionlint for changed
  workflows. The one required check is `ci-ok`, and the branch must be up to date
  with `main`. `main` is not re-tested after the merge: each night it changed the application, `:nightly` is built from it. A stable release is the Release workflow (ADR-0126, ADR-0229, ADR-0248).
- Coverage: `./mvnw verify` writes `target/site/jacoco/index.html`, and
  `npm run test:coverage` in `web/` writes `web/coverage/index.html`. CI reports both
  in the job summary (ADR-0128).
- Look at what you changed: `npm run captures -- <outDir>` in `web/` photographs the main screens, light and dark,
  over a fixed dataset with no backend.
- New behaviour comes with a test at the user's altitude (Testing Library by
  role, MSW for the network; integration tests against the dev broker pair for
  backend broker code).
- Commits: imperative subject, explain *why* in the body when it isn't obvious.

## Licence and sign-off

By contributing you agree your work is licensed under
[Apache-2.0](LICENSE). Keep the `NOTICE` file intact.

## Code of conduct

[`CODE_OF_CONDUCT.md`](CODE_OF_CONDUCT.md) applies to every project space.
