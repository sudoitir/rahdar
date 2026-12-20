# Proposal: The findings of the 2026.12.8 review are fixed

## Why

A review of Rahdar 2026.12.8 against an ActiveMQ Classic network of two brokers, an Artemis cluster and a
ZooKeeper-mode Kafka cluster signed in with an account that has no cluster ACL reported 28 findings. The serious ones
make Classic hard to use at all: a network of brokers cannot be registered, an address-less queue crashes delete and
list, nothing can be created on Classic, the dead-letter queue is missing from Dead letters, move and transfer
pickers are empty, and topology discovery fails every ten seconds. On Kafka, a missing cluster ACL turns three pages
into red errors, and a ZooKeeper cluster lists KRaft features as "Not available". The rest are rough edges an operator
meets daily: a dashboard whose panels do not line up, a destination picker clipped inside its dialog, a send dialog
whose button does not read as one, and wording that hides where Classic queues are.

## What Changes

**ActiveMQ Classic**
- A Classic **network of brokers registers as one cluster** (R4). Each node has a **message store**: its own
  (default) or shared with another node. Nodes that share a store are a shared-store group (at most one serves);
  groups are brokers of the network. The check, the topology (one group per broker, network links between them),
  health, scrape, browse, send and lifecycle work on every broker. ADR-0275.
- An address-less queue is read by its own name everywhere: delete, list, detail, MCP (R1).
- Create works on Classic and Artemis: attributes per system in the REST and MCP create paths (R2), and a **Create
  destination** dialog on the Destinations page for Artemis (name, routing types) and Classic (topic name, durable)
  (R11).
- Topology discovery seeds every endpoint of each stored node (R3); capture reconcile on Classic stops failing (R3).
- The Classic dead-letter queue is listed in Dead letters as the queue it is, with its depth (R5).
- Send works on a Classic topic, in the UI and through MCP's `send_message` (R7); an address-less move target is
  checked against `message:send` on the target subscription instead of failing "No such cluster" (R8).
- Successful writes are evidence: management write, move, copy, delete, purge and close become available after one
  succeeds (R9). Pause, resume, update and reset are not offered on Classic, and their dry run refuses (R13).
- Retry is disabled, with its reason, on a subscription that is not a dead-letter subscription, and the server refuses
  it early with the same reason (R15).

**Transfers and messages**
- Move and transfer targets are the picked subscription's own id (R18, R14); a row with no destination is labelled
  by its own name (R20); Classic ↔ Artemis transfers are reproduced and fixed (R19); Kafka nodes can be chosen as a
  transfer target (R21); "Copy to topic" is reproduced and fixed, and an unreadable request body is logged with the
  field (R27); Artemis retry is reproduced and reports every unretried message (R16).
- The destination picker inside dialogs is redesigned: in a portal, routing-type chips only where rows have routing
  types, one-line names with an ellipsis and a tooltip, an empty state that says why (R14, R17, R20).
- The send dialog ends with the standard footer and a "Send message" primary button (R25); a Kafka group's action row
  is one aligned toolbar (R26).

**Kafka**
- A missing Kafka ACL renders a permission state that names the ACL, not an error card, on ACLs, Replication and
  Partitions; partitions stay listed with replica logs marked unanswered (R23).
- On a ZooKeeper cluster, KRaft-only features are not applicable, grouped in Supported features under the mode with
  the reason "Only on KRaft clusters" (R22).
- The clock-offset job skips a node with no management URL (R24).

**Dashboard and wording**
- Home dashboard alignment: equal-height panels on one grid, one filter-bar height and label line, chart ticks
  without units, a legend outside the plot, the note slot inside its card, one inline-action style (R12).
- Classic Destinations says where queues are and links to Subscriptions (R10).

**Already fixed on main, released with this change:** R6 (`ActionHostProvider` in `RootLayout`), R28 (Resources above
Messaging, commit 97fef3bb3) and the send half of R1 (2571fcccb). They get a regression check, not new code.

**BREAKING** (HTTP API): `TopologyEdge.kind` gains `network`; `ActiveMqNode` gains `storeGroup`; the retry of a
non-dead-letter subscription answers the new problem `not-dead-letter-subscription`; `broker-not-authorized` gains
the properties `refusedCall`, `aclOperation` and `aclResource`; the partition page gains `unanswered`; transfer node
views gain `transferable`. No database schema change: store groups are kept in the existing node native id.

Builds on OpenBroker 0.23.0 (`activemq.store_groups`, the `activemq.network-bridge` kind, Classic dead-letter names,
Artemis by-id outcomes, Kafka refusal metadata `kafka.api` / `kafka.acl_operation` / `kafka.acl_resource`, the
unanswered partition attributes, and `Cause.MODE` for KRaft-only capabilities on ZooKeeper).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `system-activemq`: a network of brokers is a managed system; store groups; network links; Classic create; DLQ.
- `cluster-registration`: the message-store field, the topology label, two serving nodes refused per group.
- `cluster-topology`: one group per broker, network links, discovery seeded with every endpoint.
- `cross-node-resource-views`: Create destination for Artemis and Classic; Classic Destinations wording.
- `queue-lifecycle`: address-less queues; create attributes per system; lifecycle verbs per kind.
- `message-operations`: send to a topic, address-less targets, retry gating, picked ids, the picker, send footer,
  group toolbar, Artemis retry outcome.
- `dlq-management`: a dead-letter destination carries its resource class.
- `message-transfer`: Classic ↔ Artemis, Kafka target nodes, copy-to-topic body, labels of address-less rows.
- `system-kafka`: the ACL permission state on ACLs, Replication and Partitions.
- `broker-capabilities`: write evidence for declared-node systems; mode-caused features not applicable.
- `mcp-server`: `send_message` on destinations, Classic create, address-less move.
- `estate-view`: the dashboard alignment.
- `broker-connectivity`: clock offsets skip nodes with no management URL.
- `message-capture`: capture reconcile on Classic.

## Impact

- Backend: `system/activemq` (registrar, connection options, topology graph, dead letters, health, scrape),
  `platform/clusters` (`ClusterService.rediscover`, `ProbeSession`, `SystemRegistration`, `FeatureFactsReader`,
  `TopologyGraphView`, `BrokerCommands`, `ClusterRequests`, `ClusterViews`), `platform/broker`
  (`BrokerProblemAdvice`, `ClockOffsetService`, `DeadLetterDestinations`), `feature/resources` (`QueueCalls`,
  `QueueLifecycleService`, `ResourceIds`, `LifecycleKind`, MCP tools), `feature/messages` (`MessageService`,
  `DlqService`, `MessagesMcpActionTools`, `MessagesProblems`), `feature/transfer`, `system/kafka`
  (`KafkaRegistrar`, `KafkaAcls`, `KafkaPartitionReads`), `feature/capture` (`CaptureReconciler`).
- Web: `features/clusters` (ActiveMQ fields, SupportedFeatures), `features/resources` (CreateDestinationForm,
  DestinationPicker, ResourceView, CreateSubscriptionForm, api), `features/messages` (MessageActions, BulkActionPreview,
  SendMessage, MessagesView, gates), `features/transfer`, `features/kafka` (KafkaAclNotice, ReplicationView, AclsView,
  PartitionsView), `features/estate` (Overview, ClusterGrid, Trends, Panel, Disclosure), `kernel/metrics/axis.ts`,
  regenerated `schema.d.ts` and `openapi.json`.
- `pom.xml`: `openbroker.version` 0.23.0. Docs: ADR-0275, `docs/problems.json`.
- ADRs relied on: ADR-0261 (ActiveMQ Classic module), ADR-0258 (feature ledger), ADR-0186 (held confirmation),
  ADR-0260 (problem types), ADR-0268 (topology), ADR-0078 (audit), ADR-0254 (no schema change here).
