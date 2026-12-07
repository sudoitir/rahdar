## 1. Freeze the baseline

- [x] 1.1 Last baseline edits: `vacuum_truncate=false` on short-lived UNLOGGED tables, `inbox_item` autovacuum
- [x] 1.2 Baseline headers say the files are frozen (comments above `--changeset` only)
- [x] 1.3 PostgreSQL 18 settings in `deploy/postgres/postgresql.conf`
- [x] 1.4 Migrations run with a 5 s lock timeout
- [x] 1.5 Deleting a cluster with broker-config history is tested

## 2. Prove it

- [x] 2.1 `SchemaLintTest`: invalid indexes, partition insert-vacuum settings
- [x] 2.2 `ChangesetLintTest`: rolling-safe and lock-safe changesets
- [x] 2.3 CI job `db-upgrade` and `.github/ci/db-upgrade.sh`

## 3. Record it

- [x] 3.1 ADR-0254, ADR index, ADR-0192 status
- [x] 3.2 `CLAUDE.md` #7, the master changelog comment, `.claude/rules/30-database.md`
