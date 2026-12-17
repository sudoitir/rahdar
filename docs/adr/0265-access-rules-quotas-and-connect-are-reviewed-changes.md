# ADR-0265: Access rules, client quotas and Kafka Connect are reviewed changes

- **Status**: accepted
- **Date**: 2026-12-17
- **Deciders**: Mahdi Amirabdollahi

## Context

A Kafka cluster is run through three things that decide who may use it, how much, and what moves data in and out
of it: ACLs, client quotas and a Kafka Connect cluster. ACLs were previewed and gated. Quotas and Connect were not
in Rahdar at all. The three share a risk the topic and group changes do not: a change reaches clients Rahdar cannot
list (a default quota covers every user without its own), a connector's settings carry secrets that Connect returns
in clear, and Connect has no dry run for a write. The OpenBroker driver now serves quotas and Connect as Kafka facets
with previews and etags (OpenBroker ADR-0050).

## Decision

1. **One model for all three.** A change has a preview that writes nothing, in words and with an etag; an apply that
   carries the etag, is refused as stale when the state moved, is a held confirmation (an add-only ACL change too),
   goes through the approval gate where it is on, and is audited with the state before and after. A change released
   after approval checks the etag again and calls nothing when it is stale. A preview needs the write permission, so a
   read-only role is refused before any broker call.
2. **The ledger decides what is offered.** ACLs need capability `kafka.authorizer`, quotas `kafka.client-quotas` and
   Connect `kafka.connect` (features `kafka.acls`, `kafka.quotas`, `kafka.quotas.manage`, `kafka.connectors`,
   `kafka.connectors.manage`). The ACL list no longer answers an empty page with an `available` flag; a call that
   races the ledger gets the `acls-unavailable` problem. A Connect endpoint that is registered but does not answer
   keeps its entry, and the list says `reachable: false` with the reason and when it was last seen.
3. **Permissions.** `quota:read|write` and `connector:read|write`, a write implying its read. Viewer reads both,
   Operator reads both and changes connectors, and changing quotas stays with Administrator like `access-rule:write`.
4. **Quota previews give no guess.** The broker validates the change without applying it. Where the change touches a
   default, the preview has no count and says why. A change is destructive for the approver when it lowers or removes
   a limit or touches a default, so the held operation's traits depend on its parameters.
5. **Connector secrets travel apart.** A secret is accepted in a request, sorted by the driver's masking into
   `secretSet` in the held parameters, redacted from what an approver reads, and is never in a preview, an audit
   row, a message or MCP output; those show it as set, changed or unchanged. An update that does not name a secret
   keeps it, which is why the driver merges the edit into the current settings.
6. **Problem types.** `invalid-quota`, `quotas-unavailable`, `connect-unreachable`, `connector-not-found`,
   `connector-exists`, `connect-rebalancing`, `invalid-connector-config`, `connector-in-doubt`. Those that are
   not conflicts are raised as `KafkaProblemException` and answered with their type's status.
7. **MCP.** `kafka_change_acls`, `kafka_list_quotas`, `kafka_set_quota`, `kafka_list_connectors`,
   `kafka_describe_connector`, `kafka_change_connector` and `kafka_control_connector`, with `dryRun` by default,
   the preview's `etag` and a `confirm` word, on the same services. The average token budget per tool rises from
   140 to 141 for them.

## Consequences

- An operator changes access, quotas and connectors the way they change a topic's settings, and an approver reads
  what the requester read.
- The ACL list's `available` and `reason` fields are gone (a breaking API change, marked in the commit).
- A listing of connectors costs the driver one validation request per distinct plugin class.
- The quota etag covers every quota row, so an unrelated quota change makes a preview stale; that is the price of an
  effective limit depending on all of them.
- The `reachable` and `lastSeenAt` of a Connect list are kept per replica, in memory.

## Alternatives considered

- **A Rahdar-only Connect client.** Rejected with the driver's own reasons (OpenBroker ADR-0050): masking and merging
  belong in one place.
- **A count for a default quota.** Rejected: an estimate reads as a fact to an operator about to lower it.
- **Showing a secret to an approver.** Rejected: the approver needs to know that it changes, not what it is.
