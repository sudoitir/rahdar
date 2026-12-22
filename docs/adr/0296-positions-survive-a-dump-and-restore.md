# ADR-0296: Positions survive a dump and restore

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
  from a restore: a 64-bit number has room for two billion of them. The invariant: no position is above `reached` + 2^31,
  because the function moves `reached` before it gives one out there, and the first position after a start is at or above
  `reached` + 2^32, whatever the server's counter is.
- **Readers order by the number.** They select `pos_txid::text`, and a bare `ORDER BY pos_txid` then means that text, in
  which 10 comes before 9. The feed and the retention floor name the table's column. The first raise of the offset always adds
  digits, so without this it would mix new records with waiting ones.
- **The upgrade looks at what is stored, once.** When the server is behind it, the offset starts above it. Otherwise it stays
  0, and replicas of the previous release deliver as before.
- **Records an earlier restore misplaced get a new position**, 500 to a transaction, before the new release starts. Read by
  sequence, which a restore carries on, the transaction ids drop where one happened. The triggers allow this for exactly
  those rows, which `commit_counter_break` describes, and for nothing else. A temporary receiver, `core:position-repair`,
  makes a purge of the previous release wait meanwhile.
- **Work that writes on two connections takes a position first**, in a transaction of its own
  (`HeldStore.settlePositions`). Otherwise, as the first writer after a server start, it would wait for itself.

## Consequences

- Positions and cursors plugins stored stay valid and comparable.
- While the offset is above 0, a replica of the previous release delivers nothing: new records are above its cursor and its
  horizon. The new release sends them. PostgreSQL restarting during a rolling upgrade has the same effect.
- **Going back to the previous release stops delivery** once the offset is above 0, which the first restart of PostgreSQL makes
  it. Where the audit trail has a retention, its purge keeps the undelivered records only until
  `audit.delivery.max-unacknowledged-age`, 30 days by default, and then deletes them with a gap. Moving forward again before
  that loses nothing.
- Going back while the repair is unfinished can leave the temporary receiver, which holds the purge back and raises the
  delivery alert. Remove it with `DELETE FROM audit_receiver WHERE plugin_id = 'core:position-repair';`. Records the repair
  had not reached can then be purged unsent, so finishing the upgrade is better.
- A receiver may get again a record it already had, at its new position: one from just before the dump, or one it received
  because it was attached after the restore.
- The first writer after a server start makes the others wait until its transaction ends.
- The upgrade reads the positions of the whole audit trail once, and takes longer on an install that was restored.

## What cannot be repaired

- Records the purge removed unsent after an earlier restore are gone, and no gap is written for them. How many they were is
  not known: a sequence number is used for each change of a record, an id is also used up by an insert that failed, and
  where the ids stood at the restore is lost with the records from before it.
- Releases before this one ordered positions as text. Records they skipped when positions gained a digit, with more than one
  batch waiting, look delivered and are not sent.
- A purge batch of the previous release that read the receivers just before the temporary one was added can still delete
  misplaced records. It is one batch, once, and only of records past the audit retention.
- When neither a record nor a cursor from before a restore is left, the restore cannot be found.
- Restoring an older backup loses what was recorded since. Record ids are given out again, so a destination outside the
  database may see a new record under the id of a lost one. Their positions usually differ, but two histories of one
  database can also repeat a position.

## Alternatives considered

- **Rewrite every stored position at a restore.** Invalidates the cursors plugins keep, and rewrites the largest history.
- **Check at boot or in the upgrade script.** Misses a restore made another way, and a replica that is already writing.
- **Compare the server's system identifier.** The same for a copy of the server that is behind it.
