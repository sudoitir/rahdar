# ADR-0280: Each channel sends its own notifications, outside a transaction

- **Status**: accepted (amends [0036](0036-notification-delivery-queue-and-channel-signing.md))
- **Date**: 2026-12-21
- **Deciders**: Mahdi Amirabdollahi

## Context

ADR-0036 claimed up to 20 due rows under `FOR UPDATE SKIP LOCKED` and sent them one after another in that
transaction, and called the sequence a matter of throughput. It was one of correctness. A channel that times out keeps
the transaction idle; after 60 seconds Postgres ends the session, and the rollback also undoes the rows already sent.
The next pass sends them again, and their attempt count is undone as well, so they never go dead. The rows of a dead
channel also filled the batch ahead of every other channel.

A retried alert could arrive after its own resolution, which leaves an incident open at a receiver that ignores a
resolution without one.

## Decision

- **A claim is a lease.** A row is claimed by moving `next_attempt_at` forward and committing. No schema change, and a
  replica of the previous release skips a leased row because it is not due.
- **One worker per channel**, started by the dispatch job and not awaited by it.
- **Every send has a time limit** inside its lease, because no sender bounds a whole delivery by itself.
- **A failure is recorded only while the lease holds; a success always**, because the message did go out.
- **A delivery waits while an older one of the same rule and channel is pending.** A receiver's `Retry-After` is
  kept between the first and the longest backoff: it can neither use up every attempt at once nor hold a resolution for
  days.

## Consequences

- Delivery is at least once. A process that dies between sending and recording sends again when the lease ends.
  Webhook and PagerDuty receivers get the same key both times; Slack, Teams and email show a second message.
- After such a death a delivery waits up to its lease, about two and a half minutes, before it is tried again.
- A delivery on its way reads as waiting, with its lease as the next attempt.
