# ADR-0305: Legal holds are part of the audit trail

- Status: accepted. Amends [ADR-0190](0190-audit-records-reach-plugins-in-commit-order-and-retention-waits-for-them.md):
  retention also leaves alone what Rahdar's own holds cover.
- Date: 2026-12-23

## Context

Some audit records must outlive the retention, for a dispute or an investigation. Only a plugin could hold them back, and
between asking it and deleting, a new hold could come too late.

## Decision

`kernel.auditfeed` keeps legal holds. It is a kernel module, so nobody can switch them off. A hold covers a time range,
and optionally one cluster, user, action or target. What it covers stays until the hold is released.

### Placing and deleting take turns

- **One advisory lock.** A hold is placed and released under it, and audit records are deleted under it, each in one
  transaction. A purge chooses its batch of up to 5,000 records before it takes the lock. Under it the holds are read again
  and each record is compared with them again, so a hold that was placed before the batch commits is respected.
- **A month is dropped under it too,** in one transaction (ADR-0193). It is looked through before the lock is taken. When a
  hold was placed or released since, it is not dropped but looked through again with the next batch.
- **How long they wait for each other.** A batch is deleted by key, which is usually well under a second, but nothing
  guarantees it: 200 holds, a slow disk or a statement limit of 30 seconds are possible. A drop waits up to two seconds for
  readers of the trail. Placing and releasing wait five seconds, then say that old records are being deleted and change
  nothing.
- **A release takes the lock** because placing asks whether another hold is active: that one keeps older releases out, so it
  may not end in between.
- **A month that an interrupted drop took out of the trail comes back** when a hold covers a record in it (ADR-0193).
- **Holds that cannot be read stop the purge,** like a plugin that does not answer. Holds of plugins stay beside these.
- **Nothing else deletes audit records.** The trail gives nothing up for a quota or the size limit of the database (ADR-0291).

### Older releases

An older release does not ask for these holds. Two things keep it away:

- **The database refuses it.** Every release since the baseline updates `audit_feed_state` in the transaction that deletes
  records, and before it drops a month. A trigger there refuses the update while a hold is active, unless the transaction says
  that it respects holds. So also after going back to an older release no held record is deleted. Its purge of the audit trail
  fails with that reason, and old records pile up until it is upgraded or the holds are released.
- **The first hold waits until no older instance runs,** draining ones included. One could have passed the trigger just before
  and be dropping a month. While a hold is active that cannot happen, so further holds are not refused. An older instance that
  joins later is logged every 30 seconds and counted in the list of holds. Nobody gets a notice, because nothing is lost.

A row in `audit_receiver` with an old position, as the position repair used it, is not enough: retention waits for a receiver
only until `audit.delivery.max-unacknowledged-age`, 30 days by default. It would also raise the delivery alert.

### Two decisions to release

- **Placing is never held for approval.** It only keeps records, and they could be deleted while it waited.
- **Releasing is `legal-hold.release`, `DESTRUCTIVE` and `GATE_INTEGRITY`.** The first alone would ask a second person only
  where a policy happens to cover it. The audit trail shows how approvals were used, so ending its protection weakens them:
  with any approval policy, a second person is asked.

### History

`audit_legal_hold` and `audit_legal_hold_release` only grow. A release is a row, not a change. Ids, authors and times are the
writer's to choose, so holds placed elsewhere can be added as they are, released ones included.

### Who may, and who reads the reason

`audit:hold` is a global permission to read, place and release. No built-in role is given it. The administrator's role holds
everything, so it has it.

The reason is personal data. Holders of `audit:hold` read it. In a request to release, and in the record of that operation,
so do its approvers and whoever administers users. It is in no log and in no audit event; the event has the id of the hold.
The event belongs to the installation also when the hold is about one cluster, so that a reader of the cluster is not told.

### Details

- **At most 200 are active,** as for a plugin: a purge compares each old record with each hold.
- **A hold on a user covers what they did with an API token,** which is recorded as `name [token: label]`. This applies to
  holds of plugins too.
- **A name that nobody has must not go unnoticed.** A user is held as typed when a record has that spelling, and otherwise in the spelling of
  the account. Looking for one stops after a few seconds. The name of a target is taken exactly as given, and placing a hold answers with the number of records it covers.
- **A cluster that was removed can be held** while a record names it. An id nobody knows is refused.
- **Counts stop** after a few seconds or a million records and then say "at least". The preview of a purge counts what holds
  keep back; the list of stores does not, because it would read the trail each time it is opened. Both kinds of preview are
  limited per user and for the installation, like other heavy reads (ADR-0196).

### Where they are in the console

Under **Administration → Audit trail**. The heading is for what concerns the trail as a whole and needs a permission for the
installation. The audit log stays with each cluster. It names the holds on a record only to holders of `audit:hold`, and
the console works that out from the holds, so the answer for a cluster's readers says nothing about them.

What a release deletes is counted before it, by UTC month, as the next purge would: the records of the hold that are past the
retention when it runs and that nothing else keeps. A count that could not see everything is a lower bound, and a lower bound
of 0 is said to be unknown.

In the data settings, a reader without `audit:hold` gets neither the number of held records nor of holds, nor the statement
that removes a detached month, because a hold is why it can be missing. A preview says at most that some records are kept
longer.

## Consequences

- A purge batch and placing a hold wait for each other. During a long purge placing one can be refused, and has to be tried
  again.
- An older release cannot purge the audit trail while a hold is active.
- A hold without an end keeps future records too, and they are never deleted while it is active.
- Somebody with access to the database itself can still delete records.

## Alternatives considered

- **Only refusing the first hold while an older release runs.** Going back to an older release would delete held records.
- **A trigger on every deleted record.** It costs each purge and does not see a month being dropped.
- **A foreign key to the held records.** It keeps a month from being dropped, but needs a row for each record.
- **A column for the release.** A hold would be changed, and a guard would have to say which changes are fine.
