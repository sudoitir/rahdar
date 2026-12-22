# ADR-0292: An alert ends with its rule, and its history outlives it

- Status: accepted
- Date: 2026-12-22

## Context

A disabled rule was not judged any more, so what it had firing stayed open for ever, on the Alerts page and at whoever was
paged. Deleting a rule deleted everything it had ever fired, by a cascade, and the notifications still waiting to be sent.

## Decision

- Switching a rule off, or deleting it, ends its open alerts in the same transaction, with the reason, and tells its
  channels that they are over. A job ends what an earlier release left open.
- `alert_firing` and `alert_delivery` keep the id of their rule without a foreign key. A firing keeps the rule's name.
- An acknowledgement and notes belong to one alert, not to its rule: when it fires again, nobody has it.

## Consequences

- History is removed by its retention only. An alert of a deleted rule is shown to those who read every subscription of
  the cluster, because nothing says any more what the rule watched.
- During a rolling upgrade the previous release can still delete a rule without ending its alerts; the job ends them within
  ten minutes.
