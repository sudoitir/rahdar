# ADR-0306: The audit trail can be chained, so that nobody changes it unseen

- Status: accepted. Amends [ADR-0190](0190-audit-records-reach-plugins-in-commit-order-and-retention-waits-for-them.md): a
  feature of Rahdar's own can follow the audit trail, beside the plugins that receive it.
- Date: 2026-12-23

## Context

The database refuses to change a finished audit record, but whoever administers the database can change or delete one, and
nothing would show it. An installation has to be able to prove that this did not happen.

## Decision

The feature `auditexport` keeps a hash chain over the audit trail and verifies it.

### The chain

- **An entry is `SHA-256(hash of the entry before || newline || body)`** in lower-case hex. The first one links to 64 zeros. The
  body is the audit record in canonical JSON: compact, keys sorted, a fixed set of fields. Numbers count from 1 without a hole.
  Chains with exactly this format exist, so it never changes; a test holds it to entries that were computed once.
- **EVENT, GAP and ANCHOR.** A record that is pending and gets its outcome later is two events with one record id. A GAP says
  that records were lost before they were chained. An ANCHOR repeats the head; nothing writes one yet, and verification
  knows them.
- **Off until somebody turns it on.** Then it begins with the oldest record that is younger than its own retention: an older
  one would lose its entry to the next purge. The audit record of turning it on says from when. While it is off, a job reads one row
  every two seconds, and nothing else happens.
- **One transaction for each batch** of up to 500 records: the entries, the head and the place in the trail, under a lock on the
  one row of `audit_chain`. So there is one writer whatever runs, and a crash neither repeats a record nor skips a number.
- **A failure is logged and shown by its kind only.** The message of a database error can quote the record.

### Its place in the trail

- **It is a row in `audit_receiver`,** `feature:auditexport`. No plugin can have that id. Every release since the baseline makes
  its purge wait for each row there and leaves a gap for what it removes anyway, so a rolling upgrade needs nothing more.
- **After `audit.delivery.max-unacknowledged-age`, 30 days by default, retention waits no longer.** What it removes then becomes
  a GAP entry with the number of records and their times, and an `AUDIT_GAP` record. The existing alert on audit delivery
  fires long before, for the same reason and under that id.
- **A purge waits for a batch that is being chained.** Otherwise a record could be chained and counted as lost. And a purge
  looks again who follows the trail once nobody can begin to: a month that was found due is kept for a chain that was turned
  on meanwhile.
- **Turning the chain off removes the row,** so retention no longer waits. The entries stay. When it is turned on again it goes on
  after the newest one with everything the trail still has. If retention has removed later records meanwhile, a GAP says from
  when to when. Its count is `null`, because nobody counted.
- **Switching the feature off in the configuration does the same:** the kernel removes the row at the next start. Where
  another replica still runs the feature, that one begins to follow again.
- **After going back to an older release** nobody chains. Retention waits for up to 30 days and the delivery alert fires. Going
  forward again before that loses nothing; later there is a GAP.

### Verification

- **It runs in the background, one at a time.** A job reads a page of 500 at a time, for 20 seconds of every 30, and stores how
  far it is after each. So it ends when it has read what there was at its beginning, it can be cancelled between two pages, and
  it goes on after a restart or on another replica.
- **It checks four things:** each entry follows the one before; the entries of one record can follow each other; the newest one
  is what the trail says; and heads from outside, when given, are entries of this chain.
- **The second is needed because a changed record is chained again,** like one that got its outcome. A pending record gets its
  outcome once, and nothing else of it changes. After that only a refusal goes on counting. A record that has its outcome
  and says something else later is a finding, also while the change is not chained yet.
- **A place in the trail that was never given out is a finding.** The trigger that gives them out can be got round, and a record
  above every place that was given out would never be chained nor looked for. The limit is the newest transaction id in the
  database with its offset ([ADR-0296](0296-positions-survive-a-dump-and-restore.md)), read after the records. It is not the horizon up to which records are
  chained, which waits for open transactions.
- **A record whose oldest entry follows one that is more than 7 days younger is not provable.** The chain's retention can have
  removed the entry of what it said before. It makes the verdict `INCOMPLETE`, because a record that really got its outcome
  so late looks the same once its pending entry is gone. Two rare cases are honest too: a record of a replica whose clock was
  more than 7 days ahead makes those after it look late, and so does the upgrade that repairs the positions of an old restore
  ([ADR-0296](0296-positions-survive-a-dump-and-restore.md)) when the chain is turned on after it.
- **The kind of an entry is not hashed,** so a GAP or an ANCHOR counts only with exactly the fields of one and about no record.
- **The verdict keeps apart what is out of reach and what is missing.** If every installation with a retention got a warning,
  nobody would read it.
  - `VERIFIED`: every entry from 1 on and every record of the trail.
  - `VERIFIED_WITHIN_RETENTION`: everything that has to be there. Older entries or records are out of reach because retention
    removed them or the chain began later. The ranges and counts say how far it reaches.
  - `INCOMPLETE`: what was checked holds, but something that has to be there could not be checked: a GAP, a record that is not
    chained ten minutes after it was written, something that is not provable, or a given head that is too old.
  - `BROKEN`, with the finding of the lowest entry and how many there are.
- **What is missing counts as removed by retention only when a purge explains it.** The mark that retention leaves is one
  value that anybody with access can change. So a purge has to have an audit record (`PURGE_STORE`) with a cutoff that reaches
  the record, and for the chain's own oldest entries the same, or the record of turning it on. The present setting is not
  asked: a retention that was longer or shorter last week would make a false finding, or hide one.
- **That record counts only with an entry that the same verification checked,** and is read from the entry. So nobody can make
  one up and hide it: with a negative id, with the id of another record, or at a place that is chained already. It also has to be
  possible: not from the future, and with a cutoff that is at least the shortest retention before it, 30 days for the trail and
  7 for the chain. Ten minutes are allowed for clocks that differ.
- **What only a purge explains that is not chained yet is not provable,** and the verdict is `INCOMPLETE`. A real purge during
  the verification looks like a made-up one until it has an entry. The next verification can say it.
- **Every record is read, whatever its id.** The table does not keep an id from being negative or from being there twice. A
  second record with the same id is a finding.
- **A record that an active legal hold kept from the start was not removed by retention.** The hold has to have been placed before the
  record was 30 days old, because no purge can have come before it then.
- **Hashes that older releases wrote into some parameters** are no longer read from the trail. A record that was chained with one
  is compared without it.

### What it does not prove

- **Without a head from outside:** that the newest entries were not deleted with their records, or the whole chain computed anew.
  Chain and trail then agree. Until the chain is forwarded, somebody has to keep a number and hash from `GET /audit-chain`.
- **That a record is true.** One that somebody inserts at the end of the trail, where the trigger puts it, is chained and then
  looks like any other. It is found when it is put between records that are chained already, or where the chain never comes. One
  with an old time below the oldest entry left is not a finding: it is counted with the records that have no entry any more. So is
  one a bit younger, when somebody also moves the place in `audit_chain` up to which entries were removed.
- **What happened to a record after its entry was removed by retention.** One that is deleted then leaves no trace. One that is
  changed is not provable, as above, but only while its time stays the same: with a new time it looks like a new record.
- **Who deleted a held record,** when the hold was placed after the record was 30 days old, or has been released, or was a
  plugin's. A purge can have come before such a hold, so the record counts as removed by retention when a purge explains it.
- **What happened before a record was chained,** usually within seconds. A record that is changed before that is chained as it
  is then, and one that is deleted before that leaves no trace. A pending record can be given a false outcome.
- **Which operation a record belongs to.** `operation_id` is not in an entry, because the format is older than it.
- **That a purge was real.** Somebody who makes up an audit record of a purge, and the mark, can delete records up to its cutoff,
  which is at least 30 days back. The made-up record has to be at a place that is chained, so it stays to be seen.
- **That a legal hold was there.** Holds are not chained. When somebody deletes one in the database, a record that it kept and that
  was deleted counts as removed by retention, when a purge explains it.
- **Anything against somebody who can write to this database when the answer is read.** The progress and the verdict of a
  verification are rows in it and can be changed. The limit up to which places were given out is one too: raising it makes a
  hidden record look late, so the verdict is `INCOMPLETE` instead of `BROKEN`. What shows this is a head kept elsewhere, compared with a
  copy of the chain elsewhere.
- **During a rolling upgrade** an older instance can drop a month without seeing that the chain was turned on in that second.
  Records in it are then lost without a GAP. Turn it on once every instance is upgraded.

### Retention and legal holds

- **The chain is a store of its own, 90 days by default** and at least 7. An entry is a copy of an audit record with personal data
  in it, so it is not kept for ever unless somebody says so. It has to be set beside the retention of the trail: neither
  follows the other, and a longer one here keeps copies of records that the trail has given up.
- **Entries go from the oldest on.** The number of the oldest one left, and the hash it links to, are kept. So the rest is still
  provable, and so is a head of just before.
- **Legal holds do not keep entries.** A hold keeps its record in the trail, which is what it promises. A chain cannot keep one
  entry without all that follow, so a hold on one user would keep copies of everybody's records past their time. What is lost
  is the proof for a held record that is older than the chain's retention, and verification counts those.

### Who may

- **`audit:chain`,** a global permission, to turn it on and off, see how it stands and verify it. `audit:export` exists already,
  per cluster, for the file. No built-in role is given `audit:chain`; the administrator's role holds everything.
- **It shows no audit record.** Entries are listed with number, kind, time, hashes and the id of the record, and a finding names an
  entry and an id. Who may read the record itself is decided where it always was.
- **Turning it on is not held** for approval: it only adds evidence. **Turning it off is `audit-chain.stop`, `GATE_INTEGRITY`:**
  with any approval policy a second person is asked. **A shorter retention of the chain is the same:** `settings.apply` carries
  `GATE_INTEGRITY` for it, which a module can now say of its own settings (`EvidenceSetting`). A longer one is an ordinary
  setting. A shorter retention of the trail itself carries it too: it deletes the records the chain is there to protect.

## Consequences

- **What it costs when on:** each record is stored once more, twice when it was pending first. That is about 1 kB an entry with its
  indexes for an ordinary record, so roughly 2 kB for each audited action, for as long as the chain's retention. That is an
  estimate from the format, not a measurement. Turning it on copies what the trail has of the chain's retention, a few thousand records a second at
  most, and the delivery alert fires while it is more than an hour behind.
- Verification reads the whole chain and the whole trail once, and what is not chained yet once more when something is missing
  that no entry explains, and again only when a purge removed something meanwhile.
- A chain that is filled from elsewhere needs an audit record that explains where it begins, or records of the trail that are
  older are findings.
- An entry that cannot be written stops the chain at that record. It is tried again, at most every 5 minutes, and is shown and
  alerted on. It is never skipped.

## Alternatives considered

- **Hashes in the audit records.** A record would need the hash of the one before while it is written, so every audited action
  would wait for every other. A record also changes when it gets its outcome.
- **Hashes only, without the body.** It needs half the space, but nothing is left to show what a changed record said, and what is
  forwarded later could not be read from it.
- **A place of its own instead of a row in `audit_receiver`.** An older replica would not wait for it.
- **Keeping the row while the chain is off, to count what is lost.** Retention, or an alert, would go on waiting for something that
  nobody wants.
