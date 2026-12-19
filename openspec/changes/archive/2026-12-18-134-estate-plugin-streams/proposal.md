## Why

A plugin can add a page outside any cluster, an estate page, but that page gets no live events. The cluster stream needs a cluster id, and the console opens it only inside a cluster. A plugin whose work spans clusters, such as one that reads on one cluster and sends on another, has to poll or open one stream per cluster.

A plugin's estate entry is also always listed under Plugins (ADR-0235 item 3). That is the wrong place for a page about messaging, which belongs beside Subscriptions.

## What changes

- **Estate event stream**: `GET /api/v1/estate/stream?topics=<csv>`, one stream per estate view.
  - It carries only topics that active plugins declare, from every cluster the caller may see.
  - Each frame is checked against its own cluster, as the cluster stream does.
  - It carries none of Rahdar's own topics and has no replay: a client that reconnects gets `resync`.
  - A user may hold at most five; a sixth closes the oldest.
  - A draining replica answers 503.
  - A new problem type, `stream-topics-unknown`.
  - A new gauge, `rahdar.sse.subscribers`, tagged `level`.
- **SDK**: `definePlugin` takes `estateStreamTopics`, handlers of the existing `TopicHandler` type. The console mounts one estate stream per tab, outside any cluster, and the freshness indicator reports it.
- **Estate entries under Messaging**: a plugin's estate entry naming Messaging is listed there. Any other heading is still listed under Plugins, and the entry is still gated by a global permission.
- **Docs**:
  - ADR 0269 amends ADR-0235 item 3.
  - The plugin template's estate page uses the stream.
  - The plugin guide and module pages are updated.

## Impact

- Additive for plugins: two optional fields, and no existing SDK export changes. `Contract.VERSION` stays at 21 unless japicmp flags a break.
- No database change.
- HTTP API: one new endpoint and one new problem type.
- Specs: `realtime-stream`, `plugin-runtime` and `operator-ui`.
