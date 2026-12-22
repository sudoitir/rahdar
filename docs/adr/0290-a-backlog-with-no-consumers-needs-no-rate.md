# ADR-0290: A backlog with no consumers needs no rate

- **Status**: accepted; supersedes the order of the first three rungs of
  [ADR-0089](0089-consumer-health-verdict-ladder.md); `NO_CONSUMERS` on dead-letter and expiry queues is superseded by
  [ADR-0293](0293-a-dead-letter-queue-is-judged-by-what-arrives.md)
- **Date**: 2026-12-22
- **Deciders**: Mahdi Amirabdollahi

## Context

The ladder of ADR-0089 asked for a rate first and called everything without one `INSUFFICIENT_DATA`. Kafka and RabbitMQ
report no rates, so no subscription of theirs ever got further: a consumer group with thousands of records waiting and no
members read as unmeasured, its cluster as healthy, and an alert rule on consumer health could not fire there.

## Decision

- **The ladder starts `PAUSED`, `NO_CONSUMERS`, `INSUFFICIENT_DATA`.** Neither of the first two reasons about a rate. The
  rest of the order stays. A backlog that is itself unknown is still `INSUFFICIENT_DATA` before any rung.
- **Nothing waiting is not trouble.** A subscription with no consumers and an empty backlog keeps the verdict it had.
- **Where the system reports no rates, the alert condition treats a known backlog as settled.** `INSUFFICIENT_DATA` still
  neither fires nor resolves where a rate is only missing for now. Where none will ever come it would keep an alert on
  `NO_CONSUMERS` open after the consumers are back.

## Consequences

- A rule on consumer health can fire on Kafka and RabbitMQ, and on a new queue one sweep earlier than before.
- Those systems still never read as `STALLED` or `HEALTHY`: both need a rate.
