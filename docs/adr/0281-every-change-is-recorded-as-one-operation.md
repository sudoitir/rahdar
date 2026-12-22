# ADR-0281: Every change that passes the gate is recorded as one operation

- **Status**: accepted. Amends [ADR-0179](0179-an-approval-gate-in-the-service-layer-asks-one-provider.md): without a
  provider an action still runs without being asked about, and it is now recorded.
- **Date**: 2026-12-21
- **Deciders**: Mahdi Amirabdollahi

## Context

The gate knew every purge, access change and settings change by type, with a summary and what it changes, but only an
installation with an approval provider ever used that. Everywhere else a change left audit rows, in the vocabulary of the
service that wrote them, and a toast. Nobody could open a change, and a change that did part of its work and returned
looked like a success.

## Decision

1. **The gate records every action it runs**, provider or not, in `operation_run`: who, from where, the type, the summary,
   the display rows and how it ended. No parameters and no hash of them are kept, because nobody reads them there and they
   are where secrets are. The texts pass the content policy the audit trail follows.
2. **The outcome comes from the audit events the action wrote**, not from its return. Each carries the operation's id, taken
   from the gate's ticket, which already follows work to other threads.
3. **An operation ends when its action returned, nothing holds its ticket, and every event has an outcome.** Bulk runs,
   transfers and plugin activations need no code of their own.
4. **Not being able to record a change stops it; not being able to record its outcome never does.** A job closes what was
   missed, and what ran on an instance that is gone ends as unknown unless a failure was recorded.
5. **An approved request and its run share one id**, so one address shows both. The run's state wins once it exists.
6. **A coverage test looks at every mutating endpoint**, not only at those near a gated service. The changes that still
   bypass the gate are listed there, and the list only shrinks.

### The way back

While it runs, an operation may name the operation that puts back what it changed, as a type and an input
(ADR-0282), with the state from before in it. It is kept with the record and only offered. Putting something back is a
change of its own: previewed, authorised for whoever asks, held where a policy says so, and recorded.

- It is exact or it says what it leaves out: a partition that had no offset, a setting whose value is secret. A reset
  to offsets the log no longer holds is refused, naming the partitions.
- An operation that did part of its work offers the way back for that part.
- What a part of a bulk run offers is dropped, because it is not the way back of the whole.
- Offsets, a topic's settings and client quotas have one. A purge or a delete has none.

This stores an input, where the record otherwise keeps no parameters. The operations that offer one hold no secret in it.

## Consequences

- One insert, one read and one update for each change, which happen at human rate.
- An audit event that failed after affecting something now keeps the count. It was dropped before.
- A bulk run started while no provider was armed keeps its coverage if one is armed while it runs.
- During a rolling upgrade, changes made on an instance of the previous release are not recorded as operations.

## Alternatives considered

- **Reusing `held_operation`.** Rejected: it needs a provider, a policy, an expiry and seals.
- **A parent audit row for each operation.** Rejected: it doubles what an audit export carries, and cannot be listed or
  retained apart from the trail.
- **A handle each long-running feature ends itself.** Rejected: the ticket's lease already says when work ends.
