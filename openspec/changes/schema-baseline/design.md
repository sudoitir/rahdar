## Context

ADR-0192 kept one `0001-baseline.sql` per module and let a change edit it, with operators recreating the
database. Rahdar runs as two or more replicas; an upgrade replaces them one at a time.

## Decisions

- **Baseline at this release.** The baseline files freeze with this change. CI identifies the baseline as the oldest
  release tag whose tree contains `.github/ci/db-upgrade.sh`, so no version is written down by hand.
- **Rolling, expand then contract.** The previous release must run on the new schema. A destructive change waits for
  a later release and is marked `-- contract: <release>`.
- **Proof in CI, rules in tests.** `db-upgrade` migrates with the released images, upgrades with the PR's jar,
  diffs `pg_dump --schema-only` against a fresh install (runtime partitions and Liquibase's tables excluded), and
  starts the newest release on the result (`ddl-auto: validate`). The changeset lint covers what that cannot: SQL
  outside the JPA mapping, inserts that would fail at runtime, and lock-heavy DDL.
- **Fail fast on locks.** The migrating connection uses `lock_timeout` 5 s. A replica whose migration times out
  fails its boot; its restart retries.

## Risks

- The rolling check proves only what JPA validation sees. The lint and the `30-database.md` rule cover the rest,
  and a reviewer reads the old release's queries before a contract.
- Before the first release carrying the job, `db-upgrade` has nothing to upgrade from and passes with a notice.
