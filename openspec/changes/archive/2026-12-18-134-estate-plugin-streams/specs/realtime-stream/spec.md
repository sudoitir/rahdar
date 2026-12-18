## ADDED Requirements

### Requirement: Estate pages get plugin events from every visible cluster

Rahdar SHALL serve one event stream per estate view, `GET /api/v1/estate/stream?topics=<csv>`, carrying only topics that active plugins declare. It SHALL deliver a frame of such a topic from every cluster, deciding frame by frame, against that frame's cluster, what the caller may see, exactly as the cluster stream does. It SHALL NOT carry Rahdar's own topics.

#### Scenario: Frames from two clusters on one stream
- **WHEN** a user who may read clusters A and B opens the estate stream for `acme-notes`, and the plugin publishes that topic on A and then on B
- **THEN** both frames arrive on the one stream, each naming its cluster

#### Scenario: A cluster the caller cannot see stays silent
- **WHEN** the plugin publishes `acme-notes` on cluster C, which the user may not see
- **THEN** no frame from C reaches the user's estate stream

#### Scenario: A resource the caller may not read is filtered
- **WHEN** a frame names queues of cluster A and the user may read only some of them
- **THEN** the frame the user gets names only the queues they may read, or none arrives when they may read none

#### Scenario: A grant revoked mid-stream
- **WHEN** the user's access to cluster B is removed while their estate stream is open
- **THEN** the next frame from B is not sent to them, and frames from A still are

#### Scenario: Rahdar's own topics are not carried
- **WHEN** a client asks the estate stream for `topology,health`
- **THEN** the request is refused as `stream-topics-unknown`, and when it asks for `topology,acme-notes` only `acme-notes` is carried

### Requirement: The estate stream is bounded and does not replay

The estate stream SHALL NOT replay: a client presenting a last event id SHALL get `resync`. A draining replica SHALL answer 503. A user SHALL hold at most five estate streams, the oldest closed with `evicted`.

#### Scenario: A reconnect resyncs
- **WHEN** a client reconnects to the estate stream presenting a last event id
- **THEN** it receives `resync` and no replayed frame

#### Scenario: A draining replica
- **WHEN** a replica that is shutting down receives an estate stream request
- **THEN** it answers 503, and the client connects to another replica

#### Scenario: A sixth stream
- **WHEN** a user opens a sixth estate stream
- **THEN** their oldest estate stream is closed with `evicted`
