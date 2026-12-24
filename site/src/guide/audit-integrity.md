---
title: Audit integrity
seoTitle: "Prove that the audit trail was not changed | Rahdar"
description: "Chain the audit trail so a record changed or deleted in the database is found. Turn it on, check it, read the result, and keep its head outside."
---

# Audit integrity

The console never changes a finished audit record. Somebody with access to the database still can. The **audit chain** makes that
show: each record gets an entry whose hash includes the entry before it, so a later change breaks what follows.

You find it under **Administration → Integrity**.

## Who may {#who-may}

Reading, checking and turning the chain on or off needs `audit:chain` for the whole installation. The entries on this page never
show what a record says. No built-in role names it, so add it to a role under **Administration → Roles**.

## Turn it on {#turn-on}

It is off until you choose **Turn on the audit chain**. After an upgrade, wait until every instance runs the new release.

- It begins with the oldest record that is younger than the chain's own retention, then adds each new one, usually within
  seconds.
- An entry is a second copy of the record, with the personal data in it. Entries are kept 90 days. Change that under
  **Administration → Data**, beside the retention of the audit trail: neither follows the other.
- While the chain is behind, retention waits with old audit records, 30 days by default.

Turning it off keeps the entries. It cannot be turned off while there is an [audit destination](./audit-destinations.md). With any [approval policy](./approvals.md), a second person has to approve it. Records that
retention deletes while it is off can never be proven.

## Check the trail {#check}

Choose **Check now**. It runs in the background, one check at a time for everybody, and goes on when you leave the page.

| Result | Meaning |
| --- | --- |
| **Verified** | Every entry from the first on, and every audit record, was checked and matches |
| **Verified within retention** | The same for all that can be checked. Older ones were deleted by retention or came before the chain |
| **Incomplete** | What was checked matches, but something that has to be there could not be checked. The page says what, and what to do |
| **Broken** | Something does not match. The page names the first finding and the next steps |

Incomplete can have these reasons:

- **Records were deleted before the chain had them.** It was off or far behind then. They can never be proven.
- **Records have no entry yet.** Check again once the chain has caught up.
- **Nobody can say whether a record is as written.** A clean-up that has no entry yet looks like this, because only a clean-up in the
  chain counts as the reason why something is gone. Check again once the chain has caught up. If it stays, an outcome came more
  than a week late, or somebody changed or deleted a record.
- **A saved head is older than the oldest entry.** Compare with a newer one.

**Did not finish** and **Cancelled** say nothing about the trail.

A result is about the moment it was asked for. The page says how many entries were added since. The picture shows the same in
time: which records there are, which have an entry, and how far they were checked. With `audit:hold` it also shows what
[legal holds](./legal-holds.md) keep. A hold keeps audit records, not their entries.

## Keep the head outside {#head}

The **head** is the newest entry: its number and its hash. Copy it now and then to a place that nobody who can change the database can
reach, such as a ticket, a signed mail or a printed report.

This matters. Without a saved head, a check does not show that the newest entries were removed together with their records, or
that the whole chain was written anew. Chain and trail then agree with each other.

To use one, choose **Compare with a saved head…** and paste it, one on each line. A head stays useful until retention removes its entry,
so save a new one before that.

## When something does not match {#broken}

1. Copy the database before anything else changes it. Keep the chain on.
2. Compare the record or entry that is named with a backup, or with a [destination](./audit-destinations.md) that receives your audit trail.
3. Find out who had write access to the database.

When there is **more than one audit record with the same id**, one of them was added in the database: the console writes an id
once. Compare all of them with the backup.

When a saved head does not match, first make sure that it is of this installation and was copied whole. A database restored from
a backup also ends earlier than a head saved after that backup.

A later check can miss what an earlier one found, for example because retention removed it since. The page then points to the
earlier one.

## What it cannot show {#limits}

- Whether a record was true when it was written.
- What happened to a record before it was chained, or after its entry was deleted by retention.
- Who made a change in the database.
- That a clean-up was real: a made-up one can hide records that are at least 30 days old. The made-up record stays to be seen.

## When something goes wrong {#when-something-goes-wrong}

**"The chain is behind".** It catches up by itself. A long database transaction can hold it up.

**"Records cannot be added to the chain".** It is tried again by itself, at most every 5 minutes. The log names the cause. No record is
skipped.

**"Old audit records are being deleted".** The chain cannot be turned on in that moment. Try again in a minute.
