## Context

- `SseHub` keeps subscribers by cluster (`byCluster`), and `StreamController` needs a `clusterId`.
- `useClusterStream` mounts only in `ClusterLayout`, so an estate page has no live events.
- `web/src/kernel/plugins/validate.ts` (`checkPlugin`) rewrites every plugin estate entry to `group: 'plugins'`, as ADR-0235 item 3 says.

## Decisions

1. **One estate stream per tab, for plugin topics only.**
   - Rejected: polling estate pages (no live view).
   - Rejected: one cluster stream per cluster in the browser (N connections per tab).
   - Rejected: carrying Rahdar's own topics (topology, health, queues), whose volume grows with the number of clusters.
2. **Frames are checked per frame, against the frame's own cluster.** The existing `StreamAccess.narrow` runs for each frame, so a cluster the caller cannot see never leaks, an `About` filter applies, and a grant change applies to the next frame. `Subscriber.Held` gains the frame's `clusterId` because an estate subscriber's drain is not bound to one cluster.
3. **No replay.** There is no single cursor across clusters. A client that reconnects gets `resync` and refetches.
4. **Messaging is allowed for plugin estate entries.** This amends ADR-0235 item 3 in ADR 0269. Item 7 (gated by a global permission) is unchanged.
5. **No contract bump.** `estateStreamTopics` and the Messaging heading are optional additions, and no existing export changes shape. japicmp is run; a Java break would bump `Contract.VERSION`.

## Backend

- **`kernel/stream/Subscriber.java`**: `Held` gains `UUID clusterId` as its first component. The convenience constructors keep their arity and pass `null`. Control frames (ping, `resync`, `reconnect`, `evicted`) carry `null` and are never narrowed.
- **`kernel/stream/SseHub.java`** (`@PluginApi`, additive only):
  - Add `Set<Subscriber> estate`, plus `Map<UUID, Deque<Subscriber>> estateByUser` for the five-per-user cap.
  - Add `registerEstate(Subscriber)` and `removeEstate(Subscriber)`. An estate subscriber's drain calls `sendTo(frame.clusterId(), subscriber, frame)`.
  - `deliver(BusFrame)` builds `Held` with `frame.clusterId()`. After the cluster's own subscribers, it offers the frame to every estate subscriber that `wants(topic)`, only for a plugin topic.
  - `heartbeat`, `closeEndedSessions`, `closeEndedTokens` and `closeAll` also walk the estate set.
  - Add the gauge `rahdar.sse.subscribers{level=cluster|estate}`.
- **`kernel/stream/StreamTopicRegistry.java`**: add `Set<String> pluginTopics()`.
- **New `kernel/stream/web/EstateStreamController.java`**: `GET /api/v1/estate/stream?topics=<csv>[&lastEventId=]`; `Last-Event-ID` is accepted.
  - A draining or stopped replica answers 503, exactly as `StreamController` does.
  - No principal: 401.
  - `topics` keeps only members of `pluginTopics()`. When none is left, answer 400 with `stream-topics-unknown` ("No topic this stream can carry"; the detail lists what was asked). It never falls back to the default topics.
  - A sixth stream for one user closes that user's oldest with `evicted`.
  - A presented last event id gets `resync` right after the greeting.
  - The problem type is declared in the stream module's `*Problems` class, and `docs/problems.json` is regenerated.

## Web

- **New `kernel/stream/streamStatus.ts`**: the status store (`SEVERITY`, `owned`, `publish`, `useStreamStatus`) moves out of `useClusterStream.ts`, which imports it.
- **New `kernel/stream/useEstateStream.ts`**:
  - It opens one `EventSource` over the union of the enabled features' `estateStreamTopics` keys, and none when that union is empty.
  - It has the same backoff, `reconnect`, silence watchdog and paused-refresh handling as `useClusterStream`, and reports into `streamStatus.ts`.
  - A frame calls the handler with `{clusterId, data, invalidate}`.
  - `resync`, or the first open after a failure, invalidates the query-key prefix `[feature.id]` of every feature that declares estate topics. The convention, written in the field's doc comment and the guide: an estate query key starts with the plugin's id.
- **`kernel/shell/RootLayout.tsx`**: a small `EstateStream` component calls `useEstateStream()`. It is rendered only on signed-in pages outside a cluster, beside `EstateNav`, so it unmounts on entering a cluster.
- **`kernel/feature.ts`**: `RahdarFeature.estateStreamTopics?: Record<string, TopicHandler>`.
- **`kernel/plugins/validate.ts`**:
  - `topicProblem` also checks the `estateStreamTopics` keys.
  - The estate entry rewrite keeps `'messaging'` and coerces any other group to `'plugins'`.
- **`kernel/nav/estateGroups.ts`**: the comment is updated.
- **`examples/plugin-template/web/src/feature.tsx`**: `estateStreamTopics: { [ID]: ({ invalidate }) => invalidate([ID, 'estate']) }`. `NotesEstateView` uses the key `[ID, 'estate']`. The estate entry stays under Plugins, with a comment that Messaging is allowed.

## Docs

- `docs/adr/0269-plugins-get-an-estate-event-stream-and-may-list-estate-pages-under-messaging.md` (renumber at merge if taken). ADR-0235 gets an "Amended by 0269" line.
- `docs/modules/module-feature.plugins.adoc`, `module-kernel.plugin.adoc`, `module-feature.estate.adoc` and the plugin guide.

## Risks

- **japicmp**: `SseHub` is `@PluginApi`, and its new methods are additive. `Subscriber` is not annotated, but `SseHub` methods take it. If japicmp flags a break, `Contract.VERSION` is bumped.
- **Plugin authors** must start their estate query keys with the plugin id to be refreshed on `resync`. The guide says so.
