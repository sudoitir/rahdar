## Context

The Dashboard (`/`) is the shell's `HomeView`, which renders the `estate.dashboard` slot. Today only `features/clusters` fills that slot, with an estate-wide Subscriptions grid that polls `GET /subscriptions` every 5 s. Issue 39 asks for a page that tells an operator what needs attention across every broker. It must be read from the scrape cache, filtered per caller, bounded, and correct with one cluster or many.

What exists:
- **Health.** Each cluster's health is formed per system from what the scrape stored (ADR-0215). Kafka and RabbitMQ read their health stores, and Artemis reads the stored node rows.
- **Scrape cache.** Subscription snapshots carry depth, in-flight and consumers. Metric samples come at a 60 s heartbeat (ADR-0220).
- **Alerts.** Firing alerts can be counted per cluster.
- **Approvals.** Held operations carry a cluster id.
- **Triage.** Consumer-health verdicts are computed from the cache with no broker call.
- **Audit.** The audit trail is per cluster.

Two reads break "never live":
- The dead-letter view reads the broker's address settings on every request.
- The subscription roll-up asks a broker connection for kind ids.

## Goals / Non-Goals

**Goals:**
- One request serves the whole Dashboard, whatever the cluster count. It is bounded and never calls a broker.
- Everything is filtered per caller. A cluster the caller cannot see is absent everywhere. Totals count only readable resources.
- It is honest: an unreachable or stale cluster keeps its row and says why. A figure is never zero by absence. Totals say exact or estimate.
- Find covers destinations, topics, subscriptions and groups across visible clusters.

**Non-Goals:**
- Custom widgets and saved layouts.
- Cross-cluster alert rules.
- An estate audit page.
- An estate SSE topic.

## Decisions

### D1. A per-replica digest of the scrape cache, filtered per request (ADR-0238)

`feature.estate` keeps one **digest** per cluster: an unfiltered summary of the cache.

**What a digest holds:**
- the subscription rows (roll-up with stale marking);
- the cluster's one-hour rate series (messages added, 2 min step);
- triage's verdicts;
- the dead-letter destinations;
- the node rows (reachability);
- the health with its first cause.

**How a digest is built:**
- It is cached per replica for 15 s (tier B) and built single-flight per cluster.
- It is built with no security context, using only the unguarded cache reads the schedulers use. A digest never carries the permissions of the caller who caused its build.
- It never touches the broker gateway.

**Per request**, the service:
- keeps the clusters the caller can see;
- filters each digest's rows with the caller's resource filter, then sums;
- merges the attention items from:
  - firing alert counts (alert-read filtered);
  - held operations the caller can decide (one read);
  - reachability and health;
- reads recent changes in one query, scoped by the per-cluster audit visibility rule.

**Cost:** about five cache queries per cluster per 15 s per replica, whatever the number of viewers. Each request adds three small queries.

**Rejected:**
- *Building on the scrape-tier event.* It is synchronous on the scrape thread, and it would work when nobody looks.
- *A per-feature signal SPI.* There are four fixed sources, and plugins extend the page through the slot.
- *SSE.* Stream topics are per cluster, and a 15 s digest gains nothing from push. The page polls every 15 s and pauses while hidden.
- *An ETag.* The body is small and a 304 saves no compute.

### D2. Unreachable is told apart from degraded

`ClusterSummary` gains these fields:
- `reachability`, derived from the stored node rows:
  - `NEVER_CONTACTED`: no node was ever seen;
  - `UNREACHABLE`: no node answers now;
  - `PARTIAL`: some nodes do not answer;
  - `REACHABLE`.
- `healthCause`: the first cause in words.
- `lastSeenAt`.

The health `Level` is unchanged. The attention list shows a cluster as **Unreachable** when `UNREACHABLE` or `NEVER_CONTACTED`, and as **Degraded** for `DEGRADED` or `CRITICAL` when reachable.

### D3. Discovery caches dead-letter destinations and destination names (ADR-0239)

The discovery tier (1 min) does two things for each cluster:
- It reads the dead-letter and expiry destinations through the system's dead-letter extension, and upserts them into `dead_letter_destination`.
- It lists the destinations through the gateway's generic resource listing, the same call the Destinations view makes, and upserts their names and kind labels into `destination_name`. Names that are gone are removed.

A failed read keeps the last rows and records the failure, so the dead-letter view says "unavailable" with the reason when it has never read. The dead-letter view reads the cache. Its live read is removed. A system without a dead-letter extension (Kafka, RabbitMQ) answers *not applicable*.

The rejected alternative is to match dead-letter destinations by name, which would misreport a custom dead-letter address.

### D4. The roll-up takes kind ids from the cluster's registered kinds

The subscription roll-up asks the cluster's registered kinds for its subscription and destination kind ids, instead of asking a broker connection. Neither the digest nor triage can then open a connection.

### D5. Find

`GET /api/v1/estate/find?q&kinds&limit` matches the query case-insensitively against the cached names:
- subscriptions: the queue, the group, and the destination it reads;
- destinations: from `destination_name`.

It is filtered by the caller's resource filters on each visible cluster.
- `q` shorter than 2 characters is `400` `query-too-short`.
- `limit` defaults to 20, with a maximum of 50. Prefix matches rank before substring matches, then by name.
- `truncated` counts what was cut.

It is offered as a command palette source on every page, and the Dashboard's **Find across clusters** button opens the palette.

### D6. Bounds

| List | Bound |
| --- | --- |
| attention | 50 |
| top backlogs | 10 |
| stalled | 10 |
| recent changes | 15 |
| cluster rows | 200 |

Each list carries `truncated`.

### D7. The page (visual direction and motion)

The page reads top to bottom:
1. **Header.** Freshness ("Updated 12 s ago") and **Find across clusters**.
2. **Attention.** A bordered list, with `StatusBadge` words, the subject, the cause and **Open**. All healthy is one quiet line, said only after a complete read. A partial read names what could not be read.
3. **Totals.** Four `Stat`s, each captioned *exact* or *estimate* with its reason.
4. **Clusters.** A static `DataTable` grouped by system. A table rather than cards, because it reads the same at 1 and 20 clusters, its figures align, and it stays monochrome.
5. **Top backlogs and stalled subscriptions**, side by side.
6. **Recent changes.**

The sparkline is `@mantine/charts` `Sparkline`:
- neutral token stroke, no colour fill;
- gaps are never drawn as zero;
- its `aria-label` gives the last value and the trend in words;
- fewer than two samples shows "Not enough samples";
- it is withheld with a reason from a caller who cannot read every subscription of the cluster.

**Motion:** the page is seen tens of times a day.
- Nothing animates on a poll.
- A new attention row fades in over 150 ms with `cubic-bezier(0.23, 1, 0.32, 1)`, opacity only.
- Loading frames fade in after 150 ms.
- Buttons keep their press feedback.
- Nothing moves under reduced motion.

The estate Subscriptions grid moves unchanged to `/subscriptions` (estate sidebar, Messaging).

## API contract

```
GET /api/v1/estate/overview   (authenticated; no permission needed: an empty estate is a valid answer)
200 {
  asOf: instant, partial: boolean, partialReasons: string[],
  totals: { clusters: int,
            backlog | inFlight | consumers: { value: long|null, accuracy: EXACT|ESTIMATE|UNAVAILABLE, reason: string|null } },
  systems: [ { system: { id, name },
               clusters: [ { id, name, environmentId|null,
                             health: OK|DEGRADED|CRITICAL|UNKNOWN, healthCause|null,
                             reachability: REACHABLE|PARTIAL|UNREACHABLE|NEVER_CONTACTED, lastSeenAt|null,
                             freshness: { asOf|null, state: LIVE|STALE|UNAVAILABLE, reason|null },
                             nodes: { total, reachable },
                             backlog: { value|null, accuracy, reason|null },
                             inFlight: long|null, consumers: long|null, subscriptions: int,
                             rate: { state: OK|INSUFFICIENT|RESTRICTED|UNAVAILABLE, reason|null,
                                     windowSeconds, stepSeconds, points: [ { ts, value } ] },
                             deadLetters: { state: OK|NOT_APPLICABLE|UNAVAILABLE, count: long|null, reason|null },
                             firingAlerts: int|null } ] } ],
  clustersTruncated: int,
  attention: { items: [ { kind: ALERT|CLUSTER_UNREACHABLE|CLUSTER_DEGRADED|APPROVAL,
                          severity: critical|warning|info, clusterId|null, clusterName|null,
                          subject, words, since|null,
                          target: { view: alerts|cluster|approval, id } } ], truncated: int },
  topBacklogs: { items: [ { cluster: { id, name, system }, subscriptionId, name, destination,
                            backlog: { value|null, accuracy, reason|null } } ], truncated: int },
  stalled: { items: [ { cluster, subscriptionId, name, verdict, cause, depth|null, consumers|null } ], truncated: int },
  recentChanges: { state: OK|RESTRICTED, reason|null,
                   items: [ { id, ts, clusterId, clusterName, username, action, targetName|null, outcome } ] }
}

GET /api/v1/estate/find?q=<≥2 chars>&kinds=destination,subscription&limit=<1..50, default 20>
200 { items: [ { kind: destination|subscription, kindLabel, name, destination|null,
                 cluster: { id, name, system } } ], truncated: int }
400 problem+json type …/query-too-short
```

**Rules of the contract:**
- **Points** are buckets with data. A missing bucket is a gap, never zero.
- **Unavailable clusters.** A cluster without a readable snapshot keeps its row with null figures and a reason. Totals then become `ESTIMATE`, with the reason naming the clusters left out, or `UNAVAILABLE` when nothing is readable.
- **`rate.state` RESTRICTED** applies when the caller does not read every subscription of the cluster.
- **`recentChanges.state` RESTRICTED** applies when the caller reads the audit of none of the visible clusters.
- **`firingAlerts`** is null without `alert:read` on that cluster.

**Permissions:**
- A cluster is listed only when the caller can see it.
- Rows, totals, top lists, stalled and find count only readable subscriptions and destinations.
- Attention items name only visible clusters.
- An approval item appears only when the caller can decide it.

The `estate_overview` MCP tool takes no arguments. It returns the attention list, the clusters (without `rate.points`) and the totals, and is filtered like REST.

## Risks / Trade-offs

- **The destination listing is a new broker read per cluster per minute.** It runs on the discovery tier, batched per node, through the rate limiter. A system with no batched listing uses its cheapest list call.
- **Partial readers.** A partial reader sees no sparkline. The alternative, a per-queue series per viewer, costs a query per viewer per cluster.
- **Approvals.** Held approvals can show on the Dashboard up to 15 s late. The Approvals page and the inbox stay live.
- **Bookmarks.** A bookmark of `/?q=…` loses its filter. This is marked breaking.

## Migration Plan

There is nothing to migrate. Before the stable release, the two tables are added to `platform.scrape`'s baseline changeset (ADR-0192), and operators recreate the database. The caches fill on the first discovery tick.
