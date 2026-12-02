## Why

The Dashboard, the estate's landing page, shows one table of subscriptions across clusters. It has no alerts, no trend, and nothing that says which broker to look at first. An operator with twenty clusters opens each one to find the problem. Everything the page needs is already in Rahdar's scrape cache: cluster health, firing alerts per cluster, metric history, subscription depths and consumer verdicts. A cross-broker view read from that cache costs the brokers nothing.

## What Changes

- **The Dashboard says what needs attention across every broker.**
  - An attention list covers firing alerts, unreachable clusters, degraded clusters and approvals the viewer can decide. Each entry opens its cluster or view.
  - Totals say whether they are exact or an estimate.
  - A table of clusters is grouped by system, showing health, nodes, backlog, in-flight messages, consumers, dead letters, alerts and a one-hour rate sparkline.
  - It lists the top backlogs, stalled subscriptions and recent changes. Each recent change links to its event in that cluster's audit.
- **New endpoint `GET /api/v1/estate/overview`.** It serves the whole page in one bounded response, built from the scrape cache, never from a live broker call. It is filtered to what the caller may see: totals count only readable resources, a stale or unreachable cluster says so, and neither is ever shown as zero.
- **Global find.** `GET /api/v1/estate/find` finds a destination, topic, subscription or group by name across every cluster the caller can see. It is offered in the command palette on every page, and from a button on the Dashboard.
- **Discovery caches more.** The scrape's discovery tier now caches each cluster's dead-letter and expiry destinations and its destination names.
  - The dead-letter view reads that cache instead of reading the broker's address settings on every request.
  - Find covers a topic or address that no subscription reads.
- **Cluster summaries gain fields.** `GET /api/v1/clusters` now includes `reachability`, `healthCause` and `lastSeenAt`, so an unreachable cluster can be told apart from a degraded one.
- **New assistant tool `estate_overview`.** It returns the same view as the endpoint, without sparklines.
- **BREAKING:** The estate-wide Subscriptions table moves from the Dashboard to its own estate page, `/subscriptions`, under Messaging. Its filter, cluster, sort and page now live in that page's address. A bookmark of `/?q=…` opens the Dashboard; change it to `/subscriptions?q=…`.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `estate-view`: the Dashboard becomes an attention-first estate overview; adds find across clusters.
- `authorization`: the estate overview and find are filtered to the caller.
- `dlq-management`: dead-letter destinations are read from the discovery cache.
- `scrape-scheduling`: discovery caches dead-letter destinations and destination names.
- `data-freshness`: the Dashboard states its own freshness and each cluster's.
- `mcp-server`: adds the `estate_overview` tool.
- `operator-ui`: the estate sidebar gains Subscriptions under Messaging, and adds the Dashboard's layout and states.

## Impact

- **Backend:**
  - New `feature.estate` module.
  - `platform.scrape`: two cache tables in its baseline changeset, plus discovery-tier writes.
  - `platform.clusters`: new fields on `ClusterSummary`.
  - `feature.resources`: the roll-up takes kind ids from the cluster's registered kinds, not from a broker connection.
  - `feature.messages`: the dead-letter view reads the cache.
  - `kernel.audit`: one recent-changes query across clusters.
- **Web:**
  - New `features/estate`.
  - `features/clusters` no longer fills the Dashboard.
  - The sweep covers the new and moved pages.
- **API:** two new endpoints and new `ClusterSummary` fields, all additive. The Dashboard's address no longer carries the subscriptions table's state.
- **ADRs:** ADR-0238 (the estate overview digest) and ADR-0239 (discovery caches destinations). It builds on ADR-0235, 0127, 0056, 0149 and 0215.
