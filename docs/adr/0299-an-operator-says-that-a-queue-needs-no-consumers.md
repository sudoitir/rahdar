# ADR-0299: An operator says that a queue needs no consumers

- **Status**: accepted
- **Date**: 2026-12-22
- **Deciders**: Mahdi Amirabdollahi
- **Amends**: [ADR-0293](0293-a-dead-letter-queue-is-judged-by-what-arrives.md) (an operator's word comes before the broker's
  settings)

## Context

ADR-0293 recognises only what the settings of Artemis and ActiveMQ Classic name. An audit copy, a parking queue, a group
that runs once a month and every dead-letter queue of RabbitMQ stayed in trouble for ever, and a busy system's dead-letter
queue, where a few always arrive, had no way out either. A recognised queue that somebody does consume could not be
corrected.

## Decision

- **A mark on one subscription**: how many messages may wait there with nobody attached, and an optional note. No pattern, no
  end date, no reason to choose from.
- **The mark wins, both ways.** Up to the limit the verdict is `NO_CONSUMERS_EXPECTED`, also while dead letters arrive. Above
  it, it is `NO_CONSUMERS` and the cause names the limit. **0 says that consumers are expected**, so the queue is ordinary
  work even where the settings name it. Without a mark the settings speak again.
- **It answers only for a queue with nobody attached.** Paused, stalled and slow are judged as before, and rules on backlog,
  growth and rates do not change.
- **It is the only thing that quietens a Kafka group.**
- **Its key is the name `subscription_snapshot` keeps the subscription under**, not its canonical id. That name is unique in a
  cluster and has the virtual host or the group in it, but not the kind, so a RabbitMQ queue created again as a quorum queue
  keeps its mark. A mark goes with its cluster, not with its queue.
- **`subscription:update` makes it.** It is audited with what it was and is, and held by the approval gate as
  `subscription.quiet-mark`. No MCP tool makes one: an assistant must not quieten what it was asked to look at.
- **It is seen at once.** The replica that made it drops what it had judged and tells the others over the bus. An answer that
  was being built from before the change never takes the place of a newer one.
- **Of two changes made at the same moment, the second is refused**, the very first mark included, so the audit always says what was
  replaced.

## Consequences

- The lists of subscriptions, consumer health and `diagnose` carry the mark, and the lists filter on it, so nothing is
  hidden.
- A mark on a queue that is gone waits, unseen in the lists, for a queue of that name.
- On Artemis two addresses that each have a queue of one name on different nodes share a mark, as they share an id.
  What waits in both is counted together, so they have one verdict.

## Alternatives considered

- **Patterns**: they quieten queues that do not exist yet.
- **The mark silences only what recognition does not know**: the dead-letter queue that is never quite at rest stays red.
