# ADR-0283: Emergency brakes are recorded and never held

- Status: accepted. Amends [ADR-0179](0179-an-approval-gate-in-the-service-layer-asks-one-provider.md): a few operations
  pass the gate without being asked about.
- Date: 2026-12-22

## Context

Every change is now an operation, so every change can be held, denied by a provider, or refused because the provider does
not answer. For a few of them that does harm. Someone who sees a stranger in a colleague's account has to end that
session now, not after a second person was found.

## Decision

The engine keeps a fixed list, `EmergencyBrakes`. An operation on it runs at once and is recorded like any other, whatever
is armed: no provider sees it, and one that is gone does not block it. The permission is still checked.

| Type | Why waiting harms |
| --- | --- |
| `user.session.end`, `user.session.end-all` | whoever took over an account keeps it |
| `token.revoke-any` | a leaked token keeps working |
| `cluster.check-features` (first `cluster.reset-write-evidence`, ADR-0291) | a feature the broker refused stays blocked in the console, and it changes nothing on the broker itself |

- **An operation cannot put itself on the list**, and neither can a plugin. A method on `GatedOperation` would let the
  author of a change decide that nobody reviews it.
- **Nothing on it may carry `GATE_INTEGRITY`.** The boot asks each one for its traits without parameters, and fails when
  they hold it or depend on the parameters.
- **Its endpoint does not document the held `202`**, because it never answers one.

## Considered and left out

- `user.disable` can take an approver away, so it is `GATE_INTEGRITY` and stays held. Ending the user's sessions and
  revoking their tokens is what is needed at once.
- `plugin.disable` can switch off the provider itself.
- `kafka.connector.control` and `kafka.partition.cancel-reassignment` can stop something harmful, but they also stop
  something that was meant to run.
- Stopping a bulk run or a transfer is not an operation of its own: it only ends one that was allowed.

## Consequences

A policy that held the revocation of someone else's token no longer does.
