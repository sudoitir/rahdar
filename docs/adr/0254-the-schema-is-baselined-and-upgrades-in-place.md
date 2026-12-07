# ADR-0254: The schema is baselined, and every release upgrades it in place

- **Status**: accepted; supersedes "until the first stable release a change edits the baseline" in [ADR-0192](0192-uuidv7-keys-a-second-baseline-a-schema-lint-and-a-session-migration-lock.md)
- **Date**: 2026-12-07
- **Deciders**: Mahdi Amirabdollahi

## Context

ADR-0192 kept one `changes/0001-baseline.sql` per module and let a schema change edit it, so every release that
moved the schema asked operators to recreate the database and register clusters, users, tokens, channels and rules
again. The schema has settled, operators run Rahdar for real, and an HA deployment replaces its replicas one at a time:
during that window the previous release and the new one share one database.

## Decision

- **The baseline is frozen.** The `0001-baseline.sql` files as of this change are the baseline, released with the
  next release. A released changeset is never edited again; a schema change is a new `changes/NNNN-<concern>.sql`
  in the module that owns the table. Installs on 2026.12.3 or older recreate their database once more; every later
  release upgrades in place.
- **Changes are safe for a rolling upgrade (expand, then contract).** The previous release must keep working on the
  new schema. Adding is always allowed: a nullable column or one with a constant default, a table, an index built
  `CONCURRENTLY` in its own changeset with `runInTransaction:false`, a constraint `NOT VALID` validated in a later
  changeset. Dropping, renaming, changing a type or setting `NOT NULL` waits for a later release, once no supported
  release uses the old shape, and the changeset says so with `-- contract: <release>`. A rename or type change is
  add, write both, backfill in batches, switch reads, then contract.
- **Migrations fail fast on locks.** The migrating connection runs with `lock_timeout` 5 s and no statement
  timeout. A replica whose migration waits too long fails its boot and is restarted by its orchestrator, which
  retries; an operator steps in only if the blocking session persists.
- **Tests enforce the rules.** `ChangesetLintTest` reads every changeset other than the baselines and fails on
  lock-heavy or rolling-unsafe DDL without a contract marker, and on a missing rollback. `SchemaLintTest` also fails
  on an invalid index and on a partition without its insert-vacuum setting.
- **CI proves the upgrade.** The `db-upgrade` job takes the release tags whose tree carries
  `.github/ci/db-upgrade.sh` — the oldest is the baseline — and for the baseline and the newest release: fails if a
  changeset that release shipped differs; migrates PostgreSQL 18 with that release's image; upgrades it with the pull
  request; compares `pg_dump --schema-only` with a fresh install (Liquibase's tables and the runtime partitions
  excluded); and starts the newest release on the upgraded schema, where `ddl-auto: validate` checks its mapping.
- **PostgreSQL 18 practice is part of a change.** Column order by alignment, storage parameters set by write pattern
  in the changeset that creates a table (`vacuum_truncate=false` on short-lived UNLOGGED tables), partition
  parameters in their `PartitionSpec`, and server tuning in `deploy/postgres/postgresql.conf`.

## Consequences

- **BREAKING**, one last time: an install on 2026.12.3 or older recreates its database with the baseline release.
- Operators upgrade by starting the new release, including one replica at a time.
- A destructive change takes two releases. That is the price of rolling upgrades.
- The rolling check proves only what the previous release's JPA mapping validates. SQL run through `JdbcTemplate` or
  native queries, and inserts that would fail at runtime, are covered by the changeset lint and by reading the old
  release's queries before a contract. "The old image booted" is not proof that a change is safe to roll out.
- Before the first release that carries the job, `db-upgrade` has nothing to upgrade from and passes with a notice.
- A plugin's own schema follows the same rules; the plugin template says so.

## Alternatives considered

- **Keep editing the baseline until the stable release.** Every release keeps costing operators their data.
- **Stop-the-world upgrades.** Simpler changes, but HA deployments lose their main property during an upgrade.
- **Flyway-style versioned SQL with a separate baseline command.** Liquibase already does this per module; switching
  buys nothing.
