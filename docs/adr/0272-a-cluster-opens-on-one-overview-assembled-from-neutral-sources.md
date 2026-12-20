# ADR-0272: A cluster opens on one Overview assembled from neutral sources

- **Status**: accepted
- **Date**: 2026-12-19
- **Deciders**: Mahdi Amirabdollahi
- **Amends**: [ADR-0234](0234-one-topology-screen-for-every-system-read-as-one-neutral-model.md) (Topology is no longer the page a cluster opens on)
- **Relates to**: [ADR-0215](0215-cluster-health-is-formed-per-system.md), [ADR-0238](0238-the-estate-overview-is-a-digest-of-the-scrape-cache-filtered-per-caller.md), [ADR-0245](0245-the-estate-charts-read-history-in-one-cached-per-caller-read.md), [ADR-0270](0270-the-header-carries-the-place-the-sidebar-carries-the-views.md)

## Context

A cluster's address redirected to the first view its system offered, which was Topology. Topology carried the only
health line and attention list, and each system chose its own items for them. The figures an operator checks first
(messages waiting, rate, consumers, dead letters, firing alerts) appeared only on the estate Dashboard, and recent
activity was split across Audit, Events and Alerts. An operator working across Artemis, Kafka, RabbitMQ and
ActiveMQ Classic had to relearn the cluster's first page for every system.

## Decision

1. **A cluster opens on its Overview.** The cluster's address renders the Overview, the first entry of Observe. Topology
   remains a view of its own and is no longer where a cluster opens.
2. **The Overview has one layout on every system:** Health, Needs attention, Key figures (a shared row, then the
   system's own row), Recent activity, and Nodes. No system contributes layout. A system contributes data only: its
   health evaluator (ADR-0215) and its topology graph source (ADR-0234), whose strip items become the system's figures
   and whose attention rows join the list.
3. **The server assembles the Overview in one bounded read,** `GET /api/v1/clusters/{clusterId}/overview`, in a new
   `feature.overview` module.
   - The shared figures come from the estate's per-cluster digest of the scrape cache (ADR-0238), through a public
     method of the estate module.
   - Alerts, setup-review findings and broker events reach it through a new `platform.clusters.ClusterSignalSource`
     contract, so the Overview depends on no other feature.
   - Console changes come from `kernel.audit`.
4. **Each source is time-boxed.** A source that does not answer in time makes its section `PARTIAL` or
   `UNAVAILABLE`, with the reason in words. A section the caller may not read is `WITHHELD` with the permission it
   needs. Neither delays the page.
5. **A figure is never zero by default.** Every figure states whether it is exact, an estimate ("at least"), not
   reported by the system, withheld, or unavailable, with a reason whenever it is not exact.
6. **Topology, Setup review and Metrics use the same parts** (`web/src/ui/overview/`), so a verdict, an attention row
   and a figure read the same on every page.

## Consequences

- A new system gets a complete Overview without layout code. It only needs the evaluator and graph source it must
  already provide.
- The Overview takes one topology read permit per refresh. The 5 s shared read means Overview and Topology together do
  not double the broker load.
- The estate module gains a caller. Its per-cluster digest becomes public API, and changing that digest must keep the
  Overview's figures honest.
- `ClusterSignalSource` is internal, not `@PluginApi`. Giving plugins a way to add attention items or activity is a
  later decision.
- The estate Dashboard still uses its own parts. Moving it onto `ui/overview` is left to the Dashboard's own change.

## Alternatives considered

- **Compose the page in the browser from the existing endpoints.** That is five or more requests per paint, each with
  its own error state. It cannot be bounded or cached, and a later assistant tool could not reuse it.
- **Keep Topology as the landing page and grow its strip.** That mixes where things are with what is wrong, and the
  strip stays chosen per system.
- **A per-system overview panel through a slot.** That is the relearning this decision removes, and every new system
  would need layout code.
- **Fold Setup review and Metrics into the Overview.** Both are working pages with their own address state (filters,
  acceptances, ranges). The Overview summarises them and links to them.
