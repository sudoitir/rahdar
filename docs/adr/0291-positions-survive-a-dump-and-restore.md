# ADR-0291: Positions survive a dump and restore

- **Status**: accepted; amends [ADR-0190](0190-audit-records-reach-plugins-in-commit-order-and-retention-waits-for-them.md)
  and the event cursor of [ADR-0179](0179-an-approval-gate-in-the-service-layer-asks-one-provider.md)
- **Date**: 2026-12-22
- **Deciders**: Mahdi Amirabdollahi

## Context

Audit records and held-operation events are read in commit order by a `(transaction id, sequence)` position. A dump and
restore keeps the stored ids, and the new server counts from a low number. New records then sort before every cursor:
receivers never get them and the purge takes them for delivered. Records that were still waiting stay invisible until the
counter has caught up.

## Decision

- **A position is the transaction id plus an offset.** `commit_position()` stamps it and `commit_horizon()` is what readers
  stay below. The offset is in `commit_counter`, with the start time of the server it is for.
- **The first write after any server start raises the offset** above every position given out before, by 2^32. The check is in
  the function the triggers call, so no boot order, replica or tool can write a record before it. A plain restart is not told
  from a restore: a 64-bit number has room for two billion of them.
- **The upgrade looks at what is stored, once.** When the server is behind it, the offset starts above it. Otherwise it stays
  0, and replicas of the previous release deliver as before.
- **Records an earlier restore misplaced get a new position**, 500 to a transaction, before the new release starts. Read by
  sequence, which a restore carries on, the transaction ids drop where one happened. The triggers allow this for exactly
  those rows, which `commit_counter_break` describes, and for nothing else.
- **What the purge removed unsent since such a restore becomes a gap**, whose count is a ceiling.

## Consequences

- Positions and cursors plugins stored stay valid and comparable.
- While the offset is above 0, a replica of the previous release delivers nothing and loses nothing: new records are above
  its cursor and its horizon. The new release sends them. PostgreSQL restarting during a rolling upgrade has the same effect.
- A receiver may get again a record it already had, at its new position, when it was attached after the restore.
- The first writer after a server start makes the others wait until its transaction ends.
- The upgrade reads the positions of the whole audit trail once, and takes longer on an install that was restored.

## What cannot be repaired

- Records the purge removed unsent cannot be sent. When nothing from before the restore is left either, neither a record nor
  a cursor, the loss cannot be seen and there is no gap. Held-operation events have no gaps at all.
- Restoring an older backup loses what was recorded since. Record ids are given out again, so a destination outside the
  database may see a new record under the id of a lost one; the position tells them apart.

## Alternatives considered

- **Rewrite every stored position at a restore.** Invalidates the cursors plugins keep, and rewrites the largest history.
- **Check at boot or in the upgrade script.** Misses a restore made another way, and a replica that is already writing.
- **Compare the server's system identifier.** The same for a copy of the server that is behind it.
