# ADR-0315: A plugin can add a kind of cluster

- **Status**: accepted
- **Date**: 2026-12-25
- **Deciders**: Mahdi Amirabdollahi
- **Amends**: [ADR-0102](0102-the-plugin-api-is-published-to-central-and-npm.md) (what guards the plugin API)

## Context

A plugin can bring its own pages, tables, jobs and permissions. Access, metrics, alerts, the live stream and boards all
belong to a broker cluster, though, so a plugin for anything else (a service, a cache, a database) has to rebuild
registration, secrets, health and charts, and cannot put anything on a board. One contract number, compared for equality,
also refuses every older plugin whenever any part of the API breaks.

## Decision

1. **A plugin declares kinds of cluster** (`clusterKinds` in `plugin.json`, a kind id is `<plugin id>:<name>`). Its clusters
   are registered on the same page as brokers and stand in the same list. There are three levels: Rahdar draws the form
   from declared fields, the plugin draws its own form or steps, or the plugin does everything.
2. **They are stored beside broker clusters, not among them**, in `platform.pluginclusters`. Ids share one space, so
   grants, audit, metrics and the stream take them as they are. Brokers never depend on a plugin being there: when it is
   off, its own clusters are unavailable and nothing else changes. Broker screens stay for brokers.
3. **One vocabulary for all areas.** `PluginClusterKind` is what a plugin implements, `ClusterAccess` what it gets to reach a
   cluster, `PluginClusters` the bean it asks. `FieldSpec` describes a field wherever a plugin declares one. A metric says
   what it is `of`: `broker`, a kind, or `installation`. One replica owns each cluster and polls it, and metrics and
   alerts follow that poll.
4. **What a plugin can compile against is a committed file**, `docs/plugin-api.txt`, written by a test. Every pull request is
   compared with the newest release: a member that is gone, a constant with another value, or one more method to
   implement needs a raised contract. japicmp compares with Maven Central only when a version is published there, which is too late, and
   stays until the contract number itself is replaced.

## Consequences

- The estate has two collections in the API, and one list on the screen.
- A type becomes plugin API by `@PluginApi` alone. `kernel.core` depends on no module, so its two exceptions that the
  guards throw are named in `PluginApiTypes`.
- A member that needs or hands out one of Rahdar's own types is left out of the file, and so is a bean's constructor:
  neither is for a plugin.
- Point 4 comes with this record. Points 1 to 3 are the direction, and are built after it.

## Alternatives considered

- **Plugin clusters as rows of `cluster`.** Most broker features assume a driver behind every row, and a replica
  without the plugin could not judge the row's health.
- **A driver loaded from a plugin.** It fits a message broker only, and is a separate question.
- **A small API artifact.** Many API types are beans with internal collaborators, so it would split interfaces across the
  kernel. The committed surface gives the same guarantee.
