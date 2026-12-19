# ADR-0269: Plugins get an estate event stream and may list estate pages under Messaging

- **Status**: accepted
- **Date**: 2026-12-18
- **Deciders**: Mahdi Amirabdollahi
- **Amends**: [ADR-0235](0235-an-estate-level-above-the-clusters-has-its-own-sidebar.md) item 3 (a plugin's estate entries are always under Plugins)

## Context

A plugin can contribute a page outside any cluster (`rootRoute`, `estateNav`), and its backend can act on several
clusters. Two things were missing for a plugin whose page is about work across clusters:

- **Live updates.** The browser opens the event stream only inside a cluster (`useClusterStream` in
  `ClusterLayout`), and `SseHub` keeps its subscribers per cluster. A plugin's estate page got no events at all, so it
  could only poll. The plugin estate design explicitly left estate-wide topics out.
- **Placement.** ADR-0235 item 3 lists every plugin estate entry under Plugins. A plugin whose page is messaging work an
  operator does every day, rather than plugin administration, then sits apart from the messaging entries it belongs
  with.

## Decision

1. **One estate stream per tab.** `GET /api/v1/estate/stream?topics=<csv>` carries only topics that enabled plugins
   declare. Rahdar's own topics (topology, health, queues) are never on it, because their volume grows with the number
   of clusters. A request that keeps no topic is refused with the problem `stream-topics-unknown`.
2. **Each frame is checked against its own cluster.** `SseHub` keeps estate subscribers beside the per-cluster ones,
   and a held frame carries its cluster id. The same per-frame decision as the cluster stream applies: the cluster
   must be visible to the caller, and the frame's queues and addresses must be readable. A cluster added or a grant
   changed later is covered without reconnecting.
3. **No replay.** There is no single cursor across clusters. A client that reconnects with a last event id gets
   `resync` and refetches. At most five estate streams per user; a sixth closes the oldest.
4. **The web side.** The estate shell mounts `useEstateStream` only outside a cluster, and only when an enabled
   feature declares `estateStreamTopics`. It reports into the same status store as the cluster stream, so the
   freshness bar is honest on estate pages. A handler gets `{clusterId, data, invalidate}`. Because frames from many clusters share one connection, a payload
   frame is sent on the estate stream as `{topic, clusterId, ts, data}` (a signal keeps its usual envelope), and the
   client hands the handler the same `data` string a cluster stream's handler gets. On `resync` Rahdar
   invalidates every query whose key starts with the plugin's id, so an estate query key starts with it.
5. **A plugin estate entry may sit under Messaging or Plugins.** Any other heading is still listed under Plugins.
   Item 7 of ADR-0235 is unchanged: the entry is gated by a global permission, and what the page lists is filtered per
   cluster by the server.
6. **No contract bump.** Both additions are optional fields. `Contract.VERSION` moves only if japicmp flags a break.

## Consequences

- A plugin's estate page is live across clusters with one connection, and a plugin about messaging work sits with
  Rahdar's messaging entries.
- A reconnect costs a refetch of the plugin's estate queries instead of a replay.
- Every replica holds estate subscribers that see every plugin frame of every cluster, before the per-frame check.
  This is bounded by the five-per-user cap and by plugin topics only.
- Plugin authors key estate queries under their plugin id, or they miss the refetch on `resync`.

## Alternatives considered

- **Polling estate pages.** It is simpler, but a run feed is not live and every plugin reinvents the interval.
- **One cluster stream per cluster in the browser.** That is N connections per tab, beyond what browsers allow per
  origin over HTTP/1.1.
- **Rahdar's own topics on the estate stream.** Their volume grows with the estate, and no estate page needs them.
- **Replay across clusters.** Each cluster's events have their own order, and merging them into one cursor would need
  a new store for a gain that `resync` gives already.
- **Any estate heading for a plugin.** Overview and Administration are about the installation itself, and a plugin
  there would read as part of Rahdar.
