# Rule: database changes upgrade in place

The schema is frozen at its baseline (ADR-0254). Every change works on a fresh install and as an upgrade from every
release since the baseline, and is safe for a rolling upgrade: the previous release keeps running on the new schema
while replicas are replaced. CI's `db-upgrade` job proves the upgrade; `SchemaLintTest` and `ChangesetLintTest`
check the catalog and the changesets. A plugin's schema follows the same rules.

## Liquibase

- Never edit a released changeset, `0001-baseline.sql` included. A change is a new
  `changes/NNNN-<concern>.sql` in the module that owns the table, with `--changeset rahdar:<layer>-<module>-NNNN-<concern>`
  and a `--rollback`.
- One concern per changeset. `CREATE INDEX CONCURRENTLY` (and `DROP INDEX CONCURRENTLY`) goes alone in a changeset
  with `runInTransaction:false`.
- Migrations run with `lock_timeout` 5 s: a change that waits on a busy table fails the boot instead of blocking every
  query, and the restart retries. One replica migrates at a time, and a start first drops the index that a cut-off
  `CREATE INDEX CONCURRENTLY` of an unrecorded changeset left behind (`OneMigrationAtATime`), so that the retry can succeed.

## Expand, then contract

- **Expand** (any release): add a nullable column or one with a constant `DEFAULT`; add a table; add an index
  concurrently; add a foreign key or check `NOT VALID`, then `VALIDATE CONSTRAINT` in a later changeset.
- **Contract** (a later release, once no supported release reads or writes the old shape): drop a column or table,
  rename, change a type, or `SET NOT NULL` (after a validated `CHECK (col IS NOT NULL)`). The changeset carries
  `-- contract: <release in which the old code stopped using it>`.
- A rename or type change is: add the new column, write both, backfill in batches, switch reads, then contract.
- Backfill large tables in bounded batches, never one `UPDATE` over the table.
- The rolling check only catches what the previous release's JPA mapping validates; SQL through `JdbcTemplate` and
  runtime inserts are on the author. Read the old release's queries before a contract.

## PostgreSQL 18 and 19

Both are supported, and tests run on 19. Try SQL and changesets on 18 too: `-Dpostgres.version=18`. Nothing may need 19.

## Tables

- Column order by alignment: 8-byte types (timestamptz, bigint, double precision), then 4-byte and varlena (integer,
  text, jsonb, bytea, inet), then uuid and boolean.
- `timestamptz`, `text` (no `varchar(n)`), `jsonb`. Every table has a primary key; uuid keys default to `uuidv7()`
  (bearer handles stay random); bigint keys are identities; every foreign key leads an index.
- Storage parameters by write pattern, set in the changeset that creates the table:
  - hot-update state: `fillfactor` 80–90 and a low `autovacuum_vacuum_scale_factor`;
  - append-only history: `autovacuum_vacuum_insert_scale_factor` 0 with an insert threshold, and early freezing;
  - short-lived UNLOGGED rows: aggressive vacuum and `vacuum_truncate=false`.

  A partition gets its parameters from its `PartitionSpec`; a parent cannot hold them.
- History is range-partitioned with no default partition (ADR-0193); `PartitionMaintainer` creates and attaches
  partitions.
- Server tuning lives in `deploy/postgres/postgresql.conf`, not in changesets.
