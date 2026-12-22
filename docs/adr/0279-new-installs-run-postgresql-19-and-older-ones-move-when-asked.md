# ADR-0279: New installs run PostgreSQL 19, and older ones move when asked

- **Status**: accepted
- **Date**: 2026-12-22
- **Deciders**: Mahdi Amirabdollahi

## Context

The compose stacks named `postgres:18`. A data directory belongs to one major version, so naming `postgres:19` instead
would stop every existing install at its next start: the image finds the data of 18 and exits. No data is lost, but
Rahdar is down until somebody understands why.

The upgrade images we found either call themselves a proof of concept or delete the old data directory. `pg_upgrade`
also leaves the image's `pg_hba.conf` behind and needs both versions' programs in one image.

## Decision

**The version is a variable, and its absence means 18.** The stacks run `postgres:${POSTGRES_VERSION:-18}` and
`.env.example` says 19. A new install gets 19; an `.env` written before has no such line and stays on 18.

**`scripts/postgres-upgrade.sh` moves an install, when its operator asks**, by dump and restore with the official images.
It renames the old cluster inside the volume, restores into 19, compares the rows of every table and only then
changes `.env`. A failure or a dropped session puts 18 back, and after a crash `--rollback` does. The old cluster and
the dump are never deleted by the script.

**A marker stands where 18 was.** With nothing there, a plain `docker compose up` after a crash would let 18 create a new,
empty database, and Rahdar would start on it. The script reads its state from the volume and never from memory.

**18 stays the minimum.** Nothing in 19 is worth making every operator upgrade. `postgresql.conf` is shared by both, so it
holds no setting that only one of them knows. SQL that needs 19 waits.

The tests run on 19; `-Dpostgres.version=18` runs them on 18.

## Consequences

- An upgrade costs downtime for a dump and a restore, and free space for one more copy.
- Losing the `POSTGRES_VERSION` line on an upgraded install makes 18 refuse to start instead of opening old data,
  because the old cluster no longer has the name 18 looks for.
- The next major version changes the two numbers in the script and the line in `.env.example`.
