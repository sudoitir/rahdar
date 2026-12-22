# ADR-0303: A list says when it may be shorter than the truth

- **Status**: accepted
- **Date**: 2026-12-22
- **Deciders**: Mahdi Amirabdollahi
- **Extends**: [ADR-0258](0258-a-clusters-features-come-from-one-ledger.md) (the row its assessment stores),
  [ADR-0017](0017-cross-node-aggregation.md) (a node that fails now leaves a trace)

## Context

Brokers leave things out of a list without saying so. Kafka drops every topic, group and transactional id the account may
not describe, on every release. A list read from several nodes was short of the rows of a node that did not answer. Both
looked complete, or empty, and an operator who deletes a topic because "no group reads it" acts on that.

## Decision

1. **A list carries its gaps.** `ListGap` says whether rows are known to be missing or may be, why, what to grant and the
   command. It stands beside the rows in every list envelope, in REST and MCP, and is absent when there is none, so a
   complete list looks as it did. Rows hidden by the caller's own Rahdar permissions are no gap.
2. **What the broker hides is asked in the background**, by the replica that owns the cluster, through the
   `ListVisibility` extension of its system: when it takes over, after a change, on **Check again**, and every ten minutes. A
   page view asks nothing. The answer is stored beside the feature ledger with a digest of the account, because a replica of
   the previous release edits a connection without knowing the column.
3. **A gap needs evidence.** An empty list is none, and neither is a missing right on the cluster: an account may see every
   group without it. When the brokers do not answer, the last answer stands.
4. **On Kafka the evidence is a refusal.** Kafka hides a name in a list but refuses it when it is asked about, so it is asked
   about a random name nobody uses. Refused: the account sees only what it was granted. An account that may read the ACLs
   may describe the cluster, and Kafka then lists every group to it; for topics and transactional ids it is also asked
   about names the rules are on, those that deny first, at most twenty and none after a refusal, since each refusal is a
   line in the broker's log.
5. **Asking creates nothing.** A coordinator asked about a name the account may describe creates its internal topic where
   there is none. So it is asked only when that topic, or a group or transaction, is visible. A cluster without the topic has
   nothing to hide. Where neither is known, the list says that there may be more, and to grant `Describe` on that topic,
   which settles it.
6. **The grant is the one that makes the list work.** `Describe` on the cluster also lists every group, but Kafka then refuses
   their members and offsets and the page fails, so the grant for groups is on the groups.
7. **No command where it could do harm.** With `allow.everyone.if.no.acl.found`, a first ACL on every topic takes access from
   everybody who had it because no ACL named theirs. Where only some names are refused the gap says so and offers no
   command.
8. **A node that failed is a gap of its own**, and so is one that no management address was found for, unless it is a backup
   or its partner answers in its place. The list fails only when no node answered.
9. **This is not `REFUSED`** (ADR-0294). That says the broker refuses a feature; here the feature works and its answer is short.
10. **The preview of deleting or truncating a topic carries the gap too**, and so does the note its approver reads: a group
   that the account cannot see loses its offsets or records like the others. It informs and does not block.

## Consequences

- An account that is meant to see little gets one quiet line on each list, for good.
- A right that is granted or withdrawn without **Check again** shows within ten minutes.
- Not noticed on Kafka: a rule beyond the twenty names, a rule that denies some topics where the account may not read the
  ACLs, and a custom authorizer that hides names its rules do not mention.
- Alerts, health and overview totals still count what is listed.

## Alternatives considered

**Compare the topics with those in the brokers' log directories.** It would count the hidden ones, but the answer is large on a
big cluster, needs a right on the cluster, and topics made between the two reads look hidden.

**Read what the account is authorized to do from the describe calls.** That covers only what is already visible.

**Warn whenever the account has no right on the cluster.** It would warn accounts that see everything.
