## Context

OpenBroker's ActiveMQ Classic driver (0.19.0) manages a declared shared-store group through Jolokia (management) and
OpenWire (messages). Rahdar runs Artemis on per-node queue paths and Kafka and RabbitMQ "read as one". The queue
path already reaches drivers neutrally (`BrokerMessages`, `BrokerRelay`), but it assumes a message position is a
`long`, and only Artemis implements `TransferStaging` and `TransferAcceptance`. Registration has three forms.
No broker address is checked before Rahdar connects to it.

## Goals / Non-Goals

**Goals:** the acceptance of issue 103 (see proposal). **Non-goals:** network of brokers, `activemq.xml` editing,
Classic security changes, a redesign of the destination and message screens, the demo.

## Decisions

### D1. Classic runs on the per-node queue path with declared nodes
Classic registers through a `ClusterRegistrar` (`system/activemq/ActiveMqRegistrar`) that stores each declared node
with its OpenWire and Jolokia URLs. Rejected: "read as one" like RabbitMQ, which supports only by-id send and purge
(`ClusterKinds.readAsOne`), so move, copy, delete, dead letters and transfer would each need a second path.
A Jolokia URL is required on every node: the live broker is found by asking each node.

### D2. A message position is an opaque string (ADR-0261)
`messageId` becomes `String` through `platform/broker` (`BrowsedMessages`, `BrokerMessages`, `BulkResult`,
`RelayedMessages`, `RelayLink`, `TransferStaging`), `feature/messages` (requests, controller, service, MCP),
`feature/transfer` (views, `TransferLedger`) and the web. Artemis and RabbitMQ ids keep their decimal text. The
`sql` and `rr` modules, which hold Artemis numbers, parse at their own edge.
Database: `feature/transfer/changes/0002-copied-message-ref.sql` adds nullable `transfer_copied.message_ref text`.
The code writes both columns (the number when the id is numeric) and reads `message_ref`, falling back to the
number. A later release contracts `message_id`. No backfill is needed: a row without `message_ref` is read
through the fallback.

### D3. HA from each node, neutrally
`ActiveMqScrape` describes every node with `Scope.node` and passes the pair key (`Membership.group` plus the
cluster) to `NodeStateRecorder`, which already maps `Serving.ACTIVE` and the `SERVING` condition. `HaStateEvaluator`
groups the pair like an Artemis one, so two live raises the existing critical split-brain state and alert.
Topology is `ActiveMqTopologyGraph` returning the neutral `TopologyGraphView`; no web layout code is added.

### D4. One registration flow, one preview
The endpoint stays `POST /api/v1/clusters?dryRun=true|false`. Artemis keeps its seed path behind it (moving it onto a
registrar is risk with no visible gain). `ConnectionCheck` gains `features: FeatureEntryView[]`, computed by
`ClusterFeatureService.preview(system, assessments, nodes)` running the pure `FeatureLedger.evaluate` over the
dry run's facts. Nothing is stored by a dry run. The web replaces three forms with
`features/clusters/registration/RegisterClusterForm` plus one endpoints section per system
(`endpoints/{Artemis,Kafka,RabbitMq,ActiveMq}Endpoints.tsx`, chosen in `systems.ts`) and `FeaturePreview`.

### D5. Endpoint policy (ADR-0262)
`platform/broker/EndpointPolicy` checks a URL or host:port: it resolves the host and refuses when any address is
link-local (169.254.0.0/16, fe80::/10, IPv4-mapped included) or unspecified (0.0.0.0, ::), unless an allowed range
covers it, and refuses any address in a denied range or a host matching a denied pattern. Settings
(installation-wide, `BrokerSettings`): `broker.endpoints.deny-cidrs`, `broker.endpoints.allow-cidrs`,
`broker.endpoints.deny-hosts` (glob, such as `*.internal`). It is enforced at registration (check, register, edit
check, edit), on the Artemis seed and derived management URLs, on addresses a broker advertises
(`NodeStateRecorder.adopt`), and in `BrokerGateway` before every connect and verify. The refusal is the problem
`endpoint-refused` (422) with `field` and `rule`. Rejected: `DestinationPolicy.requirePublic`, which refuses
private ranges where most brokers live. Limit: the driver resolves again itself, so a rebinding name narrows the
window rather than closing it.

### D6. Alerts
`platform/clusters/NodeLoads` keeps the latest node load (the numeric node measures) on the node's own row, in two nullable `broker_node` columns, so every replica reads the same figures whichever one scraped and whichever one holds the evaluation lock. A node that stops answering keeps its last load, flagged as not answering. `feature/alerting/NodeLoadCondition`
measures `used / limit` for `openbroker.node.memory`, `openbroker.node.store` and `activemq.node.temp_store`,
subject `node:<id>`. `SystemRules` becomes a per-system map; `BuiltinAlertRules` seeds for Classic: Split-brain
(critical), Node down, and Store, Memory and Temp store near limit (warning at 0.8 for 5 minutes). A condition may
return subjects it cannot judge this tick (`Evaluation.unknown`, each with a reason): the evaluator keeps their state, so
a full node that stops answering keeps firing and a node that reports no limit is unknown with the reason, not absent.

### D7. Transfer
`ActiveMqTransferStaging` stages through the driver by the broker's own move-matching, with the selector bounded by
`JMSTimestamp <= t0`, because a Classic browse stops at `maxBrowsePageSize` and a selection must never depend on how far
a browse reaches; the call is repeated until one moves nothing, because Classic examines only the messages it can page into memory and the pages the moved matches freed are then examined again (`TransferStaging.movesWholeSelection` tells the run the move cannot be bounded by count, so it does not pace it). What the source still holds is `TransferStaging.remainingSelected`: exact when the broker counts the selector, exact 0 when the queue is empty, and otherwise unknown; a broker that fails to answer is a failure, never an unknown. An unknown remainder is kept on the run (`transfer_run.not_transferred_unknown`, a reason with the remedy), ends it partial and shows as "Unknown" in the console, never 0. Moves by id stay in batches of 200. The staging
queue's depth is exact (`QueueSize`). `ActiveMqTransferAcceptance` answers for a Classic target from the store and
memory load, and estimates a Classic source's bytes as the mean size of a sample of its first messages times its exact
depth, which the preview says is an estimate (`size-estimate`). A Classic to Artemis run uses the existing runner and
per-message result.

## API contract

- `POST /api/v1/clusters?dryRun=true` with
  `{"system":"activemq","name":"…","nodes":[{"name":"a","openwireUrl":"ssl://h:61617","jolokiaUrl":"https://h:8161/api/jolokia"}],"credentials":{"username":"…","password":"…"},"tlsBundle":null,"watchIntervalSeconds":10}`
  returns `ConnectionCheck` with `nodes[].serving` (`ACTIVE|STANDBY|UNKNOWN`) and `features[]` (`FeatureEntryView`).
  Two serving nodes: `failure.code = "two-serving"`, and registering refuses with problem `two-serving-nodes` (409).
- `PATCH /api/v1/clusters/{id}/connection` takes the matching `ActiveMqConnectionUpdate` (an empty password keeps the
  stored one).
- Any endpoint refused: problem `endpoint-refused` (422), properties `field` (such as `nodes[0].jolokiaUrl`) and
  `rule` (`link-local|unspecified|denied-range|denied-host|unparseable|unresolvable`).
- Message ids: every `messageId` and `ids[]` in the message, bulk and transfer APIs and MCP tools is a string.
- Permissions: unchanged (`clusters:write` registers; message verbs keep theirs).

## Risks / Trade-offs

- Slice D2 touches about fifty call sites. It runs first and stays behaviour-neutral, so the rest builds on it.
- Classic's `moveMatchingMessagesTo` takes no maximum, so staging moves by id in bounded batches.
- A JMS message id is stable through a move on one broker; the relay's origin id is kept as a header.
