## 1. Freeze the baseline

- [ ] 1.1 Last baseline edits: `vacuum_truncate=false` on short-lived UNLOGGED tables, `inbox_item` autovacuum
- [ ] 1.2 Baseline headers say the files are frozen (comments above `--changeset` only)
- [ ] 1.3 PostgreSQL 18 settings in `deploy/postgres/postgresql.conf`
- [ ] 1.4 Migrations run with a 5 s lock timeout
- [ ] 1.5 Deleting a cluster with broker-config history is tested

## 2. Prove it

- [ ] 2.1 `SchemaLintTest`: invalid indexes, partition insert-vacuum settings
- [ ] 2.2 `ChangesetLintTest`: rolling-safe and lock-safe changesets
- [ ] 2.3 CI job `db-upgrade` and `.github/ci/db-upgrade.sh`

## 3. Record it

- [ ] 3.1 ADR-0254, ADR index, ADR-0192 status
- [ ] 3.2 `CLAUDE.md` #7, the master changelog comment, `.claude/rules/30-database.md`
