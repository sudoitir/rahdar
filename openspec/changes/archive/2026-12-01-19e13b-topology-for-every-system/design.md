## Context

Artemis draws its topology from `GET /clusters/{id}/topology` on a bespoke canvas (`web/src/features/clusters/`). Kafka draws a cluster page from `KafkaClusterView` on the shared `ui/DiagramView` with ELK. RabbitMQ has `RabbitMqNodes` as a table and `RabbitMqShovels` / `RabbitMqFederation` as paged lists. The new screen must look and behave like Artemis's for all three, so the picture is derived once, on the server, from a neutral model.

## Goals / Non-Goals

**Goals:** one screen, one contract, one derivation per system; every state in words; boxes that do not move when the cluster refreshes; the same facts in the diagram, the panel, the table and the MCP tool.

**Non-Goals:** any write; message tracing; replacing `ui/DiagramView` (plugins use it); queue leaders per RabbitMQ node.

## Decisions

### 1. The server builds the picture

A platform port `TopologyGraphSource` (`system()`, `graph(clusterId)`), one bean per system module (the pattern of `ClusterRegistrar`), behind `TopologyGraphService` (access `cluster:read`, a heavy-read permit, withholding of names without `destination:read`) and `GET /api/v1/clusters/{clusterId}/topology/graph`. The existing `GET …/topology` stays while triage and the MCP resource read it.

Rejected: an adapter per system in the web app. `clusters` may not import `kafka` or `rabbitmq`, the words would be derived twice, and the MCP tool would disagree with the screen.

### 2. The contract (JSON; every field is always present, an absent value is `null`, never omitted)

Every inner object is a named record in `ClusterViews`-style Java (`platform/clusters/web/`), required unless marked nullable, so `schema.d.ts` generates real types.

```
Tone    = "ok" | "warn" | "danger" | "unknown"            // one enum for strip, groups, nodes, edges, attention
Unit    = "bytes" | "count" | "ratio" | "seconds" | "records"
Kind    = "text" | "identifier" | "code" | "time" | "status"     // the DataTable column kinds

TopologyGraphView {
  system: string                       // "artemis" | "kafka" | "rabbitmq"
  observedAt: instant
  signature: string                    // hash of node ids, states and edge tones; equal => the canvas skips re-layout
  complete: boolean                    // false when a cap or an unreachable node limits the read
  incompleteReason: string | null      // words
  notes: string[]                      // ZooKeeper, pre-4.0, capped, ...
  withheld: { what: "topicNames", permission: string, words: string }[]
  strip: { tone: Tone, answered: int, total: int,
           items: { key, label, value: number|null, unit: Unit|null, atLeast: boolean, tone: Tone, reason: string|null }[] }
  columns: { key, label, kind: Kind, priority: "essential"|"high"|"normal"|"low" }[]   // the table twin's fact columns, one set per system
  groups: { id: "<kind>:<name>", kind: "pair"|"rack"|"quorum"|"cluster"|"external", label, tone: Tone, words: string|null,
            quorum: { leader: string|null, majority: boolean|null, reason: string|null } | null }[]
  nodes: {
    id: string                         // "<system>:<kind>:<native id>", unique in the graph; externals "ext:<host>:<port>"
    name: string
    kind: "broker"|"controller"|"broker+controller"|"external"
    role: string                       // words: "Primary", "Backup", "Broker", "Controller", "Cluster node", "Upstream"
    groupIds: string[]                 // [0] places the node in a column; the others only draw frames
    mark: "live"|"standby"|"behind"|"down"|"unmanaged"|"split"|null   // the layout keys on this, not on tone
    tone: Tone
    state: string                      // words, always set: "Serving", "Not reached", "Alarm: memory" ...
    reason: string | null
    measures: { key: "memory"|"disk"|"fds"|"connections"|"uptime"|"leaders"|"replicas"|"outOfSync"|"voterLag",
                label, value: number|null, limit: number|null, limitKind: "ceiling"|"floor", unit: Unit, atLeast: boolean, reason: string|null }[]
    facts: { key, label, value: string|null, sort: string|number|null, kind: Kind, hint: string|null }[]
    links: { label, path }[]           // path relative to the cluster, e.g. "kafka/brokers/2/config"
    actions: { key: "addManagementUrl", label }[]
    endpointIds: string[]              // feeds the slot's nodeIds; empty for Kafka, RabbitMQ and externals
  }[]
  edges: { id: "<kind>:<from>|<to>" (endpoints sorted when not directed),
           from, to, kind: "replication"|"co-replication"|"partition"|"federation"|"shovel",
           tone: Tone, words: string, count: int|null, broken: boolean, directed: boolean }[]
  omittedEdges: int
  attention: { id, subject, words, tone: Tone, path: string | null }[]
}
```

Rules:

- `tone` is `ok` only when the system said so; a state nobody read is `unknown`, never `ok`. A group's tone is sent, not worked out by the web (an Artemis split brain is a `danger` pair whose boxes carry `mark` `split`; the Kafka quorum's majority is on the group).
- The box shows the first three `measures`, which are ordered by importance; the panel shows all of them with their limits. The web formats by `unit` alone (bytes in IEC, a ratio as a percent, seconds as a duration). A measure the system does not report has `value` `null` and renders "Not reported"; its `reason` is set only when it adds something (a node not reached, a placement not read). `atLeast` marks a floor ("at least 2,000 topics").
- `limitKind` says which way a limit bites: `ceiling` (memory, file descriptors, disk used as a ratio) is bad when the value goes above it, `floor` (disk free in bytes, against the broker's minimum) is bad when it falls below it. The web never assumes a limit is a ceiling.
- `facts` are the panel's rows and the table twin's cells; `columns` declares which keys are columns, so the table sorts on `sort` (a raw timestamp for "Last seen") and renders by `kind`. RabbitMQ listeners are one joined `code` fact.
- An `external` node has no measures; its facts hold the address with credentials removed and the vhost, its links point to the shovel or federation row, and its tone is `unknown` unless the link state says otherwise.
- Kafka problem totals (under-replicated, offline, preferred-leader mismatches, topic names omitted) are strip items with `atLeast`; the attention rows carry up to 20 topic names, and `withheld` says when names were held back.
- `count` and `omittedEdges` are exact. Ids are stable across reads, so a refresh never reorders or moves a box.
- Live: the `topology` stream topic is a payload-free signal; the web refetches and compares `signature`.

### 3. Per system

- **Artemis**: `ArtemisTopologyGraph` from the discovered topology and the health store. HA pairs are `pair` groups; the words of `nodeFacts.ts` move to Java and are pinned by the same cases as Java tests. Load figures come from the OpenBroker measures.
- **Kafka**: `KafkaTopologyGraph` replaces `KafkaClusterView` and keeps its single batched read, its 2,000-topic floor ("at least"), the ZooKeeper and pre-4.0 notes, the 200-pair cap with `omittedEdges`, and the withheld topic names. Racks are `rack` groups; the controller quorum is a `quorum` group whose leader is named in words. Co-replication edges are `warn` when a shared copy is out of sync and `danger` when offline. Load is computed from placement (leaders, copies held, out of sync); the SDK reports no Kafka node resource figures, so the box does not spend a measure slot on them: every broker and controller node carries one fact, `resources` ("Memory, disk, file descriptors": "Not reported", hint "Kafka's administration API does not report them"), a low-priority table column. A node that is not reached is unknown, never danger; a controller-only node is counted in answered and total.
- **RabbitMQ**: `RabbitMqTopologyGraph` reads nodes, shovels and federation links, bounded to 500 links (`complete` false past it). Cluster nodes are one `cluster` group; a partition is a `broken` `danger` edge "partitioned from X"; an alarm is the node's state. Upstreams and shovel endpoints are `external` nodes keyed by host and port with credentials removed (the redaction the shovel views already apply, tested). Arrows carry the link state.

### 4. OpenBroker: node load as metric attributes

New constants in `MetricKeys` on `NodeDescription.attributes()`, no new type: `openbroker.node.memory.used|limit` (By), `.disk.free|free.limit` (By), `.disk.usage|usage.limit` (1), `.file_descriptors.used|limit`, `.connection.count`, `.uptime` (s). "Memory" is what the node counts against its flow-control limit. An absent key means not reported. RabbitMQ fills them from `/api/nodes` in its existing read; Artemis adds the attributes to its existing per-node broker read (names checked with ctx7). Kafka reports none. The TCK checks that a present measure is not negative and a disk fraction is at most 1 (a node in alarm lies past its limit, so used-under-limit is not checked), and each driver's TCK lists the keys it must report. Version 0.14.0, additive.

### 5. The screen

All in `features/clusters`: `TopologyCanvas` (group frames, boxes with up to three measures, edges with tone and words, dashes for broken, count labels; deterministic columns, no ELK, so a refresh never moves a box inside its frame), `layout.ts` (neutral columns: a pair is a fixed stack, primary above backup by role then id, and the mark shows in styling and words only; racks are columns; the quorum is a band above the frames; externals on the right), `NodePanel`, `TopologyTable`, new `HealthStrip` and `AttentionSection`, and `graphFacts.ts` replacing `nodeFacts.ts`. `ViewControls` gives fit and zoom; the overview map has its own row below the diagram. URL: `?node=`, `?view=graph|table`. Keyboard: one tab stop, arrows move, Enter opens the panel, Escape closes it and returns focus. `topology.node.marks` stays, fed by `endpointIds`. The `Topology` nav row names no system (the plugin SDK type is unchanged), and a system with no topology source answers 409 and the page states it; a cluster's landing page opens it. Removed: Kafka `ClusterView*`, `clusterGraph*`, its route and nav row; RabbitMQ `NodesView`.

Live: Kafka and RabbitMQ scrapes publish the `topology` stream topic when the node or state signature changes, as Artemis does.

### 6. States

Loading, empty (no node answered), error with retry, partial (an unreachable box and "2 of 3 answered"), capped ("N omitted"), not reported, no permission (the nav row disabled with its reason; the API refuses), withheld names. Light and dark, desktop only. Colour is never the only carrier: every tone has words.

### 7. MCP

`describe_topology` (cluster id) under `cluster:read`, on `TopologyGraphService`, replaces `kafka_describe_cluster`. `McpToolSchemaBudgetTest` is raised only if it fails, with the reason.

## Risks / Trade-offs

- The Kafka read is a full partition walk and is now triggered by live updates: publish only when the signature moves, and keep the heavy-read permit.
- Shovel and federation URIs carry credentials: redaction is tested, and a reviewer reads it.
- Moving Artemis's words to Java can change them: the existing cases pin them.
- Two disk measures (bytes free, fraction used) are uneven on purpose: systems report one or the other.

## Migration Plan

No backward compatibility before the stable release. The Kafka Cluster page, `GET …/kafka/cluster`, `kafka_describe_cluster` and the RabbitMQ Nodes page are removed in the same release; the commit is marked breaking. Rahdar ADR-0233 is superseded by a new ADR; OpenBroker gets an ADR for the measures.

## Open Questions

None.
