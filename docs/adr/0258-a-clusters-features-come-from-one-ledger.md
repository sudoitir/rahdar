# ADR-0258: A cluster's features come from one ledger, and what it cannot do is hidden

- **Status**: accepted
- **Date**: 2026-12-12
- **Deciders**: Mahdi Amirabdollahi
- **Change**: `openspec/changes/102-show-only-what-the-cluster-can-do`
- **Amends**: [ADR-0222](0222-a-view-is-listed-only-where-its-system-has-what-it-shows.md) (its last bullet: a capability the operator could add no longer stays visible and disabled), [ADR-0244](0244-a-view-is-listed-by-what-the-system-declares.md) (`views` is replaced by the ledger)
- **Supersedes in part**: [ADR-0142](0142-supported-artemis-range-and-version-gates.md) (a write no longer skips older nodes; it waits for all of them)

## Context

Rahdar gated in five ways at once: navigation filtered by `system`, `view` and `resourceClass`; a generic not-found for a
system-only route; a capability argument to `gateFor` that disabled controls; `VersionGate`; and local "unavailable" panels in
views. An operator met all of them: a disabled button with a popover, an empty panel, a 404. Kafka and RabbitMQ also ran a
live broker probe on every cluster read, and two replicas could answer differently. The product decision is that a feature the
cluster cannot do has no menu item and is explained in one place.

## Decision

- **One ledger per cluster.** Each feature a module declares (`ClusterFeatureDef`: id, label, group, read or write,
  requirements) is evaluated against the cluster's system, kinds and verbs, the driver's `Assessment` map, node releases,
  extensions and the write evidence into AVAILABLE, UNAVAILABLE, UNKNOWN or NOT_APPLICABLE, with a reason and one remedy.
  No new OpenBroker status.
- **Assessed once, read everywhere.** The replica that owns the cluster assesses it on a one-minute tier and on events
  (registration, connection edit, refusal, release change, plugin change) and stores the row; every replica reads it. A page
  view calls no broker. A failed assessment keeps the last entries and marks them stale; a periodic downgrade needs two equal
  results; an upgrade or an event applies at once.
- **Three cases for the console.** The cluster cannot: the feature is not shown anywhere, and Supported features lists it.
  The user may not: visible and disabled with the reason. Unknown: shown and enabled (ADR-0049 D5 stays).
- **Every way in explains itself.** A direct address shows "Not available on this cluster"; the palette and a shortcut say why;
  the server refuses the same feature with 409 (404 when not applicable), so the API and agents meet the same truth.
- **A write waits for every node; a read names the nodes that do not report it.**
- **A refusal can be undone.** A credentials or node edit, or "Allow a new attempt", resets the write evidence to unknown.
- **A plugin states its remedy itself.** A plugin declares features in its own namespace and may answer a check; Rahdar renders
  the remedy it returns and knows no plugin.
- **No count line, name kept.** The section is "Supported features" and shows no "N features are off" line.

## Consequences

- One place decides; `system`, `view` and `resourceClass` leave navigation and slots, `VersionGate`, `SystemGate`,
  `ViewGate`, the capability argument of `gateFor` and the local unavailable panels are removed.
- The API, the web SDK and the plugin contract break (`capabilities`, `views`, `versionGates`; `CapabilityGate` becomes
  `PermissionGate`; `BrokerCommands.Command.requires` is a broker version). Plugins are rebuilt.
- A fixed broker takes up to a minute to light a feature up, and a downgrade up to two.
- An operator who hides everything by granting too little learns why from Supported features, and can try again.

## Alternatives considered

- **A cache per replica**: replicas disagree for a TTL, so the sidebar changes between two requests, and probes stay on the read path.
- **One status per cluster**: it cannot say "a write waits for every node" or name the nodes that do not report a read.
- **Keep `system` and `view` beside `feature`**: two mechanisms again.
- **A version table in the web code**: it drifts from the drivers.
- **Hide unknown**: it blocks a working broker.
