# ADR-0290: The owner says how large the database may get

- **Status**: accepted (extends [ADR-0134](0134-one-data-lifecycle-for-every-store.md) and [ADR-0284](0284-a-quota-removes-data-only-when-its-store-says-so.md))
- **Date**: 2026-12-22

## Context

When the disk under PostgreSQL fills, Rahdar stops: no audit event can be written, so no change can be made. Quotas are for one
store each, and in bytes they only warn unless told otherwise. PostgreSQL does not say how much room its disk has.

## Decision

- One setting, the database size limit, 0 (none) by default. An upgrade starts removing nothing.
- The Storage quota alert covers the database as well, from 80% of the limit.
- Every five minutes, a database at 95% of its limit or more is brought down to 90%. Stores that say so give up their oldest
  partition, in this order: metric samples, whose hourly values remain; the message index, a copy; hourly metric history. A day of samples
  waits for its hourly values, three days at most. Each removal is audited. The audit trail and everything else is never touched.
- A database at more than 110% of its limit had the limit set below its size. That only warns, so that a typing error removes
  nothing.
- A store takes part by a number in `ManagedStore.reclaimOrder()`, 0 unless it says otherwise. A plugin's store can.
- An installation-wide job can be started by hand, audited, and its last 50 runs are kept. A job cannot be paused: a purge that
  somebody forgot to resume fills the disk. Its schedule can be changed.

## Alternatives considered

- **Reading the free space of the disk** needs a superuser function or an agent on the database's host, and a managed database
  has neither.
- **A share for each store** asks for numbers nobody knows.
