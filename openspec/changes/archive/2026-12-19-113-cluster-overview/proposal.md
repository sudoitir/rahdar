## Why

Each system grew its own way into a cluster. A cluster's address redirects to Topology, which carries the only health line and attention list, and their figures are chosen per system: Kafka shows topics and partitions, Artemis its serving pairs, RabbitMQ alarms and shovels. Backlog, rate, consumers and dead letters exist only on the estate Dashboard, and recent activity is spread over Audit, Events and Alerts. An operator in a mixed estate relearns the cluster page for each system, and has to visit four pages to answer "is this cluster all right, and if not, what do I do first?".

## What Changes

- A cluster opens on a new **Overview**, the first entry of Observe (`g g`), with one anatomy on every system: **Health**, **Needs attention**, **Key figures**, **Recent activity** and a compact **Nodes** list. The Topology redirect is removed.
- Health states the verdict in words (Healthy, Degraded, Critical, Unknown, Unreachable, Not contacted yet), how many nodes answered, the cause notes (at most five, then "and N more"), freshness and the one next action (the connection settings for a rejected account, Topology for a node problem). The cluster's health evidence that the issue called "diagnostics" lives here; the installation's support bundle is not touched.
- Needs attention merges firing alerts, the system's own attention rows, open setup-review findings and stalled subscriptions into one list, most severe first, at most 20. "Nothing needs attention" is said only of a complete read; a source the operator may not read is named with the permission it needs; a source that did not answer in time is named.
- Key figures are the same tiles on every system: nodes answered, messages waiting, in flight, consumers, rate with a one-hour sparkline, dead letters and firing alerts, each exact, an estimate ("at least"), or "Not reported" with its reason, never zero. A second row holds the figures the system declares (today the topology strip's items).
- Recent activity merges the last 10 console changes, alert firings and resolutions and broker events.
- New endpoint `GET /api/v1/clusters/{clusterId}/overview`, one bounded read assembled on the server from neutral sources, each time-boxed so a slow source makes the Overview partial, never slow.
- New shared parts in `web/src/ui/overview/` (`HealthSummary`, `AttentionList`, `FigureBand`, `ActivityList`, `OverviewSkeleton`, `Sparkline`). Topology replaces its `HealthStrip` and `AttentionSection` with them; Metrics' "Current values" becomes a `FigureBand`; Setup review heads its page with a `HealthSummary`. The cluster header no longer repeats a health notice on a page that shows `HealthSummary`.
- A new platform contract, `ClusterSignalSource`, through which alerting, setup review and broker events offer attention items and activity, so the Overview depends on no feature that produces signals.

## Capabilities

### New Capabilities

- `cluster-overview`: the cluster's landing page and its endpoint: the four-part anatomy and node list, neutral figures, merged attention and activity, partial, withheld and unreachable semantics, bounds and time-boxing.

### Modified Capabilities

- `operator-ui`: Overview is a cluster's first view and its landing; the cluster's health and attention read through one set of shared parts on every page that shows them.
- `cluster-topology`: Topology is no longer the landing; its health line and attention list are the shared parts.
- `metrics`: the current values are presented through the shared figure band.
- `cluster-setup-review`: open findings are among the cluster's attention items, and the page heads with the shared health summary.

## Impact

- **Backend:** new module `feature/overview` (controller, service, views; no tables, no Liquibase). New `platform/clusters/ClusterSignalSource` with implementations in `feature/alerting`, `feature/setupreview` and `feature/events` (`events` gains `platform.clusters` as an allowed dependency). `feature/estate` gains one public per-cluster read (`EstateOverviewService.cluster(UUID)`) that reuses the digest and the caller filtering the Dashboard already does. `app/RahdarFeatures` lists the new module.
- **API:** one new read-only endpoint; no existing endpoint changes. No new problem type (the endpoint raises only the existing not-found, forbidden and unauthenticated problems), so `docs/problems.json` is unchanged. `schema.d.ts` is regenerated.
- **Database:** none.
- **Web:** new feature `features/overview`; `features/clusters` loses `ClusterLanding`, `HealthStrip` and `AttentionSection`; `features/metrics` loses `StatRow`; new `ui/overview/` parts with gallery demos.
- **Not breaking** for the HTTP API or the plugin SDK (the new parts are not exported to plugins). The cluster address showing a page instead of redirecting is a `feat`.
- **ADR-0272** "A cluster opens on one Overview assembled from neutral sources" (amends the landing clause of ADR-0234; refers to ADR-0215, ADR-0238, ADR-0245, ADR-0258, ADR-0268, ADR-0270).
- **Docs:** a guide page `site/src/guide/cluster-overview.md` in en, fa and zh, the keyboard page's table in all three, glossary terms, `docs/architecture.md`'s module map.
- No OpenBroker change, no release in between, no `Contract.VERSION` change expected.
