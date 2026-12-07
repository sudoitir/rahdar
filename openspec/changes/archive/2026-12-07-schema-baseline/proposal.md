## Why

Every release that changed the schema has asked operators to recreate the database (ADR-0192), which loses
registered clusters, users, tokens, channels and rules. That was acceptable while the schema settled. It is not for a
product people run in production, and an HA deployment cannot even replace its replicas one at a time while the
schema moves under them.

## What Changes

- **BREAKING**: the schema is frozen at its baseline. This is the last release that recreates the database: an
  install on 2026.12.3 or older starts with an empty database once more. Every later release upgrades it in place.
- Released changesets, `0001-baseline.sql` included, are never edited. A change is a new changeset, written expand
  then contract so the previous release keeps running on the new schema during a rolling upgrade.
- A last pass over the baselines before the freeze: `vacuum_truncate=false` on the short-lived UNLOGGED tables, an
  autovacuum threshold for `inbox_item`, and PostgreSQL 18 settings in `deploy/postgres/postgresql.conf`.
- A changeset lint fails the build on a change that is unsafe for a rolling upgrade or locks a busy table, and the
  catalog lint also fails on an invalid index and a partition without its insert-vacuum setting.
- A CI job, `db-upgrade`, migrates a database with the baseline release and with the newest release, upgrades it
  with the pull request, compares it with a fresh install, and starts the newest release on the upgraded schema.

## Capabilities

### New Capabilities

### Modified Capabilities

- `database-schema`: the baseline is frozen, releases upgrade in place and roll, and the lint and CI prove it.

## Impact

- `src/main/resources/db/changelog/**`, `deploy/postgres/postgresql.conf`, the Liquibase configuration.
- `SchemaLintTest`, a new changeset lint, a brokerconfig test.
- `.github/workflows/ci.yml` and `.github/ci/db-upgrade.sh`.
- ADR-0254 supersedes ADR-0192's "a change edits the baseline".
