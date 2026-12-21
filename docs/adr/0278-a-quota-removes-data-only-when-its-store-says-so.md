# ADR-0278: A quota removes data only when its policy says so

- **Status**: accepted (amends [0134](0134-one-data-lifecycle-for-every-store.md))
- **Date**: 2026-12-21
- **Deciders**: Mahdi Amirabdollahi

## Context

ADR-0134 gave every store a quota that raises an alert. Broker events later got a quota that also removes the oldest
rows, and the setting of every store then said that housekeeping removes the oldest data over it. Only that one store
did. The three stores measured in bytes, which are the largest, kept growing, and so did the ones counted in rows; some
of those hold live state or the audit trail, which a quota must not touch.

An installation may have had a byte quota for months as a warning. Enforcing it on upgrade would delete data nobody
decided to delete.

## Decision

- **A store that can remove its oldest data has one more policy setting, `quota-trims`.** It is off for a store
  measured in bytes and on for one counted in rows, so an upgrade changes nothing. The other stores only warn, and
  their setting says so.
- **Metric samples and the message index drop whole days**, because a deleted row gives no space back. Today and the
  shortest allowed retention always stay. **Captured payloads** are stripped, and their events stay.
- The audit trail has no such setting, on purpose.
- A plugin's store takes part by overriding `trimOldest` or, for a quota in bytes, `trimOldestBytes`.

## Consequences

- A trim of whole days can leave a store up to a day's data below its quota.
- A quota on the message index can remove what a subscription's own retention would keep; a search that reaches past
  the oldest day says so.
- When what must stay is already over the quota, nothing more is removed and the alert stays open.
