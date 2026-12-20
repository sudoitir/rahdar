## Context

A cluster's address (`/clusters/:id/`) redirects to its first nav item, Topology (`features/clusters/ClusterLanding.tsx`). Topology owns the only health line (`HealthStrip`, items chosen per system in `system/*/…TopologyGraph.java`) and attention list (`AttentionSection`). The figures an operator wants first (backlog, in flight, consumers, rate, dead letters, firing alerts) are computed per cluster only for the estate Dashboard, in `feature/estate/EstateDigests` (15 s TTL, ADR-0238, ADR-0245) and filtered per caller in `EstateOverviewService.see`. Recent activity lives on three pages (Audit, Events, Alerts). There is no per-cluster "diagnostics" screen: `features/diagnostics` is the installation's support bundle, out of scope here; the cluster's health evidence (health notes, credential rejections, the connection check) is what the Overview's Health section absorbs.

Constraints: the module boundaries (`ModularityTest`, `BoundaryRulesTest`, eslint boundaries), "hide what a cluster cannot do" (ADR-0258), "a missing permission is visible with its reason", "an unknown figure is never zero", desktop only, near-monochrome when healthy, no broker read the shared caches do not already make.

## Goals / Non-Goals

**Goals:** one landing page with the same anatomy on Artemis, Kafka, RabbitMQ and ActiveMQ Classic; one bounded, time-boxed server read; shared UI parts so Topology, Metrics and Setup review read health, attention and figures the same way; a new system adds data, not layout.

**Non-goals:** new alert or setup-review rules (125), changes to the topology model or diagram (110), the estate Dashboard's own parts (112 adopts the shared parts later; `features/estate` web code is not touched), an MCP `cluster_overview` tool, a metrics store, mobile layouts, exporting the new parts through the plugin SDK.

## Decisions

### D1. The Overview is assembled on the server, in a new `feature.overview` module

One `GET /api/v1/clusters/{clusterId}/overview` returns everything, built from sources that are each bounded and time-boxed. Rejected: composing it in the browser from five or more endpoints (five requests and five error states per paint, not cacheable, not reusable by MCP later); keeping Topology as the landing and growing its header (mixes "where things are" with "what is wrong", the diagram dominates, the anatomy stays per system); a per-system overview slot (exactly the per-system relearning this removes, and fails "no new layout code"); embedding the diagram (heavy and duplicates 110; a node list plus a link orients).

Module `io.github.sudoitir.rahdar.feature.overview`: `OverviewModule` (its `FeatureDescriptor`), `OverviewFeature` (`@FeatureModule("overview")`), `ClusterOverviewService`, `web/ClusterOverviewController`, `web/OverviewViews` (all records below, nested in one final class like `EstateViews`), `package-info.java`:

```java
@ApplicationModule(
        displayName = "Cluster overview",
        allowedDependencies = {
            "feature.estate",
            "feature.estate :: web",
            "kernel.audit",
            "kernel.audit :: web",
            "kernel.core",
            "kernel.plugin",
            "kernel.security",
            "platform.clusters",
            "platform.clusters :: web"
        })
```

No tables, no changelog. Registered in `app/RahdarFeatures`. `OverviewModuleTest` is its `@ApplicationModuleTest`.

### D2. Figures come from the estate's per-cluster read, reached through estate's public API (no cycle)

`feature.estate` already depends on `alerting`, `resources` and `triage`; nothing depends on `estate`, and `overview` depending on it creates no cycle. Moving the digest into `platform.clusters` was rejected: the digest needs `platform.scrape`, `feature.resources` and `feature.triage`, which `platform.clusters` may not depend on, so the move would drag three modules down a layer.

Estate gains one public method and one public record, in its root package (the module's API by Spring Modulith default):

```java
// feature/estate/EstateOverviewService.java
/** One cluster's row of the Dashboard and its stalled subscriptions, filtered for the caller exactly as the Dashboard is. */
public ClusterFigures cluster(UUID clusterId);   // caller already holds cluster:read (overview checks first)

// feature/estate/ClusterFigures.java
public record ClusterFigures(
        EstateViews.ClusterRow row,                        // health, notes, reach, freshness, measures, rate, dead letters, firingAlerts (null without alert:read)
        List<EstateViews.StalledSubscription> stalled,     // already filtered by the subscription permission
        int stalledTruncated,
        Instant healthSince,                               // Digest.healthSince, a lower bound (FIRST_SEEN)
        boolean reportsInFlight) {}
```

It reuses `EstateDigests.of(cluster)` and the private `see(…)` mapping, and computes the firing count for that one cluster. The Dashboard's behaviour and tests do not change.

### D3. Signals come through `platform.clusters.ClusterSignalSource`

```java
package io.github.sudoitir.rahdar.platform.clusters;

/**
 * Something a feature knows about one cluster that belongs on its Overview: items that need attention, and recent
 * activity. Called on the caller's thread context (the caller is carried, so a source checks its own permissions).
 * A source never reads a broker: it answers from its own store or cache.
 */
public interface ClusterSignalSource {

    /** Stable id, used in the response: "alerts", "setup-review", "events". */
    String id();

    /** For people: "Alerts", "Setup review", "Broker events". */
    String label();

    /** What needs attention now, most severe first, at most {@code limit}; {@link SignalRead#notApplicable()} when this source has none. */
    SignalRead attention(UUID clusterId, int limit);

    /** The newest activity, newest first, at most {@code limit}; {@link SignalRead#notApplicable()} when this source has none. */
    SignalRead activity(UUID clusterId, int limit);

    enum SignalState { OK, WITHHELD, NOT_APPLICABLE, UNAVAILABLE }

    enum SignalSeverity { CRITICAL, WARNING, INFO }

    /**
     * @param kind "alert", "alert-fired", "alert-resolved", "setup-finding", "broker-event"
     * @param path relative to the cluster, such as "alerts" or "artemis/setup-review", or null
     * @param atExact true when {@code at} is a recorded time, false when it is when this server first saw it
     */
    record ClusterSignal(String id, String kind, SignalSeverity severity, String subject, String words,
                         Instant at, boolean atExact, String path) {}

    /**
     * @param truncated how many more there were than {@code items} holds
     * @param reason why the state is not OK, in words
     * @param permission the permission that would show a WITHHELD source, or null
     */
    record SignalRead(SignalState state, List<ClusterSignal> items, int truncated, String reason, String permission) {
        public static SignalRead notApplicable() { return new SignalRead(SignalState.NOT_APPLICABLE, List.of(), 0, null, null); }
    }
}
```

Implementations (each a `@Component` in the feature's root package, unit tested):

| Class | Module | attention | activity |
| --- | --- | --- | --- |
| `AlertClusterSignals` | `feature.alerting` | firing alerts of the cluster (severity from the rule: critical, warning, info), subject = rule name and subject key, `at` = `startedAt` (exact), path `alerts` | last fired and resolved firings (`alert-fired` at `startedAt`, `alert-resolved` at `resolvedAt`) |
| `SetupReviewSignals` | `feature.setupreview` | open findings not accepted as a known risk, critical and warning only, subject = the finding's title, words = what it costs, `at` = when first found (exact), path `artemis/setup-review`; before the first review, `OK` with no items and the reason "The setup review has not run yet." (shown as a note) | not applicable |
| `BrokerEventSignals` | `feature.events` | not applicable | newest broker events (node joined or left, failover, and every other stored type), words from the event, path `events` |

- Without `alert:read` on the cluster, `AlertClusterSignals` returns `WITHHELD` with `permission = "alert:read"`, no items, and `truncated = 0`: not even a count leaks. Alert subject keys are filtered by the subscription permission exactly as `AlertService` filters them.
- A cluster whose ledger does not hold `artemis.setup-review` (or `events.live` for events) gets `notApplicable()`; the Overview omits a not-applicable source entirely (hide what the cluster cannot do).
- `feature.events` gains `"platform.clusters"` in its `allowedDependencies` (no cycle: `platform.clusters` depends on no feature).
- Console changes are not a signal source: `overview` reads `AuditQueryService.recent(List.of(clusterId), 10)` directly (`kernel.audit` is a kernel module every feature may use; `kernel` cannot implement a `platform` interface). `Recent.restricted` is not expected here, since a caller with `cluster:read` sees every change; `restricted` cannot be true here, and if it is, the source is `OK` with the note "Only your own changes are shown."
- Stalled subscriptions come from `ClusterFigures.stalled` (D2), not a signal source: the digest already holds them, filtered.
- System attention rows and nodes come from `TopologyGraphService.graph(clusterId)` (D4).

Rejected: `overview` depending on alerting, setupreview and events directly (every new signal would touch `overview`); a slot of web panels (the server could not merge, rank and bound across sources).

### D4. System figures, system attention and nodes come from the topology graph

`TopologyGraphService.graph(clusterId)` is already the neutral, per-system declaration (ADR-0234, ADR-0268), shared for 5 s across users and replicas and guarded by heavy-read permits, so Overview and Topology never double the broker reads. The Overview maps:

- `strip.items` → `figures.system` (key, label, value, unit, atLeast, tone, reason) unchanged in meaning;
- `attention` → attention items with `source = "system"` (tone `danger` → critical, `warn` → warning, `unknown` → info, `ok` dropped), path as given;
- `withheld` → attention source notes (for example topic names withheld without `destination:read`), the same words Topology shows;
- `nodes` of a non-external kind → `nodes.items`;
- `complete = false` → the `incompleteReason` becomes a partial reason.

A system that draws no topology (the service raises `ConflictException`) leaves system figures empty, the nodes section `UNAVAILABLE` with its reason, and no system attention source. Today every system draws one.

### D5. Health comes from the in-memory cluster state, never from a slow source

`health` is built from `ClusterService`'s summary and `health(clusterId)` (`HealthView`: level, notes, split brain, credential rejections) and `ClusterReach`, which are in memory, so the verdict is never late. `since` and `freshness` come from `ClusterFigures` when it arrived in time, and are null otherwise.

| reachability / level | verdict | words | tone |
| --- | --- | --- | --- |
| NEVER_CONTACTED | `NOT_CONTACTED` | Not contacted yet | neutral |
| UNREACHABLE | `UNREACHABLE` | Unreachable | danger |
| level CRITICAL (split brain included) | `CRITICAL` | Critical | danger |
| level DEGRADED, or reach PARTIAL | `DEGRADED` | Degraded | warning |
| level UNKNOWN | `UNKNOWN` | Unknown | neutral |
| level OK | `HEALTHY` | Healthy | neutral (no colour) |

Next action: a credential rejection → `CONNECTION_SETTINGS` ("Open the connection settings", path `settings?tab=clusters-connection`); NOT_CONTACTED → `CONNECTION_SETTINGS` ("Check the connection settings"); otherwise DEGRADED, CRITICAL or UNREACHABLE → `TOPOLOGY` ("Open Topology", path `topology`); HEALTHY and UNKNOWN → none.

### D6. Time-boxing

All sources start at once on virtual threads; the caller's security context is carried to each (use `kernel.security.OperatorHandoff` if it fits; otherwise Spring Security's `DelegatingSecurityContextExecutorService`, checked through ctx7). Each source has a budget from the request's start; one that has not answered is abandoned (its future is cancelled, its later result dropped) and named in `partialReasons` and in its section.

| Source | Budget | On timeout or failure |
| --- | --- | --- |
| health (in memory) | 500 ms | verdict `UNKNOWN`, note "The cluster's state could not be read." |
| estate figures (`ClusterFigures`) | 2000 ms | every shared figure `UNAVAILABLE` "The figures did not arrive within 2 s."; stalled source UNAVAILABLE |
| topology graph | 2500 ms | system figures empty with a partial reason, nodes `UNAVAILABLE`, system attention source UNAVAILABLE. The read itself goes on and fills the shared 5 s cache, so the next refresh usually has it |
| each `ClusterSignalSource` | 1500 ms | that source UNAVAILABLE "Alerts did not answer within 1.5 s." |
| audit recent | 1000 ms | changes source UNAVAILABLE |

The whole response is therefore bounded at about 2.5 s plus serialisation. A source that throws is treated as one that timed out, with "could not be read" words; its exception is logged at WARN once per cluster and source per minute. Topology's heavy-read refusal (too many reads in flight) is a nodes-section `UNAVAILABLE` with the refusal's own words, never a failed Overview.

### D7. No new problem type

The endpoint checks `cluster:read` with `access.requireCluster(clusterId, Permissions.CLUSTER_READ)` and raises only the existing problems (unauthenticated, forbidden, cluster not found). Everything inside degrades to a section state. `docs/problems.json` does not change; `ProblemCatalogueTest` still runs.

### D8. Web: a new `features/overview` and shared parts in `ui/overview/`

The cluster index route renders `ClusterOverview`; `ClusterLanding` and its test are removed and `clusterIndexRoute` moves to `features/overview/feature.ts`. The parts in `web/src/ui/overview/` import nothing of the app (the ui rule); each feature maps its DTO to their props. They are not exported from the SDK. `ui/Stat` gains one optional prop, `unavailableLabel` (default "Unavailable"), so a figure can read "Not reported" or "Withheld": additive, default unchanged, so not breaking for plugins.

### D9. ADR-0272

"A cluster opens on one Overview assembled from neutral sources": the landing, the anatomy, the neutral figure item, `ClusterSignalSource`, partial and withheld semantics, the budgets. It amends ADR-0234's landing clause (a superseding note on that clause only) and refers to ADR-0215, ADR-0238, ADR-0245, ADR-0258, ADR-0268 and ADR-0270.

## API contract: `GET /api/v1/clusters/{clusterId}/overview`

Read-only. Permission `cluster:read` on the cluster; anything less is refused as every cluster read is (a cluster the caller cannot see is not found). No query parameters. `Cache-Control: no-store`. Records live in `feature/overview/web/OverviewViews.java`; every field is `requiredMode = REQUIRED` unless marked nullable.

```jsonc
// ClusterOverviewView
{
  "clusterId": "0193…",                     // uuid
  "system": { "id": "kafka", "name": "Apache Kafka" },   // ClusterViews.SystemView
  "asOf": "2026-12-19T12:04:31Z",           // when this response was assembled
  "partial": true,                          // any section not OK
  "partialReasons": ["Alerts did not answer within 1.5 s."],   // ≤ 10, words, most important first
  "health": {                               // OverviewHealth
    "verdict": "DEGRADED",                  // HEALTHY|DEGRADED|CRITICAL|UNKNOWN|UNREACHABLE|NOT_CONTACTED
    "level": "DEGRADED",                    // ClusterHealth.Level: OK|DEGRADED|CRITICAL|UNKNOWN
    "reachability": "PARTIAL",              // ClusterReach.ReachState: NEVER_CONTACTED|UNREACHABLE|PARTIAL|REACHABLE
    "nodes": { "answered": 5, "total": 6 },
    "notes": ["broker-3 did not answer: connection refused"],   // most severe first, ≤ 5
    "notesTruncated": 0,                    // how many more
    "since": "2026-12-19T11:52:00Z",        // nullable
    "sinceKind": "FIRST_SEEN",              // nullable; EXACT|FIRST_SEEN, null when since is null
    "lastSeenAt": "2026-12-19T12:04:20Z",   // nullable: when a node last answered
    "freshness": { "asOf": "…", "state": "LIVE", "reason": null },  // nullable; EstateViews.Freshness (LIVE|STALE|UNAVAILABLE)
    "action": { "key": "TOPOLOGY", "label": "Open Topology", "path": "topology" },  // nullable; key CONNECTION_SETTINGS|TOPOLOGY
    "credentialRejections": [ { "account": "MANAGEMENT", "nodeNames": ["broker-3"] } ]  // ClusterViews.CredentialRejectionView, ≤ 10
  },
  "attention": {                            // OverviewAttention
    "state": "PARTIAL",                     // SectionState: OK|PARTIAL|WITHHELD|UNAVAILABLE
    "items": [                              // ≤ 20, sorted: severity (critical, warning, info), then since ascending (oldest first), then subject
      { "id": "alerts:812", "source": "alerts", "sourceLabel": "Alert",
        "severity": "CRITICAL",             // CRITICAL|WARNING|INFO
        "subject": "Backlog over 10,000 · orders", "words": "12,400 messages waiting for 6 min",
        "since": "…", "sinceKind": "EXACT", // both nullable together
        "path": "alerts" }                  // nullable, relative to the cluster; may carry a query (?node=…)
    ],
    "truncated": 3,                         // how many more than items holds
    "sources": [                            // every applicable source, in this order: system, alerts, setup-review, stalled; not-applicable ones are absent
      { "id": "system", "label": "Kafka", "state": "OK", "reason": null, "permission": null },
      { "id": "alerts", "label": "Alerts", "state": "WITHHELD", "reason": "Alerts need alert:read on this cluster.", "permission": "alert:read" },
      { "id": "stalled", "label": "Stalled subscriptions", "state": "UNAVAILABLE", "reason": "The figures did not arrive within 2 s.", "permission": null }
    ]                                       // SourceStatus.state: OK|WITHHELD|UNAVAILABLE
  },
  "figures": {                              // OverviewFigures
    "state": "OK",                          // SectionState
    "shared": [ /* always these seven keys, in this order */
      { "key": "nodes", "label": "Nodes answered", "value": 5, "of": 6, "unit": "COUNT",
        "accuracy": "EXACT", "atLeast": false, "tone": "WARN", "reason": null, "path": "topology" },
      { "key": "backlog", "label": "Messages waiting", "value": 12400, "of": null, "unit": "MESSAGES",
        "accuracy": "ESTIMATE", "atLeast": true, "tone": "OK", "reason": "2 subscriptions report no backlog.", "path": "subscriptions" },
      { "key": "in-flight", "label": "In flight", "value": null, "of": null, "unit": "MESSAGES",
        "accuracy": "NOT_REPORTED", "atLeast": false, "tone": "OK", "reason": "RabbitMQ does not report in-flight per queue.", "path": "subscriptions" },
      { "key": "consumers", "label": "Consumers", … , "path": "subscriptions" },
      { "key": "rate", "label": "Messages added", "value": 182.5, "unit": "PER_SECOND", … , "path": "metrics" },
      { "key": "dead-letters", "label": "Dead letters", … , "path": "dead-letters" },   // path null when the cluster lacks the Dead letters view
      { "key": "firing-alerts", "label": "Firing alerts", … , "path": "alerts" }
    ],
    "system": [ /* from the topology strip, in its order, ≤ 8 */
      { "key": "topics", "label": "Topics", "value": 2000, "of": null, "unit": "COUNT", "accuracy": "ESTIMATE",
        "atLeast": true, "tone": "OK", "reason": null, "path": "topology" }
    ],
    "rate": {                               // EstateViews.Rate, unchanged: state OK|INSUFFICIENT|RESTRICTED|UNAVAILABLE|NOT_REPORTED,
      "state": "OK", "reason": null, "windowSeconds": 3600, "stepSeconds": 120,
      "points": [ { "ts": "…", "value": 180.0 } ]   // ≤ 30; a missing bucket is a gap, never zero
    }
  },
  "activity": {                             // OverviewActivity
    "state": "OK",                          // SectionState
    "items": [                              // ≤ 10, newest first, merged across sources by time
      { "id": "changes:99121", "source": "changes", "kind": "CHANGE",   // CHANGE|ALERT_FIRED|ALERT_RESOLVED|BROKER_EVENT
        "at": "…", "words": "Purged orders.dlq", "actor": "maryam",     // actor nullable
        "outcome": "SUCCEEDED",             // nullable; SUCCEEDED|FAILED|PARTIAL|PENDING (changes only)
        "path": "audit?event=99121" }       // nullable
    ],
    "sources": [ /* changes, alerts, events; same SourceStatus shape; not-applicable absent */ ]
  },
  "nodes": {                                // OverviewNodes
    "state": "OK",                          // SectionState
    "reason": null,                         // nullable, why the list is missing or short
    "items": [                              // ≤ 50; sorted danger, warn, unknown, ok, then name
      { "id": "kafka:broker:3", "name": "broker-3", "role": "Broker", "tone": "DANGER",   // TopologyTone-like: OK|WARN|DANGER|UNKNOWN
        "state": "Did not answer", "version": "3.9.0",   // version nullable: null = not reported
        "versionReason": "Kafka does not report a broker's version.",   // nullable
        "answered": false }                 // nullable when not known
    ],
    "truncated": 0
  }
}
```

Figure (`OverviewFigure`): `value` is a number or null; `of` is the denominator for `nodes` and null elsewhere; `unit` is `COUNT|MESSAGES|PER_SECOND|BYTES|RATIO|SECONDS|RECORDS`; `accuracy` is `EXACT|ESTIMATE|NOT_REPORTED|WITHHELD|UNAVAILABLE` (value is null unless EXACT or ESTIMATE); `tone` is `OK|WARN|DANGER|UNKNOWN`; `reason` says why the figure is an estimate or missing and is required (non-null) whenever accuracy is not EXACT; `path` is nullable.

Shared figure rules (server):

| key | value | accuracy and reason | tone |
| --- | --- | --- | --- |
| nodes | reachable of total | EXACT; UNAVAILABLE "No node has answered yet." when never contacted | DANGER when 0 of N>0, WARN when fewer than all, else OK |
| backlog | `row.backlog` | from `Measure.accuracy` (EXACT, ESTIMATE with atLeast true, UNAVAILABLE) and its reason | OK |
| in-flight | `row.inFlight` | NOT_REPORTED when `!reportsInFlight` with "<System> does not report in-flight messages per queue.", else as the measure | OK |
| consumers | `row.consumers` | EXACT, or UNAVAILABLE with the freshness reason when null | OK |
| rate | newest point's value, msg/s | from `rate.state`: OK → EXACT; INSUFFICIENT → UNAVAILABLE "Fewer than two samples so far."; RESTRICTED → WITHHELD with its reason; NOT_REPORTED → NOT_REPORTED; UNAVAILABLE → UNAVAILABLE | OK |
| dead-letters | `row.deadLetters.count` | OK → EXACT; NOT_APPLICABLE → NOT_REPORTED "<System> has no dead-letter destinations to count."; UNAVAILABLE → UNAVAILABLE | WARN when > 0 |
| firing-alerts | `row.firingAlerts` | null → WITHHELD "Needs alert:read on this cluster."; alerting turned off → NOT_REPORTED "Alerting is turned off in this installation." | DANGER when any firing alert is critical, WARN when > 0 |

Every shared figure is `UNAVAILABLE` with "No node has answered, so nothing current can be read." when the cluster is unreachable and the cache is unavailable, and `UNAVAILABLE` with the timeout words when the figures source timed out. A figure is never 0 unless 0 was read.

SectionState per section: `OK` all its sources answered; `PARTIAL` some answered, some withheld, timed out or failed; `WITHHELD` every applicable source is withheld; `UNAVAILABLE` nothing could be read. `partial` at the top is true when any section is not `OK` for a reason other than WITHHELD (a permission is a fact about the caller, not a partial read; it is still stated in its section).

Bounds: attention 20 (+ `truncated`), activity 10, health notes 5 (+ `notesTruncated`), credential rejections 10, system figures 8, rate points 30, nodes 50 (+ `truncated`), partial reasons 10. Strings from brokers are passed through as they are elsewhere (no new escaping rule); the web renders them as text.

## UI contract

### The page, in the operator's terms

Opening a cluster, by its address, the context switcher (a cluster with no last place), the palette, or `g g`, shows its Overview. It answers, top to bottom: is it all right; what needs me first; how much is moving; what just happened; which node.

```
1280 px window (content ≈ 960 px) – 1920 px (content ≈ 1600 px); page uses ui/Page, no max-inline-size
┌────────────────────────────────────────────────────────────────────────────────────────┐
│ Estate › prod-eu › Observe › Overview                                       (PageTrail)│
│ Overview                                                                        (h1)   │
│ Apache Kafka · as of 12:04                                                    (meta)   │
├────────────────────────────────────────────────────────────────────────────────────────┤
│ Health                                                                      (h2, card) │
│ ┃[Degraded]  5 of 6 nodes answered · degraded since 11:52 (first seen)                 │
│ ┃ • broker-3 did not answer: connection refused                                        │
│ ┃ • 14 partitions under-replicated                                                     │
│ ┃ and 2 more                                                      Open Topology        │
├────────────────────────────────────────────────────────────────────────────────────────┤
│ Needs attention                                    4 items, most severe first  (h2)    │
│ [Critical] Partitions offline        Kafka     3 partitions of orders have no leader   since 11:58   Open │
│ [Warning]  Backlog over 10,000 …     Alert     12,400 messages waiting for 6 min       since 11:59   Open │
│ [Warning]  payments-consumer         Stalled   Consumers connected, not acknowledging  since 12:01   Open │
│ Not shown: Alerts need alert:read on this cluster.                          (notes)    │
├────────────────────────────────────────────────────────────────────────────────────────┤
│ Key figures                                                                     (h2)   │
│ ┌Nodes answered┐┌Messages waiting┐┌In flight──┐┌Consumers┐┌Messages added──────────┐┌Dead letters┐┌Firing alerts┐ │
│ │ 5 of 6       ││ at least 12,400││Not reported││ 42      ││ 182.5 msg/s  ╱╲_╱‾ ‾╲  ││ 0          ││ Withheld    │ │
│ │              ││ 2 subscr. rep..││RabbitMQ do.││         ││ last hour              ││            ││ Needs alert:│ │
│ └──────────────┘└────────────────┘└───────────┘└─────────┘└────────────────────────┘└────────────┘└─────────────┘ │
│ Kafka figures                                                                   (h3)   │
│ ┌Topics┐┌Partitions┐┌Preferred leader mismatches┐                                       │
├───────────────────────────────────────────────┬────────────────────────────────────────┤
│ Recent activity                          (h2) │ Nodes                             (h2) │
│ 12:03  Change       Purged orders.dlq  maryam │ Name      Role     State       Version │
│        Succeeded                              │ broker-3  Broker   Did not answer 3.9.0│
│ 11:58  Alert fired  Partitions offline        │ broker-1  Broker   Serving     3.9.0   │
│ 11:52  Broker event broker-3 left the cluster │ …                                      │
│ All changes in Audit · All broker events      │ and 2 more in Topology                 │
└───────────────────────────────────────────────┴────────────────────────────────────────┘
```

Layout:
- `Page` with `PageHeader title="Overview"`; `meta` = "<system name> · as of <clock>" (`clockLabel(asOf)`), where "as of" refreshes in place with each response, never ticking. No page actions.
- Sections in this order, gap `var(--mantine-spacing-lg)` (the `Page` rhythm): Health, Needs attention, Key figures, then a row of Recent activity and Nodes.
- The last row: `display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 26rem), 1fr)); gap: var(--mantine-spacing-lg)`. Two columns at 1280 (≈ 472 px each), two at 1920; at 200% zoom it stacks. No `@media`, no `visibleFrom`.
- Every section is a `Section` (h2). Health is `variant="card"`; the others are plain sections, so the healthy page is quiet. The system figures' heading is h3 inside Key figures: "<System name> figures".

### HealthSummary (`ui/overview/HealthSummary.tsx`)

```ts
export type OverviewTone = 'neutral' | 'warning' | 'danger';
export interface OverviewLink { label: string; to: string; search?: Record<string, string> }
export interface HealthSummaryProps {
  title?: string;                    // default "Health"
  headingLevel?: 2 | 3;              // default 2
  verdict: string;                   // "Degraded"
  tone: OverviewTone;
  facts: readonly string[];          // "5 of 6 nodes answered", "degraded since 11:52 (first seen)", already worded by the feature
  notes: readonly string[];          // shown as a list, at most 5 are passed
  notesMore?: number;                // "and 2 more"
  freshness?: string | null;         // a sentence, only when stale or unavailable: "Figures last read 4 min ago."
  action?: OverviewLink | null;
  loading?: boolean;
}
```

- First line: `StatusBadge` (tone: `neutral` for neutral, `warning`, `danger`) holding the verdict, then the facts joined with " · " in `--as-text` at the body size, `font-variant-numeric: tabular-nums`.
- When the tone is warning or danger, the card has an inline-start rule: `border-inline-start: var(--as-border-w-strong) solid var(--as-tone-warning-border | --as-tone-danger-border)`. Healthy has no rule and no colour.
- Notes: a `ul` with `aria-label="Why"`, body size, `--as-text`; "and N more" as a dimmed line (`--as-text-dimmed`), never a link.
- Freshness sentence: dimmed line with `IconClock` (`--as-icon-sm`, `aria-hidden`), warning tone text only when the figures are stale.
- Action: an inline link (`ui/InlineLink.module.css`) at the block-end, inline-end of the card. One action at most.
- The section is `role="region"` by its heading; the verdict line is `aria-live="polite"` so a change of verdict is announced once, not on every refresh (only when the verdict text changes).

### AttentionList (`ui/overview/AttentionList.tsx`)

```ts
export interface AttentionRow {
  id: string;
  severity: 'critical' | 'warning' | 'info';
  subject: string;
  source: string;                    // "Alert", "Kafka", "Setup review", "Stalled"
  words: string;
  since?: string | null;             // already worded: "since 11:58", "first seen 11:52"
  open?: OverviewLink | null;        // label is "Open"
}
export interface AttentionListProps {
  title?: string;                    // default "Needs attention"
  headingLevel?: 2 | 3;
  rows: readonly AttentionRow[];
  more?: number;                     // truncated count
  complete: boolean;                 // every applicable source answered
  notes: readonly string[];          // what could not be included, one sentence each
  loading?: boolean;
}
```

- `Section` description: "N items, most severe first" (or "1 item"), omitted when empty.
- Rows: a `ul` (`aria-label` = title), each `li` a grid `grid-template-columns: 6.5rem minmax(9rem, 1.2fr) 6.5rem minmax(0, 2fr) 7.5rem auto; column-gap: var(--mantine-spacing-sm); min-block-size: var(--as-row-h); align-items: center`, hairline `--as-border` between rows. Columns: severity `StatusBadge` ("Critical" danger, "Warning" warning, "Info" neutral); subject in medium weight, one line, ellipsis with `title` only when truncated (`useTruncated`); source in dimmed small text; words (may wrap to two lines, then ellipsis); since in dimmed small tabular text; "Open" inline link with `aria-label="Open <subject>"`. A row without `open` keeps the column empty so rows align.
- No row is coloured; only the badge carries tone.
- More: a dimmed line "and N more, not shown. The 20 most severe are listed." 
- Notes: a dimmed `ul` after the rows (`aria-label="Not included"`), each sentence on its own line, prefixed by nothing.
- Empty and complete: "Nothing needs attention." in body text (no illustration, no colour).
- Empty and not complete: "Nothing reported needs attention, but this list is incomplete." followed by the notes.
- New rows after a refresh appear without animation; a visually hidden `aria-live="polite"` region says "N new items need attention" when the set of ids grows.

### FigureBand (`ui/overview/FigureBand.tsx`)

```ts
export interface Figure {
  key: string;
  label: string;
  value: string | null;              // already formatted ("12,400", "5 of 6", "182.5"); null when not known
  unit?: string;                     // "msg/s"; omitted when value is null
  atLeast?: boolean;                 // prefix "at least "
  state: 'exact' | 'estimate' | 'not-reported' | 'withheld' | 'unavailable';
  reason?: string | null;            // required when state is not exact
  tone?: 'ok' | 'warn' | 'danger';
  detail?: ReactNode;                // a secondary line: Metrics' movement, "last hour"
  spark?: { values: readonly (number | null)[]; description: string } | null;
  link?: OverviewLink | null;        // the label becomes this link
}
export interface FigureBandProps { label: string; figures: readonly Figure[]; loading?: boolean }
```

- A `<section aria-label={label}>` holding a grid `grid-template-columns: repeat(auto-fill, minmax(9.5rem, 1fr)); gap: var(--mantine-spacing-sm)`. A figure with `spark` spans two tracks (`grid-column: span 2`). At 1280 this gives six tracks (two rows); at 1920, one row.
- A tile: `--as-surface` on the page, `1px solid var(--as-border)`, `border-radius: var(--as-radius-surface)`, padding `var(--mantine-spacing-sm) var(--mantine-spacing-md)`, `min-block-size: 5.5rem` so missing reasons do not change the band's height. It renders `Stat`: label (or the link in its place), the value with `unit`, tabular figures.
- Words by state: exact → the value; estimate → "at least <value>" when `atLeast`, else the value, with the reason under it; not-reported → `Stat value={null} unavailableLabel="Not reported" unavailableReason={reason}`; withheld → `unavailableLabel="Withheld"`; unavailable → "Unavailable" with the reason. Reasons are one line with ellipsis and `title` when truncated, and are read by the screen reader in full (`aria-describedby`, as `Stat` does).
- Tone: `warn` and `danger` add the inline-start rule (`--as-tone-warning-border` / `--as-tone-danger-border`, `--as-border-w-strong`) and nothing else; the value stays `--as-text`. The words already say what is wrong ("0 of 6", "3").
- Link: the label is an inline link (`InlineLink.module.css`), so each tile is one tab stop; `aria-label="<label>: open <view>"` is not added (the visible label is the name, the value follows in reading order).
- Sparkline: `ui/overview/Sparkline.tsx`, `@mantine/charts` `Sparkline`, inline-size 100% of the tile's free width, block-size 2rem, stroke `var(--as-chart-1)` 1.5 px, no fill, no gradient, `connectNulls={false}` (a gap stays a gap), `isAnimationActive: false`, `role="img"` with `aria-label={description}` ("Messages added over the last hour: latest 182.5 msg/s, rising, with 2 intervals not sampled"). Fewer than two samples draws nothing and the tile reads "Unavailable: Fewer than two samples so far."; the `detail` line under it reads "last hour".
- Loading: each tile's `Stat` with `loading`, at final size.

### ActivityList (`ui/overview/ActivityList.tsx`)

```ts
export interface ActivityRow {
  id: string;
  at: string;                        // "12:03" today, "18 Dec 23:40" before today
  atTitle: string;                   // full date and time with zone, for the title attribute and screen reader
  kind: string;                      // "Change", "Alert fired", "Alert resolved", "Broker event"
  words: string;
  actor?: string | null;
  outcome?: { words: string; tone: OverviewTone } | null;   // "Failed" danger, "Partly done" warning, "Succeeded" neutral
  open?: OverviewLink | null;
}
export interface ActivityListProps {
  title?: string;                    // default "Recent activity"
  headingLevel?: 2 | 3;
  rows: readonly ActivityRow[];
  notes: readonly string[];
  links: readonly OverviewLink[];    // "All changes in Audit", "All broker events", "Alert history"
  loading?: boolean;
}
```

- An `ol` (newest first), each row a grid `4.5rem 7rem minmax(0, 1fr)`: time (`<time dateTime>`, tabular, dimmed), kind (small, dimmed), then words in body text, with actor ("by maryam") and the outcome badge on the same line when present (a badge only for Failed and Partly done; Succeeded is the word in dimmed text). When `open` is set the words are the link.
- Empty and every source OK: "No recent activity. Console changes, alert firings and broker events on this cluster appear here."
- Notes: as in AttentionList. Links: a dimmed row of inline links at the section end, separated by " · ".

### Nodes

A `DataTable variant="static"` from `features/overview/nodeColumns.ts` (factories with `kind` and `priority`, no px widths): Name (`name` kind, priority 1, a link to `topology?node=<id>`), Role (`text`, 3), State (`status`, 1: `StatusBadge` with the state words, tone danger/warning only for DANGER/WARN, neutral otherwise), Version (`text`, 4: the version, or "Not reported" dimmed with `versionReason` as its title and a visually hidden reason), Answered (`text`, 2: "Yes", "No", "Unknown"). Section description "<answered> of <total> answered". When `truncated > 0`, a dimmed line "and N more in Topology" with the link.

### States (exact copy)

| State | What the page shows |
| --- | --- |
| Loading (first paint) | `OverviewSkeleton`: Health card at 7.5rem block size; attention: three 2.375rem skeleton rows; the shared FigureBand with seven loading tiles (rate spanning two); two columns of five skeleton rows. Each region is a `LoadingState` (label "Loading the cluster's overview") at final geometry, fading in after 150 ms. No layout shift when data arrives. |
| API error | Under `PageHeader`: `ErrorState` (block) mapped by shape, with Retry; the `ClusterHeader` notices stay above. Nothing shows a figure. A refetch error after data has shown keeps the last data and adds `Notice tone="warning" title="Not current"`: "The overview could not be refreshed at 12:05. It shows what was read at 12:04." with a Retry button. |
| Healthy, complete | Verdict "Healthy", facts "6 of 6 nodes answered"; "Nothing needs attention."; figures plain; no colour on the page except the chart stroke and the accent of links. |
| Degraded / critical | Verdict and tone as D5, notes, action. Attention lists the causes. |
| Unreachable | Health: "Unreachable", facts "0 of 6 nodes answered · last answered 11:40", notes the reasons, action "Open Topology". Figures: each "Unavailable: No node has answered, so nothing current can be read." Nodes: `EmptyState kind="unreachable"` with the node names, description "No node answered, so their state is not current." Attention still lists alerts and setup findings. |
| Never contacted | Health: "Not contacted yet", facts "0 of 0 nodes answered", note "<product> has not reached this cluster since it was registered.", action "Check the connection settings". Figures: "Unavailable: No node has answered yet." Nodes: `EmptyState kind="empty"` title "No nodes yet", description "Nodes are discovered from the seed once it answers.", action link "Check the connection settings". Activity as read. |
| Partial | Each affected section carries its notes ("Alerts did not answer within 1.5 s."); attention says "incomplete" when empty; nothing reads as zero. No page-level banner: the section that is short says so where the operator reads it. |
| Withheld | The source is named in the section's notes: "Not shown: Alerts need alert:read on this cluster." The firing-alerts tile reads "Withheld · Needs alert:read on this cluster." |
| Feature not on this cluster | Its source is absent: no setup-review note on Kafka, no broker-events link where the cluster has no live events, no Dead letters link on a cluster without that view. |
| Empty activity | The empty sentence above. |
| Nothing needs attention | "Nothing needs attention." only when `attention.state` is OK. |

### Refresh, motion and keyboard

- Query: `['overview', clusterId]`, `refetchInterval: 15_000` (the digest TTL), `refetchOnWindowFocus: true`, `placeholderData: keepPreviousData`. The feature declares no stream topic handler: `health` and `topology` belong to the clusters module (a topic is handled by the feature whose backend declares it), and the figures behind the Overview change only when the 15 s digest is rebuilt, so a push would mostly re-read the same cache.
- A refresh replaces text in place: no animation, no reordering animation, no scroll change, no skeleton after the first paint. Under `prefers-reduced-motion: reduce` nothing moves at all (the only motion is the `LoadingState` fade, which the token already disables).
- Hover on attention and activity rows: background `--as-row-hover`, `transition: background-color var(--as-duration-fast) var(--as-ease-out)`. Links take the token focus ring.
- Tab order follows reading order: health action; each attention "Open"; each figure label link; activity links; the nodes table's name links (static table, so each link is a stop). Headings give screen-reader navigation (h1, five h2, one h3).
- `g g` opens the Overview of the open cluster. The letter `g`: Overview is the cluster's top, as `gg` is "go to the top" in many tools; `o` is Routing's, `e` is the estate's, and of the free letters (g, j, w, y, z) only `g` reads as a mnemonic.

### Navigation and palette

- `features/overview/feature.ts`: `nav: [{ group: 'observe', order: 1, label: 'Overview', icon: IconLayoutDashboard, path: '', hotkey: 'g', permission: 'cluster:read' }]`, the item's path being the cluster's index, so the row is `aria-current` on `/clusters/:id` and `/clusters/:id/`. If `NavItem`, the palette or `useKeySequences` mishandle an empty `path` (they build `/clusters/${id}/${path}`), the implementer fixes that in the kernel with a test rather than adding an `overview` segment: the cluster's address is the Overview. No `feature` gate: every system has an Overview.
- The palette lists "Overview" among the cluster's views (it comes from the nav entry), with the shortcut `g g`.
- Document title "Overview · <cluster> · <product>"; breadcrumb "Estate › <cluster> › Observe › Overview".
- Switching cluster on the Overview opens the other cluster's Overview (the existing "keeps the current view" rule). The switcher's "first view when there is none" is now the Overview.

### ClusterHeader

Its degraded and split-brain notices are not rendered on a page that shows `HealthSummary` (the Overview and Topology), since that card says the same with the same action; they stay on every other view of the cluster. The stale-features notice stays everywhere. The `onTopology` special case and its comment go; the check becomes "is the current route the Overview or Topology".

### Adoption by the other pages

- **Topology** (`features/clusters/TopologyView.tsx`): `HealthStrip` → `HealthSummary` (verdict from `toneWords(strip.tone)`, tone from `toneBadge`, facts "N of M nodes answered", notes from `graph.notes`, action only for a credential rejection, never "Open Topology") followed by a `FigureBand label="<System> figures"` from `strip.items` (no links: the diagram is right there). `AttentionSection` → `AttentionList` (rows from `graph.attention` and `unreadRows`, `complete = !partialRead(graph)`, notes from `graph.withheld` and `incompleteReason`). `HealthStrip.*` and `AttentionSection.*` are deleted; `TopologySkeleton` uses `OverviewSkeleton`'s `HealthSummary` and `FigureBand` loading forms for its top.
- **Metrics** (`features/metrics/MetricsView.tsx`): `StatRow` → `FigureBand label="Current values"`, each figure `state: 'exact'` or `'unavailable'` with "Not sampled recently enough to state a value.", `detail` = the existing movement line (arrow icon and words, no colour). `StatRow.tsx` and its CSS are deleted. The table's local empty rendering already uses `EmptyState`; any remaining local empty text moves to it.
- **Setup review** (`features/setupreview/SetupReviewView.tsx`): the page's top becomes a `HealthSummary title="Review"` with verdict "3 critical, 2 warnings open" (or "No open findings"), tone danger when critical > 0, warning when warning > 0, else neutral; facts "reviewed 12:00 · 4 of 4 nodes read"; notes from what the review could not see; no action. Its states use `LoadingState`, `ErrorState` and `EmptyState`.
- **Diagnostics** (support bundle): no change; its `PreparingSkeleton` wraps `LoadingState` and stays.

### Tokens used

`--as-text`, `--as-text-dimmed`, `--as-surface`, `--as-border`, `--as-border-w-strong`, `--as-radius-surface`, `--as-row-h`, `--as-row-hover`, `--as-tone-warning-border`, `--as-tone-danger-border`, `--as-chart-1`, `--as-icon-sm`, `--as-duration-fast`, `--as-ease-out`, `--as-focus-ring`, Mantine spacing variables. No new token. Every part gets a gallery entry (`ui/gallery/registry.ts`, `demos.tsx`) with each state.

## Risks / Trade-offs

- [The Overview takes one heavy topology read per paint] → the 5 s shared read serves Overview and Topology alike and across users; `TopologyGraphServiceTest` counts the source reads of callers within 5 s with a fake, and the Overview reads through that service.
- [Estate's `EstateOverviewService` is touched while 112 is planned] → one additive method; 112 has not started; the Dashboard's tests stay green.
- [A source's thread outlives its budget] → its future is cancelled and its result dropped; sources never read a broker, so a stuck source holds only a virtual thread.
- [A refresh every 15 s on many open tabs] → the digest and the topology read are shared caches; the Overview adds one audit query (indexed, limit 10) and three bounded store reads per request.
- [`g` as a letter after `g`] → `useKeySequences` reads the second key after the first, so `g g` needs no change; `?` lists it.

## Migration Plan

None for data. The cluster address renders the Overview instead of redirecting; bookmarks to `/clusters/:id/topology` keep working.

## Open Questions

None that block. A later issue may add an MCP `cluster_overview` tool over the same service.

## Deviations found against the code (task 1.1, confirmed during the backend build)

- **Type names carry an `Overview` prefix** where a simple name already exists in another module (springdoc names a schema by its simple name): `OverviewVerdict`, `OverviewSectionState`, `OverviewSourceState`, `OverviewSeverity`, `OverviewActionKey`, `OverviewUnit`, `OverviewAccuracy`, `OverviewTone`, `OverviewActivityKind`, `OverviewOutcome`, `OverviewAttentionItem`, `OverviewActivityItem`, `OverviewSourceStatus`, `OverviewAction`, `OverviewNode`, `NodeAnswers`. Fields and values are exactly as the contract above.
- **`ClusterFigures` carries four more flags**, so the Overview can tell a withheld figure from an absent one: `alertingOn`, `firingRead`, `stalledTracked`, `stalledRead`. `stalled` holds at most ten rows, deepest first, with `stalledTruncated` the rest.
- **Audit outcomes**: the trail stores `SUCCESS`, `FAILURE`, `REFUSED`, `IN_DOUBT` and `PENDING`. They map to `SUCCEEDED`, `FAILED`, `FAILED`, `PARTIAL` and `PENDING`.
- **`AuditQueryService.Recent.restricted`** means the caller reads none of the clusters' trails (not "only your own"); the changes source is then `WITHHELD` with permission `cluster:read`, not "OK with a note".
- **Topology strip items have no `unit` MESSAGES or PER_SECOND and no accuracy**: a system figure is `EXACT`, `ESTIMATE` when `atLeast`, and `NOT_REPORTED` (with its reason) when the value is null. `TopologyTone` maps one to one to `OverviewTone`.
- **A cluster that cannot see another cluster** is refused as not found for both a missing grant and a cluster the caller may not read; a 403 does not arise for a caller who lacks only `cluster:read` on a cluster they cannot otherwise see.
- **Alerts**: installation-scoped firings (no cluster) are left out of the cluster's alert source, matching the firing count of the Dashboard row. `alert-resolved` is `INFO`.
- **Stalled subscriptions** open `subscriptions` (no per-subscription path exists yet).
- **A timed-out source is dropped, not interrupted** (`cancel(false)`), so a shared topology read still fills its cache.
- **Not covered by a test here**: "one topology source call for two Overviews and one Topology within 5 s" belongs to `TopologyGraphService`'s own sharing (`TopologyGraphServiceTest`); the Overview calls `graph(clusterId)` exactly once per request, which `ClusterOverviewServiceTest` does not count.

## Deviations found while building the web (groups 5 and 6)

- **The cluster's own address is built with no trailing slash** (`kernel/nav/viewPath.ts`): the sidebar row, the palette, the `g` shortcuts, the trail and "the same view on another cluster" call it. The Overview's row is open only at exactly that address (`exact`), since a non-exact link to the cluster would be the open one under every view. `matchView` needed no change: an empty path matches only the empty rest.
- **Topology's notices.** Its "Partial read", "Names withheld" and "Note" notices are gone: the system's notes are the health summary's notes, the incomplete reason and the withheld words are the attention list's notes (with "The read is incomplete, so this list may be missing what the unread part would show." when it lists rows), and only the omitted-links notice stays below the diagram. A strip figure's reason is a line under it, no longer in parentheses.
- **Topology's loading frame** holds the shared loading forms of `HealthSummary` and `FigureBand` (their frame reads "Loading the cluster's overview", which is as accurate there as the page's own label is for the rest).
- **ClusterHeader** hides its degraded and split-brain notices (and with them the credential action) on the Overview and Topology; Topology's summary carries the credential action itself.
- **Metrics** keeps its movement line as the figure's `detail`, now beside the figure in `currentValues.tsx`; the figure's region is `Current values` (a region, no longer a group).
- **Setup review** keeps the "not reviewed" and unreviewed-node sections as they were; the summary's notes are the server's notice, "Cluster-wide rules were not evaluated…" and the accepted-risk count.
- **Node table columns** use the table's priorities `essential` and `high`, not numbers. The UI pass below replaced the column set: Name and State essential; Role and Version high; no Answered column.

## UI pass decisions

Taken by the `ui-designer` from the captures of every state (QA log `qa/overview.md`); each replaces the contract above
where they differ.

- **FigureBand is one strip, not a row of cards.** One framed surface with hairline dividers (the band's background
  through a one-pixel gap), like the estate's KPI band. Cells are packed by `ui/overview/bandLayout.ts`: one row when
  every cell fits at 9 rem; the trend cell takes two tracks only when that still fits one row; otherwise rows as even
  as the count allows, and the last row's spare tracks go to its trend, or its last cell. No row ends in a hole or
  an orphan (7 figures: one row at 1440 and 1920, 4 + 3 at 1280, 3 + 3 + 1 at 200%). A short band keeps cells of at
  most 18 rem instead of stretching one figure across the page. The contract's `auto-fill` tiles and the trend's
  fixed two-track span are gone.
- **Every cell reserves label, figure and one line under it.** The line is the reason (a figure that is not known),
  the trend with its window, or the detail (a known figure only). A figure that is not known no longer shows a
  detail: Metrics' "no comparison in this window" under "Unavailable" was the second line that shifted the charts.
- **Figure names are quiet links**: a hairline underline at rest, the full underline on hover and focus.
- **The trend is a plain SVG path** (`ui/overview/sparkPaths.ts`), not `@mantine/charts`: same neutral stroke, a gap
  for a missing interval, and a dot for a sample with no neighbour, which the chart library dropped, leaving the
  degraded fixture's trend empty. It sits on the line under the figure, the window ("last hour") at its end.
- **System figures that only matter when not zero** are left out by the system that reports them: Kafka's
  topology omits `topicNamesOmitted` when every topic was named, so the Overview and Topology need no per-key rule.
  Zero problem counts stay.
- **ActivityList rows are one line**, in subgrid columns (time, kind, sentence, who, outcome) every row shares; the
  sentence ends in an ellipsis with a title when cut, and its link is a block one target tall (WCAG 2.5.8). Below
  30 rem the sentence and who did it take a second line. The contract's two-line sentence is gone.
- **Nodes**: four columns (Name, State, Role, Version, all shown) and no Columns control; Answered is dropped, since
  the state and the section's "N of M answered" say it. At most ten nodes are listed, worst first as the server sorts
  them, then "and N more in Topology". A node list withheld for a permission is a neutral notice.
- **HealthSummary's action** sits at the end of the heading's line (`Section` actions), not on a line of its own.

### Second round (after the `ux-reviewer`)

- **A figure's reason takes up to two lines** (`Stat` `clampReason`), with its whole text in a title when cut and
  always whole to assistive technology (the value names it as its description). Every cell reserves label, figure and
  two lines, in loading too, so a reason that wraps moves nothing.
- **A reason every unknown figure shares is said once**, under the band, which names it as its description: an
  unreachable cluster no longer repeats "No node answers now, …" seven times.
- **Not reported is quiet.** A figure the system is known not to have keeps its cell and its reason, but its word is
  at text size and weight, so a healthy page of a system without it stays calm. Unavailable and Withheld stay at the
  figure's size: they are problems.
- **A linked figure is one target**: the name's link is stretched over the cell (one tab stop), the cell takes the row
  hover fill and the name's underline under the pointer and a focus ring inside its edge from the keyboard. Figure
  names, activity sentences and node names are underlined only under the pointer or the keyboard
  (`InlineLink` `quiet`); the hover fill, the stretched target and the focus ring are the cue. Links in running text,
  "Open" and the footer links keep their underline (axe `link-in-text-block` holds).
- **The system band follows the key figures' tracks** (`FigureBand` `alignWith`): when its figures fit one row of the
  shared band's tracks, its cells take that cell width and the dividers line up; a lone system figure is one cell, not
  an 18 rem card. Bands measure their container, so both pack alike.
- **The health card says what the attention list adds up to** (`ui/overview/attentionFact.ts`), first and in strong
  weight: "3 critical and 5 warning items need attention", "at least" for the severity a cut list ends in, nothing it
  cannot count. The Overview and Topology both feed it, so a Healthy verdict reached on reachability never reads as
  all-clear above critical items. The verdict itself stays the server's.
- **Needs attention is a subgrid** (fixed time and Open tracks every row shares), so a row with no time or no Open
  lines up; a detail cut at two lines has a title.
- **Recent activity is honest about missing sources**: "Recent activity is incomplete." then the reasons, and "No
  recent activity" only when every source answered. A row says its outcome only when it is not Succeeded. A row with
  somewhere to go is one target, like a figure cell.
- **One loading form**: bars where the lines will be (`ui/overview/Placeholder.tsx`) for the health card, the lists
  and the nodes, beside the figures' skeleton cells; no spinner on the first load.
- **Nodes**: a node list that could not be read is a neutral notice ending "It is read again with the next refresh.";
  a never-contacted cluster's next step ("Check the connection settings") is only on the health card.
- **Metrics' current values** carry the Overview's names (Messages waiting, Messages added, Messages acknowledged,
  Consumers); the chart titles stay.

### Third round (after the final `ux-reviewer` pass)

- **The health card says two things, each with its term** (S1). "Cluster" and the verdict (the cluster's own word,
  as the header chip and the estate say it: ADR-0215), then a hairline, then "Open items" and one badge per severity
  in its own tone ("4 critical", "at least 13 warning"), or "None" when every source answered and nothing is listed.
  An incomplete list with nothing in it shows no "Open items" at all, so the card never claims a count it did not see.
  The facts (nodes answered, since when) follow, quieter. The verdict and the counts are a `dl`, so a screen reader
  hears each term with its value; only the verdict is live. `attentionFact` became `attentionCounts` (structured)
  and `countWords`. The bold "N critical items need attention" sentence is gone. Topology uses the same card.
- **A health note that repeats a listed item is dropped** (`notesNotListed`): a note that opens with a listed row's
  subject. Causes the list has no row for (a node that did not answer, the partitions it names) stay.
- **Needs attention is capped at seven rows** (S2-3), the most severe, with "Show all N" in place under the list
  (`aria-expanded`, focus stays on the button; showing fewer keeps the button in view with `scrollIntoView
  ({block: 'nearest'})`, never a jump to the top). "and N more, not shown" (the server's cap of 20) shows once the
  list is open, or when it was never capped. Items that say the same thing of the same subject from the same source
  are one row with "×N" (the live stack's three identical firing instances of one rule). Topology gets the same.
- **The subject has the first claim on the row** (S2-2): `minmax(16rem, 1.4fr)` against the message's
  `minmax(14rem, 1.6fr)`, shortened in the middle (`MiddleTruncate`, the table's own) so the tail that tells
  `orders.segment-…-12.terminal` from its neighbour stays; the whole subject is the title and what assistive
  technology reads. "Open" is named "Open <subject>". The message stays clamped at two lines with its title.
- **A figure that is not known is quiet** (S2-4): "—" for Unavailable (the word stays for assistive technology),
  "Withheld" and "Not reported" in words, all at text size and the dimmed colour. Every reason is said once, under the
  band, as a list: "In flight: Apache Kafka does not report…"; when every unknown figure shares one reason it stands
  alone. Each value names its line as its description. The second-round rule (reason in the cell, two lines
  reserved) is replaced.
- **Cells take their height from their content** (S3-8); a row's cells match through the grid. A label is one line,
  cut with an ellipsis and a title. `packBand` now never leaves one figure stretched across the last row: it widens
  the trend or picks fewer columns so the last row holds two (7 with a trend at 200%: 3 + 2 + 2 with the trend on two
  tracks), and when no layout can (7 plain figures in threes) it lays rows as even as the count allows, each row's
  figures sharing its width (3 + 2 + 2 on six tracks).
- **A figure marked as wrong says so in a word** (S3-7): a Warning or Critical badge under the value, inside the
  cell, which takes the tone's tint (`--as-tone-*-bg`). The rule on the divider is gone. The badge sat in the
  label's line first and cut "Messages waiting" to "Messages w…" at 1440; under the value it cuts nothing.
- **The trend reads honestly** (S2-5): a faint dashed run along the floor under every stretch of missing samples;
  the caption says "3 of 30 samples, last hour" when any are missing (the count first, so a narrow cell cuts the
  window, not the count) and "Not enough samples for a trend" below two, while the figure itself stays shown. The
  line is a tab stop: the pointer or the arrow keys (Home, End) move a cursor and a point over it and the caption reads
  the interval ("12:02 · 182.5 msg/s", "11:42 · no sample"); keyboard moves are announced politely. The plot keeps
  its size in every state, so hovering moves nothing. No animation: it is read many times a day.
- **One heading size** (S3-9): the system's figures are their own h2 section after Key figures, not an h3 inside it.
  On Topology, Needs attention follows Health directly, then the figures, then the diagram.
  *Reversed after the browser test of the cluster-topology spec ("the diagram follows the cluster without moving"):*
  on Topology, Needs attention and the system's notes sit below the diagram, so a refresh that adds one moves no
  tile; the health card above carries the open-items count. The Overview, which has no diagram, keeps attention first.
- **Loading holds the page** (S3-10): the header's subtitle line is held with a no-break space, and the skeleton has
  the system figures' section (its heading uses the system's name from the cluster the shell already read) with one
  cell on the key figures' tracks.
- **Metrics** (S3-11): the request-reply latency panel sits with the charts, above "This window as a table". Every
  metric chart draws faint solid horizontal lines at its value ticks and no vertical rules: `gridAxis` was `"y"`,
  which in `@mantine/charts` draws the vertical lines; it is now `"x"`, and `gridProps` sets a solid stroke.
- **Setup review is a list of rows** (S2-6): one row per finding (severity, title, node or "Whole cluster", "first
  seen" in the console's clock format with the full time as its title, and Accepted or Not re-checked when they
  apply), a disclosure button with a chevron that turns. Opened: the code, the acceptance note, impact, evidence, fix,
  snippet, caveats and the actions. A critical finding opens by itself only when it is the review's one finding. The
  view keeps which rows are open by finding, so a row stays open when accepting moves it to "Accepted as known risks".
  The evidence tables have no Columns menu. The severity key moved under the findings as a quiet `dl`, apart from the
  filter pills, which looked like the same badges.
- **The failed first read** (S4) names the read ("The cluster's overview could not be read. Topology and Alerts read
  the cluster on their own, so they may still answer.") with a filled Retry and links to Topology and Alerts.
- **Copy** (S4): "Nodes are discovered from the seed once it answers." is now "The nodes are listed here once Rahdar
  reaches the cluster." A node list that could not be read is an EmptyState ("Nodes not shown" and why), not a notice.
  When no node answered but their names are known, Nodes keeps its table with each node "Did not answer" and the
  sentence under it, instead of a bare list of names.
- **Not changed: the slashed zero** (S3-13). Atkinson Hyperlegible Next draws its zero slashed by design and has no
  unslashed alternate: `font-feature-settings: "zero" 0`, `ss01`–`ss05` and `cv01`–`cv05` render the same
  glyph (probed in Chromium on the bundled variable font). An unslashed zero in figures needs another face for them,
  which is a token and font decision for an ADR, not this pass.
