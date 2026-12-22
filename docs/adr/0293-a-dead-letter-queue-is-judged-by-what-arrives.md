# ADR-0293: A dead-letter queue is judged by what arrives

- **Status**: accepted; supersedes the second rung of
  [ADR-0290](0290-a-backlog-with-no-consumers-needs-no-rate.md) in part; amended by
  [ADR-0299](0299-an-operator-says-that-a-queue-needs-no-consumers.md)
- **Date**: 2026-12-22
- **Deciders**: Mahdi Amirabdollahi

## Context

Nobody is meant to consume a dead-letter or an expiry queue, and any message in one made it `NO_CONSUMERS`, the worst
verdict there is: the Dashboard flagged the cluster, Flow drew a fault and an alert rule on consumer health fired, for as
long as the message was there. Hiding such queues would be wrong too. New dead letters are often the first sign of a broken
application, and on Artemis and ActiveMQ Classic these queues have no retention: they grow until the broker blocks its
producers.

## Decision

- **Only the broker's settings make a queue one of these.** The dead-letter and expiry destinations the discovery tier
  stores are asked, never a name. Settings that were never read leave the verdict as it was.
- **Artemis and ActiveMQ Classic only.** RabbitMQ names an exchange, not a queue. A Kafka group on a dead-letter topic is a
  reader somebody built, so its absence is a fault.
- **Dead letters are judged by arrivals over 24 hours**: `DEAD_LETTERS_ARRIVING`, severity 4, or `NO_CONSUMERS_EXPECTED`,
  severity 1. An hour would clear a burst of the night before anybody is awake. Where arrivals are not measured the verdict
  is `INSUFFICIENT_DATA`, which leaves an alert as it is.
- **Arrivals are the increases of the enqueued counter**, or of the backlog where there is no counter. Across a failover and
  a counter that started again the backlog is read, because a pair shares its journal and not its counters. A queue first
  seen on a broker that was sampled before, itself or its pair and however long ago, arrived with everything it held:
  brokers create these queues with their first message.
- **Expired messages need nobody**, unless the queue had a consumer within the stored history. Then it is a work queue that
  lost its consumer.
- **A ceiling.** Above `rahdar.consumer-health.quiet-up-to` messages, 100,000 unless set, it is `NO_CONSUMERS` again. A
  pair counts once, by its newer reading, because a lost node's last one stays beside its partner's.
- **One judge**, `UnattendedQueues`, answers consumer health and Flow. The Dashboard, the cluster overview, the alert
  condition and `diagnose` follow consumer health. New dead letters have a sentence of their own there, below work that
  stands still, and are never called stalled.
- **Rules on backlog, consumer count and rates do not change.** Their operator named the measure.

## Consequences

- Alerts on `consumerHealth` that fire on such a queue at rest resolve once after the upgrade. Rules at severity 4 still
  fire while dead letters arrive.
- An expiry queue whose consumer stays away turns quiet, and its alert resolves, once the last sample of that consumer is
  older than the metrics are kept. The ceiling still holds.
- A dead letter keeps its queue in view for a day, and with it the cluster.
- A dead-letter address set by a more specific match, and a custom dead-letter queue of ActiveMQ Classic, are not known, so
  they are judged as before.
- Expired messages are counted apart from dead letters.

## Alternatives considered

- **Hide them** on the Dashboard: alerts, Flow and the assistant would still disagree with it, and growth would be silent.
- **Whether the backlog grows now**: one dead letter would flag and clear within minutes.
