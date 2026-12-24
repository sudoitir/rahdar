---
title: Legal holds
seoTitle: "Keep audit records for a dispute or investigation | Rahdar"
description: "Keep chosen audit records past the retention with a legal hold: see how many records it keeps, place it, and know what a release deletes and when."
---

# Legal holds

Rahdar deletes audit records once they are older than the retention you set. A **legal hold** keeps the ones you choose for as
long as you need them: for a dispute, an audit or an investigation. They stay until somebody releases the hold.

You find them under **Administration → Legal holds**.

## Who may {#who-may}

Reading, placing and releasing holds needs `audit:hold` for the whole installation. The **Administrator** role has it. For
anybody else, add it to a role under **Administration → Roles**.

Why a hold exists is personal data. Only people with `audit:hold` read it, and those who approve or administer a request to
release. Somebody who may only read a cluster's audit log is not told that records are held.

## Place a hold {#place}

1. Choose **Place a hold**. Or open a cluster's **Audit** page, filter it to what you need, and choose **Hold records…**: the
   user, action and time are filled in. The outcome is not part of a hold.
2. Say **why**, for example with the name of the case.
3. Choose **which records**. Everything you fill in has to match, and at least one field is needed.
4. Read **It keeps** beside the form: how many records there are now, and from which months. Then choose **Place hold**. It
   counts at once and never waits for approval.

| Field | Meaning |
| --- | --- |
| **First day**, **Last day** | Whole days in the time zone you display, both included. The exact times are beside the form. Without a last day, records to come are kept too |
| **Cluster** | Empty means every cluster, and what happened to the installation itself |
| **Person** | Also what they did with an API token |
| **Action**, **Kind of target**, **Name of target** | Exactly as the audit log writes them, such as `PURGE_QUEUE` |

**No record yet** can be right, for a hold on what is still to come. Otherwise check the spelling.

At most 200 holds can be active.

## See what is held {#see}

The list shows each hold with its reason, what it covers, who placed it and when. The bars share one time axis. The dashed line
is the retention: what lies before it would be gone without the hold.

Holds also appear where they matter, for people with `audit:hold`:

- in a cluster's audit log, a held record says **Held**, and its details link to the hold;
- under **Administration → Data**, next to the retention. The preview of a shorter retention says how many records holds keep. Without `audit:hold` it says at most that some records may be kept longer.

## Release a hold {#release}

Releasing lets the retention delete what only this hold kept. That cannot be undone.

1. Open the hold and choose **Release…**.
2. Read what is deleted and when. It is counted anew each time, for the next clean-up. The rest is listed with its reason: another hold keeps it, it is not old enough yet, or a
   receiver of the audit trail does not have it yet. Such records go once it has them, or when they are too old to wait for.
3. Say why, then press and hold the button.

With any [approval policy](./approvals.md), a second person has to approve the release. Until then the hold keeps its records, and its
page says who asked. Records are then deleted at the first clean-up after the approval, and more may be old enough by then.

A released hold stays in the list under **Released**, with who released it and why.

## When something goes wrong {#when-something-goes-wrong}

**"The upgrade is not finished".** An instance of an older release does not know holds. The first one can be placed once every
instance is upgraded.

**Old records are being deleted.** Placing and releasing wait a few seconds for a running clean-up, then change nothing. Try
again.

**The number of records is not known.** Counting failed or found none in the time it has, or a plugin that may also hold records does not answer. While such a
plugin does not answer, no audit record is deleted.

**"At least".** Counting stops after a few seconds, and does not see a month whose clean-up was interrupted, so there may be more records. A hold always covers all of them.

**You go back to an older release.** Held records stay safe: the database refuses to delete audit records while a hold is active. Old
records pile up until you upgrade again or release the holds.

A hold protects against deletion by Rahdar. Somebody with access to the database itself can still delete records.
