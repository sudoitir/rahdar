# Design: The findings of the 2026.12.8 review are fixed

See proposal.md for why. The API contract and the UI contract come first, so the backend and the web can be built at
the same time from this file. Backend fixes, repros and decisions follow. Finding numbers (R1–R28) tie each part to
the review; `<pkg>` is `src/main/java/io/github/sudoitir/rahdar`, `<web>` is `web/src`.

## Context

- OpenBroker 0.23.0 groups Classic nodes by the option `activemq.store_groups` (`a1,a2;b1,b2`; a node in no group is
  its own), reports one `ClusterMember` per group, fails two serving nodes only inside a group, runs node-scoped work on
  the named node's group, lists `activemq.network-bridge` routes (class `LINK`, `RouteEndpoint.Remote` named by the
  remote `BrokerName`), recognises `ActiveMQ.DLQ` and `ActiveMQ.DLQ.*`, reports each Artemis id not retried, puts
  `kafka.api`, `kafka.acl_operation`, `kafka.acl_resource` on Kafka authorization refusals, leaves partition log dirs
  and reassignments unanswered with `kafka.log_dirs_permission` / `kafka.reassignment_permission`, and assesses
  KRaft-only capabilities on ZooKeeper as unavailable with `Cause.MODE`.
- `ActiveMqRegistrar.found` gives every node the native id and pair key `shared-store@<all openwire urls>` and refuses
  any two serving nodes; `SystemRegistration.checkedOf` already refuses two serving nodes per `DiscoveredNode.pair`.
  The native id is stored in `broker_node.native_node_id` (`BrokerNodeEntity.reported`).
- `ActiveMqTopologyGraph` draws one `pair:shared-store` group and no edges.
- `ResourceView` offers "New …" when a `destinations.create` slot entry exists; only Kafka and RabbitMQ contribute one.
  `useCreateDestination` (`resources/api.ts:203`) has no caller.
- `KafkaRegistrar.finding` passes `applicable = true` for every assessment; `FeatureFactsReader.fact` maps
  `applicable=false` to `NOT_APPLICABLE`.
- R6 is fixed on main (`RootLayout.tsx:278`, covered by `EstateSubscriptionsRoute.test.tsx:69`). R28 is fixed on main
  (`kernel/nav/groups.ts` lists Resources before Messaging since 97fef3bb3; `ClusterViewNav.test.tsx` asserts the
  order). Neither is in a release yet; both ship with this one.

## Goals / Non-Goals

**Goals:** every Rahdar finding of the review put right, each with a regression test; the UI parts designed here
built exactly as specified; repros recorded for R16, R18, R19 and R27 before their fix.

**Non-Goals:** discovering a Classic network from one seed (nodes stay declared); managing network connectors; a
schema change; changing the model of Classic queues as subscriptions and topics as destinations (the user kept it,
decision 2 of the plan); mobile layouts.

## API contract

### R4 — ActiveMQ Classic registration and connection

`ClusterRequests.ActiveMqNode` (register, check, connection update):

```
ActiveMqNode {
  name: string            // required, as today
  openwireUrl: string     // required, as today
  jolokiaUrl: string      // required, as today
  storeGroup?: string|null  // NEW. Nodes with the same non-blank value share one message store.
                            // Absent, null or blank: the node has its own store. A node name of the cluster (any name, up to 255 characters, no control characters).
}
```

- Validation (400 `invalid-request`, field errors as today): a `storeGroup` held by one node only is refused on that
  node: "nodes[i].storeGroup: No other node shares this store. Choose a node to share with, or give this node its own
  store." A value longer than 255 characters or with a control character is refused the same way.
- `ActiveMqConnectionDetail.nodes[]` gains `storeGroup: string|null`: for each group of two or more nodes, the name of
  its first node in declared order; `null` for a node with its own store.
- **Stored as the native id, no schema change.** A node of a group of two or more gets native id and pair key
  `store@<the group's openwire urls, lower-case, sorted, comma-joined>` (`ActiveMqPairKey.of("store", …)`); a node with
  its own store gets native id `node@<its openwire url>` and pair `null`. Reading back, nodes whose native id is equal
  and starts with `store@` **or** `shared-store@` form a group, so a cluster registered before this change stays one
  shared-store group (its behaviour today) until the operator edits its connection.
- `ActiveMqConnectionOptions.spec(clusterId, nodes)` puts `activemq.store_groups` built from those groups, with the
  `NodeSpec` ids it is given (`BrokerGateway.idOf(node id)`), only for groups of two or more nodes.
- The registration check (`ActiveMqRegistrar.found`) asks each node alone, as today, then: `VersionFound.topology` is
  the label below; `DiscoveredNode` gets the native id and pair above; the registrar's own all-nodes two-serving
  failure is removed (`SystemRegistration.checkedOf` refuses per pair). Its failure text, for the pair key, becomes:
  "Nodes a1 and a2 both serve, but they share one store, in which only one node holds the lock." Next: "Stop the node
  that should not serve. If they are independent brokers, give each its own store, then check again."

Topology label (`VersionFound.topology`, also used by the web summary, same words):

| Nodes | Groups of 2+ | Label |
| --- | --- | --- |
| 1 | 0 | "Single broker" |
| n ≥ 2, all one group | 1 | n = 2: "Shared-store pair"; n > 2: "Shared-store group of n nodes" |
| n ≥ 2, every node alone | 0 | "Network of n brokers" |
| mixed, g groups in all (a lone node is one group) | k ≥ 1 | "Network of g brokers, k with a shared-store standby" (k = 1: "one with a shared-store standby") |

### R4 — Topology graph

- One `TopologyGroup` per store group: id `store:<group label>` (label as `storeGroup` above, or the node name for a
  lone node), kind `PAIR`, label "Broker" (one node) or "Shared-store pair" / "Shared-store group" (more); tone and words
  per group as today ("1 of 2 nodes serving", "Two nodes serve one store", "No node serves").
- New `TopologyEdgeKind.NETWORK` (`"network"`). One edge per pair of groups linked by at least one bridge: `from` the
  serving node holding the bridge, `to` the serving node whose `NodeDescription.name` equals the bridge's remote broker
  name; `directed = false` when both ends report a bridge or the bridge is duplex, else `true`; `words` "Network
  connector <connector name>" plus ", duplex" when duplex; tone `OK`; `broken = false`; `count = null`. Bridges are read
  with one `ResourceQuery.of(ActiveMqKinds.NETWORK_BRIDGE)` for the whole cluster.
- Strip: "Nodes serving" counts per group (`OK` when every group has exactly one), "Nodes not reached" as today, and,
  when there are two or more groups, "Network links" (count of edges; tone `WARN` and reason "No network link: messages
  do not flow between these brokers." when zero).
- A bridge whose remote broker matches no node draws no edge; the node's facts gain "Network link to <name>: not a
  node of this cluster".

### R1 — Address-less queues

- `ResourceIds.of(kind, null)` throws `IllegalArgumentException("A <kind> needs a name.")` (mapped to 400), never an NPE.
- `QueueCalls.queues` (105–111) and `QueueLifecycleService.deletePlan` (294) and `boundQueuesMessage` read a queue
  whose kind has no parent destination by its own id; they never build a destination id from a null address.
- The subscription list and detail views omit `destination` (null) and never write `destination=null` in a summary
  (`detail` in MCP `list_resources` reads "consumers=0", without a destination part).

### R2 — Create per system

`QueueCalls.createQueue` (44–67), `createAddress` (137–143) and `ResourceLifecycleMcpTools.createRequest` /
`destinationRequest` (≈154) build the driver attributes from `c.system()`, as `BrokerMessages` does:

| System | Create destination | Create subscription |
| --- | --- | --- |
| Artemis | `artemis.routing_types` from `attributes.routingTypes` (required) | `openbroker.destination`, `artemis.routing_type`, `artemis.auto_create_address`, filter, max consumers (as today) |
| Classic | `openbroker.durable=true` only; `attributes` other than `durable` refused 400 "ActiveMQ Classic takes no <key> for a topic." | a queue: no attributes; a durable topic subscription: `openbroker.destination` (the topic) and filter. `config.destination` is optional when the system has no destination-class parent for the kind |
| others | unchanged | unchanged |

MCP `create_subscription` no longer requires a destination-class `config.destination` on Classic (`McpResources.newId`
accepts the kind's own class). A dry run answers what the apply would (no `WOULD_APPLY` for a request the driver would
refuse): it calls `operations().preview`.

### R7, R8 — Send and address-less targets

- MCP `send_message` accepts a `DESTINATION`-class id as well as a subscription and routes through
  `MessageService.sendById`. `produce_record` on a non-Kafka cluster refuses with "produce_record is for Kafka topics;
  use send_message to send to this <kind label>."
- `MessageService.requireAllowed` / `addressOf` (≈1590–1609): a target with no address requires `message:send` on the
  target subscription itself, as `send` does; a missing grant is 403 `permission-denied` naming the subscription, never
  `NotFound` (which MCP maps to "No such cluster").

### R9 — Write evidence for declared-node systems

`FeatureFactsReader.live` (60–75), for a `SystemRegistration` system: after `probeFindings`, lay
`WriteEvidence.managementWrite(clusterId)` over `management.write` (evidence wins over `UNKNOWN`, never over an
`UNAVAILABLE` the probe established), and derive `messages.move`, `messages.copy`, `messages.delete`,
`messages.purge`, `subscriptions.manage`, `destinations.manage` and `connections.close` from it exactly as
`CapabilityAssessments` (127) does for Artemis. One shared helper, used by both paths.

### R13 — Lifecycle verbs per kind

`BrokerCommands.preview` (285–299) calls `operations().preview` for the target; an `UNIMPLEMENTED` from the driver is
409 `unsupported-on-kind`. `QueueLifecycleService.setPaused` checks the kind's verbs first. `LifecycleKind.feature()`
gates pause, resume, update and reset on the kind having the verb, so the UI (`useKindVerbRefusal`) hides them on
Classic and Supported features lists them with the reason the kind gives.

### R15 — Retry only on a dead-letter subscription

- `MessageService` RETRY (≈1251) refuses, before any broker call, a subscription that is not in the cluster's
  dead-letter view (`DlqService`, including Classic's queue after R5): new `MessagesProblems.NOT_DEAD_LETTER`
  (slug `retry-not-dead-letter`, 409, title "Not a dead-letter subscription", detail "<name> is not a
  dead-letter subscription, so it holds no dead-lettered messages to retry.").

### R5 — Dead-letter resource class

`DeadLetterDestinations` gains `default ResourceClass resourceClass() { return ResourceClass.DESTINATION; }`;
`ActiveMqDeadLetterDestinations` returns `SUBSCRIPTION`. `DlqService.view` ids each name with the extension's class:
for `SUBSCRIPTION`, the row's `id`/`kind` are `activemq.queue/<name>`, its `subscriptions` hold that queue (node,
depth from the queue snapshot), and `depth` is its backlog. The shared `ActiveMQ.DLQ` is listed when the broker holds it.

### R21 — Transfer target nodes

Transfer node views (`TransferNodes`, the target-node list the dialog reads) decide eligibility per system (the node
DTO's `manageable`, see *As built*). Eligibility comes from the system: a system whose messages move over the data
plane without management (Kafka) is transferable on every reachable node; the others need a live manageable endpoint
(today's rule and text). `TransferService` (155–159) applies the same rule; `TRANSFER_NODE_UNMANAGED` stays for the
systems that need management.

*As built:* no new fields. The node DTO's existing `manageable` is true for Kafka (data plane, no management), so the
dialog selects on it. Target clusters are filtered by the `transfers.queues` feature: a cluster that cannot take a
queue transfer is not offered, and Kafka is not offered as a queue-transfer target (a queue to Kafka relay would need a
transactional producer and its own acceptance: out of scope).

### R23 — Kafka authorization refusals

- *As built:* `KafkaProblemAdvice` answers an ACL read the account may not make with the problem
  `kafka-acl-refused` (403, "Kafka refused this account"), handled before the generic broker problem advice, so the
  web tells it from any other refusal. `KafkaAcls.list` lets the refusal through instead of special-casing "no
  authorizer".
- *As built:* a Kafka partition row carries `logDirsUnavailable` (the reason the broker's log directories could not
  be described; absent when all answered). There is no `unanswered[]` field. Size and lag stay null (never 0), and
  the web reads the reason from the rows.

### R22 — Mode-caused features are not applicable

`KafkaRegistrar.finding` passes `applicable = !(status == UNAVAILABLE && cause == MODE)`. The feature entry view
(`ClusterFeatureViews`) exposes `cause: "version"|"mode"|"configuration"|null` on each entry (add it if absent; confirm
while implementing), so the web groups mode-caused rows. Navigation already hides not-applicable features.

### R24 — Clock offsets

`ClockOffsetService.refresh` (134) skips a node whose `managementUrl()` is null (Kafka nodes) before the map lookup;
such a node has no clock offset, shown as unknown, never 0.

### R27 — Copy to topic

Reproduce first (tasks). Suspect: Jackson 3 refuses a missing primitive (`FAIL_ON_NULL_FOR_PRIMITIVES` is on by
default in Jackson 3) when `LogCopyDialog.tsx:451` sends `{planHash, acknowledged}` without `override` to an endpoint
bound to `TransferExecuteRequest(String, boolean, List, String)`. Fix at the cause: the request record takes
`Boolean override` (null = false) and `List acknowledged` null = empty, and the dialog sends every field. The
`HttpMessageNotReadableException` handler logs at WARN the path and the field Jackson names (never the body) and
answers `invalid-request` with `detail` "Field <name>: <reason>".

### Contract summary (breaking)

`TopologyEdgeKind` + `network`; `ActiveMqNode.storeGroup`; `ActiveMqConnectionDetail.nodes[].storeGroup`;
`retry-not-dead-letter`; `broker-not-authorized` properties; the `kafka-acl-refused` problem; partition rows
`logDirsUnavailable`; feature entry `cause`. Regenerate `web/openapi.json`,
`web/src/kernel/api/schema.d.ts` and `docs/problems.json`. `Contract.VERSION` changes only if japicmp flags a plugin
API (none expected: no `@PluginApi` type changes; `DeadLetterDestinations` is platform-internal — confirm).

## UI contract

Desktop only (1920, 1440, 1280 px at 100%, and 200% zoom). Every part below uses the page parts (`Page`,
`PageHeader`, `Section`, `Toolbar`, `EmptyState`, `ErrorState`, `LoadingState`, `Notice`, `ConfirmDialog`,
`DialogActions`, `notify`), semantic tokens only (`--as-*`, theme spacing keys, `ICON`), logical properties, and the
three motion durations. Copy is final: the implementer does not reword it.

### R4 — The message-store field (registration and connection edit)

Where: `features/clusters/ActiveMqConnectionFields.tsx`, inside each node's `Fieldset`, after the Jolokia URL, shown
only when the form holds two or more nodes.

- Control: Mantine `Select` (not searchable, `allowDeselect={false}`), label `Node {i} message store`, description
  "Independent brokers each keep their own store. A standby shares its primary's store.", full field width like the
  URLs above it.
- Options, in this order: `{ value: '', label: 'Its own store' }`, then one per other node that has a name, in
  declared order: `{ value: <name>, label: 'Shared with <name>' }`. Default `''`.
- Form state: `ActiveMqNodeRow.sharesStoreWith: string` (`''` = own store). `activemqConnection.ts` gains
  `storeGroupsOf(values)`: union of "shares with" links into groups; each group of two or more is sent as
  `storeGroup = <name of its first node in declared order>` on each of its nodes; a lone node sends no `storeGroup`.
  `activeMqFieldsOf(stored)`: in each stored group, the first node gets `sharesStoreWith = <second node>`, every other
  node `sharesStoreWith = <first node>`.
- Validation, in `nodeProblems`, re-checked on every edit of any node's name or store (`useRevalidatePairs`-style,
  so a fixed cause clears the message): a `sharesStoreWith` that names no current node →
  `nodes.{i}.sharesStoreWith`: "<name> is no longer in this list. Choose another node, or Its own store." Removing a
  node clears every `sharesStoreWith` that named it to `''` (and so no message appears for that case).
- Summary, directly under the last node fieldset and above "Add a node": `Text size="sm"` in `--as-text-dimmed`,
  `aria-live="polite"`, the topology label of the API table computed from the form (`topologyWords(values)`, the same
  words), shown when there are two or more nodes; for example "Network of 2 brokers".
- Server field errors `nodes[i].storeGroup` map to `nodes.{i}.sharesStoreWith` (`activeMqFieldPath`).
- The check preview needs no new part: its version line shows the backend label ("Network of 2 brokers"), and a
  per-group two-serving failure shows in the existing failure block with the API's words.

### R4 — Topology

No new web part. `features/clusters` topology renders `network` edges like the other kinds (its `words` on the edge
label and in the edge's accessible name). Add a fixture to `test/topologyGraphs.ts` (two groups, one duplex edge) and
assert the edge's accessible name in the topology test.

### R2, R11 — Create destination (Artemis and Classic)

New `features/resources/CreateDestinationForm.tsx`, contributed to `destinations.create` from
`features/resources/feature.ts` twice: `{ id: 'resources.destination.create.routed', feature: FEATURE.systemArtemis,
Component: (p) => <CreateDestinationForm {...p} routing /> }` and `{ id: 'resources.destination.create.topic', feature:
FEATURE.systemActivemq, Component: (p) => <CreateDestinationForm {...p} routing={false} /> }`.

The entry point is the existing toolbar button of `ResourceView` ("New destination" on Artemis, "New topic" on
Classic, from the kind label). Gating there:
- hidden when `destinations.manage` is `UNAVAILABLE` (`useClusterFeature`); `offerCreate` also requires it;
- disabled, with the reason through `PermissionGate`, when the user lacks `destination:create`: "Creating a
  <noun> needs the destination:create permission." (`createGateOf` takes the noun);
- enabled while grants or the feature are loading or `UNKNOWN`.

Step 1, the form: `ConfirmDialog`, `size="md"`, `align` default (top offset: it is a form), title "Create a
destination" (Artemis) or "Create a topic" (Classic, from the kind label: "Create a <singular>"), `confirmLabel`
"Preview the destination" / "Preview the topic", `pending` while the dry run runs.
- Name: `TextInput` label "Name", `data-autofocus`, description Artemis "The address clients send to, such as
  orders.created." Classic "The topic clients publish to, such as orders.created." Validate on blur: empty →
  "Enter the name of the destination." / "…of the topic."; contains whitespace → "A name has no spaces."
- Routing types (Artemis only): `Checkbox.Group` label "Routing types", default `['ANYCAST']`, two `Checkbox`es with
  descriptions: "Anycast" — "Each message goes to one queue: point to point."; "Multicast" — "Each message goes to
  every queue bound to it: publish and subscribe." None checked on submit → "Choose at least one routing type."
- Classic fact (not an input): `Text size="xs"` dimmed: "Classic creates the topic durable."
- Footnote: `Text size="xs"` dimmed: "Nothing is created yet: the next step shows what the broker would do."
- Submit: `useCreateDestination` with `dryRun: true`, body `{ name, attributes: routing ? { routingTypes: types.join(',') }
  : {} }`; a server field error lands on its field (`serverFieldErrors`) and focus moves to the first invalid field.

Step 2, the review: a second `ConfirmDialog` (tone default), title "Create destination <name>" / "Create topic
<name>", `consequence` = the preview's `NodeOutcomeSummary` and the line "Nothing has been created yet.",
`confirmLabel` "Create the destination" / "Create the topic", `dismissLabel` "Back" (returns to step 1 with the values
kept). Apply: the same request without `dryRun`; `result` shows `NodeOutcomeSummary` of the outcome; `notify` with
`{ verb: 'Create', past: 'Created', progressive: 'Creating' }` and subject `destination "<name>"` / `topic "<name>"`; a
partial outcome uses `notify.partial`; a refusal shows `ErrorState variant="inline"` in the dialog.

Also: `CreateSubscriptionForm.tsx:99` sends `autoCreateAddress` (the key the server reads), not
`autoCreateDestination`.

### R10 — Classic Destinations wording

`ResourceView` description when `kindLabel` is set (one destination kind): "<Plural> on this cluster, read live from
its broker." (one node) or "…from its <n> brokers." (n nodes), then a second sentence when the cluster has subscription
kinds: "<Subscription kind plurals joined with 'and'> are listed under <Subscriptions link>." The link is an
`InlineLink` to the cluster's Subscriptions view. Example: "Topics on this cluster, read live from its 2 brokers.
Queues and Durable subscriptions are listed under Subscriptions." The Subscriptions page gets the reverse sentence when
its cluster has one destination kind with a label: "<Destination plural> are listed under <Destinations link>." Both
come from `cluster.data.kinds`, never a system id.

### R12 — Dashboard alignment

**Panels on one grid** (`features/estate/Overview.module.css`):
- `.bottom`: `align-items: stretch`. Columns by the frame (container queries): below 45rem one column; 45–70rem two
  columns with the last panel (Recent changes) spanning both; 70rem and wider three equal columns, no span. Remove the
  110rem and 60rem rules.
- Every Dashboard panel's card fills its cell: `Panel` passes a class to `Section` (`variant="card"`) that sets
  `block-size: 100%; display: flex; flex-direction: column`; the panel body grows (`flex: 1 1 auto`) and a panel's footer
  part (notes, disclosures) sits at the end with `margin-block-start: auto`.
- `Panel.module.css` `.controls`: `display: flex; align-items: center; gap: var(--mantine-spacing-xs); min-block-size:
  1.75rem`. Every panel header is one row of this height whether it has a link or not; the "?" is `ActionIcon size="sm"`
  and the link is `InlineLink` at `--mantine-font-size-sm`, both vertically centred.

**Filter bar** (`ClusterGrid.tsx`, `features/estate/Clusters.module.css`):
- `.filters` and `.filterGroup`: `align-items: flex-end`, gap `--mantine-spacing-sm`.
- System and Environment: `NativeSelect size="xs"` with `w="12rem"` each.
- Health and View: each `SegmentedControl size="xs"` inside `Input.Wrapper size="xs" label="Health"` / `label="View"`,
  so all four controls have a visible label on the same line (remove `aria-label`; the wrapper's label names the
  group with `aria-labelledby`).
- One control height: `.segmented { min-block-size: var(--as-control-h-xs); align-items: center }` on the segmented
  root, matching the selects' `--as-control-h-xs`.
- Counts on one scale: the panel's `bound` reads "3 of 3 clusters"; each system group header's count reads
  "1 cluster, 1 needs attention" in `.groupCount` (`--mantine-font-size-xs`, `--as-text-dimmed`, tabular figures,
  `align-items: baseline` with the group title).

**Over time** (`Trends.tsx`, `Trends.module.css`, `kernel/metrics/axis.ts`):
- `.charts`: `align-items: stretch`; both panels fill the row's height (as above).
- Y ticks carry no unit and no "≈": `yAxisProps({ tickFormat: 'compact' })` returns `tickFormatter` =
  `Intl.NumberFormat(undefined, { notation: 'compact', maximumFractionDigits: 1 }).format`, `width: 48`,
  `tickCount: 5`, `domain: [0, 'auto']`, `padding: { top: 12 }` (the top tick never meets the plot's edge or the
  0 baseline). Tooltip values and the window table keep the full format (`rate`, "≈ " for an estimate).
- The unit moves to an axis caption above the plot at the inline start: `Text size="xs"` dimmed, "Messages per second"
  (Throughput) and "Messages" or "Messages, estimated" (Backlog, when the metric's accuracy is `ESTIMATE`).
- The legend leaves the plot: drop `withLegend`; render `<ul className={classes.legend}>` directly under the plot:
  `display: flex; flex-wrap: wrap; gap: var(--mantine-spacing-xs) var(--mantine-spacing-md); font-size:
  var(--mantine-font-size-xs)`; each item a 1rem × 0.125rem swatch in the series colour (`border-block-start:
  0.125rem solid|dashed <colour>`, dashed for "previous") and its label. It is a list, read as "Legend".
- The note slot stays inside its card: in `ChartPanel` (`bare` too) the note renders in `.note` = `display: flex;
  flex-direction: column; gap: var(--mantine-spacing-xs); min-inline-size: 0; margin-block-start: auto;
  padding-block-start: var(--mantine-spacing-sm); border-block-start: var(--as-border-w) solid var(--as-border)`.
  Nothing in the note may create its own card; find and remove the element that floats as "a stray card" in the
  capture (tasks).

**One inline-action style** (`Disclosure.tsx`): the toggle is an `UnstyledButton` with `InlineLink`'s `.link` class
(text colour, `--as-border-strong` underline, `currentColor` underline on hover and focus), `--mantine-font-size-xs`,
with a leading `IconChevronRight` (`ICON.sm`, `aria-hidden`) rotated 90° when open (`transition: transform
var(--as-duration-fast) var(--as-ease-out)`, no transition under reduced motion). "Which clusters were left out", "Show
this window as a table" and the panel links then read alike. The dotted `.explain` words stay: they open a reason (a
definition), not an action.

### R14, R17, R20 — The destination picker in dialogs

`features/resources/DestinationPicker.tsx` (and its CSS module):

- New prop `pick: 'destination' | 'subscription'` (default `'destination'`, today's behaviour for request-reply). Move
  (`MessageActions`, `BulkActionPreview`) and transfer targets (`TransferDialog`) use `'subscription'`: one option per
  subscription, valued by its own name, labelled by its own name, and `onPick(row | null)` reports the row so the caller
  sends `row.id`; a name typed by hand sends `roleIds.subscription(name)`.
- Label of a row: `destinationOf(q)` falls back to the subscription's own name when it has no destination
  (`resources/api.ts:31`), so no option is ever nameless.
- Dropdown in a portal: `withinPortal` (Mantine's default popover layer, above the modal; no custom z-index),
  `position="bottom-start"`, `width="target"` with `min-inline-size: 24rem`, flip and shift on; the options scroll
  inside `max-block-size: 18rem`. The dialog never scrolls or clips because of the dropdown.
- Routing-type chips: a header row inside the dropdown, above the options, separated by a hairline
  (`border-block-end: var(--as-border-w) solid var(--as-border)`), sticky at the top of the dropdown. Shown **only when at
  least one loaded row has a routing type** (data, not system). Visible label "Routing type" (`Text size="xs"`, id used
  by the group's `aria-labelledby`), chips "anycast" and "multicast", `size="xs" variant="outline"`.
- Option layout, a two-line grid `grid-template-columns: minmax(0, 1fr) auto`:
  - line 1: the name (`--mantine-font-size-sm`, one line, `text-overflow: ellipsis`), and at the end the backlog figure
    (`backlogPhrase(backlog, 'msg')`, xs, tabular);
  - line 2, xs dimmed, one line with ellipsis: the parts that apply, comma-separated: the destination when it differs
    from the name, the routing type, "on <p> of <t> nodes";
  - a Mantine `Tooltip` with the full name opens on hover after 500 ms when the name is cut (`openDelay={500}`,
    `withinPortal`); the option's `aria-label` carries the full name and every part, so a keyboard and screen-reader
    user has it without the tooltip.
- Empty and loading states, as `Combobox.Empty` text, `--mantine-font-size-sm`, with the next step:
  - loading: `LoadingState variant="inline" label="Loading subscriptions"` and "Loading subscriptions…";
  - read failed: "Could not read this cluster's subscriptions: <message>. You can still type a name.";
  - none on the cluster: "This cluster has no subscription yet.";
  - all hidden by permission: "None of the <n> subscriptions here lets you send: sending needs message:send on the
    target.";
  - nothing matches the text: "No subscription matches “<text>”. Type the full name to use it anyway.";
  - nothing matches the routing type: "No subscription with routing type <type> matches." and a `Button variant="subtle"
    size="compact-xs"` "Clear the routing type".
- Dialog sizing: the Move dialog (`MessageActions`, `BulkActionPreview`) and the Transfer dialog are `size="lg"`. The
  consequence text wraps; the field label and its helper are always visible above and below the input.
- Copy in the Move dialog: consequence "Moves the <n> selected messages from <subscription> to the subscription you
  pick, on <node>, the node they were read from." Field label "Target subscription", description "The messages arrive
  on <node>."
- Motion: the dropdown fades in `--as-duration-fast` with `--as-ease-out`, no scale (it opens tens of times a day).
- Keyboard: focus stays in the input; Arrow keys move the active option; Enter picks; Tab moves from the input to the
  chips when shown, and keeps the dropdown open while focus is inside it; the first Escape closes the dropdown, the
  second the dialog.

### R15 — Retry gating

`features/messages/gates.ts`: `useActionGate(clusterId, 'retry', kindId, subscriptionId)` adds a check after the
permission and feature: the subscription is a dead-letter subscription when it appears in the cluster's dead-letter
view (`useDeadLetters(clusterId)` from the messages feature: a destination row whose id or whose subscriptions'
ids equal it). Not one → `{ kind: 'blocked', reason: 'Retry returns dead-lettered messages to where they came from.
<name> is not a dead-letter subscription, so it holds none to retry.' }`. While the view loads, Retry is offered
(unknown is not unavailable). The button stays visible and disabled; the reason is reachable by keyboard through
`PermissionGate` as for the other actions. The same gate applies to the "By selector…" menu item.

### R22 — Supported features, mode

`features/clusters/SupportedFeatures.tsx`: `NOT_APPLICABLE` entries whose `cause` is `mode` render in their own
group after the navigation groups: `<section aria-label>` with `h3` "Not in <mode words> mode" (from `modeWords`:
"Not in ZooKeeper mode"), an intro line `Text size="sm"` dimmed: "This cluster runs in ZooKeeper mode. These features
exist only on KRaft clusters, so they are not offered here.", then the rows (`FeatureRow`, state word "Not in this
mode", reason from the server: "Only on KRaft clusters: …"). Other `NOT_APPLICABLE` entries stay in the existing
"elsewhere" group. The filter "Unavailable only" does not show mode rows (they are not gaps an operator can close).

### R23 — Kafka permission state

New `features/kafka/KafkaAclNotice.tsx`: `Notice tone="info"`, props `what` (sentence fragment), `needs` (such as
"Describe on the cluster resource"), `aclOperation`, `aclResource`, `principal?`, `clusterId`.
- Title: "Kafka does not let this account <what>". Body: "The account Rahdar signs in with needs <needs>." Then a
  `Disclosure` "Show the command that grants it" opening a `Code block` with copy button:
  `kafka-acls.sh --bootstrap-server <host:port> --add --allow-principal <principal or User:<account>> --operation
  <Operation> --<resource>` (`--cluster` for CLUSTER), and the line "If your brokers map principals differently, use
  that principal." Action: `InlineLink` "Connection settings" to the cluster's connection settings ("or use an account
  that has it").
- **ACLs** (`AclsView`): a `kafka-acl-refused` read renders the page header, the toolbar disabled with the reason
  "Kafka does not let this account list ACLs", and `KafkaAclNotice what="list ACLs"` in place of the table. The create
  button stays visible and disabled with the same reason.
- **Replication** (`ReplicationView`): rows render as usual; a read the account may not make puts
  `KafkaAclNotice what="list partition moves in progress"` above the table, and the moves column shows "Not readable"
  (dimmed, never empty or 0).
- **Partitions** (`PartitionsView`): partitions listed; partition rows with `logDirsUnavailable` put
  `KafkaAclNotice what="describe log directories, so replica sizes and lag are not shown"` above the table; Size and Lag
  cells read "Not readable" (dimmed).
- Any other failure still renders `ErrorState` as today.

### R25 — Send dialog footer

`features/messages/SendMessage.tsx` (191–198): replace the `Group` with `DialogActions`: `Button variant="default"`
"Cancel", then `Button type="submit"` "Send message" with `leftSection={<IconSend size={ICON.md} aria-hidden />}`,
`loading={send.isPending}`; both at the default size (not `xs`). The footer is the dialog's last row, aligned to the
inline end, as in every other dialog.

### R26 — A consumer group's action row

`features/messages/MessagesView.tsx` (≈927–950) and `MessageActions.tsx` (142):
- The browse toolbar's `end` is one row: `Group gap="sm" wrap="nowrap" align="center"` holding Follow, Export and the
  selection slot actions ("Copy to topic…"); every control is `--as-control-h-xs` tall. Follow is `Switch size="md"`
  (24 px target) with label "Follow", in a wrapper `display: flex; align-items: center; block-size:
  var(--as-control-h-xs)`.
- The helper note (`browsePosition`, such as "The group stands on each partition separately. Focus one partition to
  see its offset.") moves out of the toolbar to a line directly under it, aligned with the toolbar's start edge,
  `Text size="xs"` dimmed, `min-block-size` of one xs line so it never shifts the table when it changes.
- The selection bar (`MessageActions` `Toolbar`) sits under the helper line on the same start edge; "1 selected" and
  "Clear" are centred on the bar's control height.

### R7 — Send on a Classic topic

The destination row menu offers "Send message…" wherever `messages.send` is offered for the row's kind (it already
does for Kafka topics); the dialog sends to the destination id. Gated by `message:send` with the disabled reason.

### R21 — Transfer target nodes

`features/transfer/nodes.ts`: a node is selectable when the node DTO's `manageable` is true (true for Kafka);
otherwise disabled with its reason. Target clusters are those with the `transfers.queues` feature. A target that has none selectable shows the reasons, never an invalid red field before the
operator touched it.

### States every changed screen must render (for the sweep)

| Screen | States |
| --- | --- |
| Register Classic (form) | one node; two nodes own stores (network); a pair; a network with a pair; stale "shares with"; two-serving failure |
| Destinations, Artemis and Classic | create allowed; create without permission (disabled with reason); feature unavailable (no button); dialog step 1, validation, step 2, result, refusal |
| Move dialog | loading, options with and without routing types, empty, filtered-empty, permission-hidden, long names cut with tooltip |
| Transfer dialog | Classic target, Artemis target, Kafka target nodes |
| Messages toolbar | retry allowed on a DLQ, retry disabled with reason on a queue; group toolbar with helper and selection |
| Supported features, Kafka ZooKeeper | mode group |
| ACLs, Replication, Partitions | permission state |
| Dashboard | 1280, 1440, 1920; charts with estimate; left-out and table disclosures open |
| Send dialog | idle, sending |

## Backend fixes that need a reproduction first

Each is a task "reproduce on the QA stack, record the request and response, then fix the cause". The suspects:

- **R16 Artemis retry.** With 0.23.0 an id the broker declined is in `notDone` with a reason. Reproduce Retry on an
  Artemis DLQ message that was sent straight to the DLQ (no `_AMQ_ORIG_ADDRESS`) and on one that expired there; confirm
  `MessageService` passes `notDoneReason` through and the UI announces it with `notify.partial`/`failed`
  (`announceResult`). Fix whatever drops it.
- **R18 Artemis move.** Suspect: `MessageActions.tsx:122` and `BulkActionPreview.tsx:53` send
  `roleIds.subscription(<picked address name>)`; on Artemis a DLQ's queue and address names usually differ, so the
  target id names no queue. The picker change (`pick="subscription"`, `row.id`) is the fix if the repro confirms.
- **R19 Classic ↔ Artemis transfer.** Suspects: `TransferService.preview` (152–166) building a target id from a null
  destination for a Classic queue; `ActiveMqTransferStaging`/`ActiveMqTransferAcceptance` using the first live node
  instead of the chosen node (now wrong on a network). Reproduce Classic → Artemis and Artemis (ExpiryQueue) → Classic
  (broker-a), record each preview and execute.
- **R27 Copy to topic.** See the API contract; reproduce from the Subscriptions row menu of a Kafka group, record the
  request (path, headers, body) and the 400, confirm which dialog opened (`LogCopyDialog` or `TransferDialog`).
- **R3 capture reconcile.** `CaptureReconciler` (≈215–230) calls an extension Classic does not provide and gets
  `ConflictException` through `SystemExtensions.require`. `system/activemq/ActiveMqTaps.java` exists and
  `ActiveMqCaptureRealBrokerTest` exercises Classic capture, so capture is meant to work: find which extension is
  required, then either provide it for Classic or check with `extensions.forCluster` and skip the system that lacks it
  (with one INFO line, once per cluster), whichever the test shows is the intent.

## Decisions

1. **Store groups live in the node's native id.** It already holds the pair key, `SystemRegistration` already refuses
   two serving nodes per pair, and a cluster registered before this change keeps its one-group behaviour. *Rejected:* a
   `store_group` column on `broker_node` (a schema change, an expand/contract cycle, for a value the native id already
   carries).
2. **"Its own store" by default.** It matches the driver's default and the most common topology; a pair is one choice
   away. *Rejected:* a cluster-level "topology" radio (pair / network): it cannot express a network that includes a pair.
3. **The store control is a per-node select naming another node.** Operators think "b2 is a1's standby", not in group
   labels. *Rejected:* a free-text group label per node (a typo silently splits a pair).
4. **Network links reuse the topology edge with a new kind `network`.** `federation` would misname it in the API.
5. **Retry gating reads the dead-letter view on the client.** The messages feature owns that view; adding a flag to
   `SubscriptionView` would make `feature/resources` depend on `feature/messages`. The server check is the enforcement.
6. **The picker picks subscriptions by id for moves and transfers.** Building an id from an address name is the R18
   defect; the row already has its id.
7. **A missing Kafka ACL is an info notice, not an error.** It is a known limitation of the account with an exact
   remedy, and the rest of the page still works; `ErrorState` would present it as an outage.
8. **The dashboard's unit moves to an axis caption.** A unit on every tick wrapped at 56 px and repeated "≈" five times;
   Grafana and Datadog put the unit once on the axis.

## Risks / Trade-offs

- A Classic cluster registered as one "shared-store" group that is in fact a network keeps failing two-serving until
  its connection is edited; the release note says so ("Edit the connection and give each broker its own store").
- Reading bridges adds one Jolokia search and read per serving node per topology read; the topology is read on demand.
- `retry-not-dead-letter` refuses a retry the driver would also refuse; the earlier refusal saves a broker call
  and gives the UI's words.

## Migration

- Classic clusters registered as a pair: nothing. Clusters that are a network: edit the connection, set each broker's
  message store to "Its own store", save.
- API clients: handle `TopologyEdge.kind = network`, the new problem type and the new properties.

## ADR

`docs/adr/0275-an-activemq-classic-cluster-may-be-a-network-of-brokers.md` (Nygard): context (Classic as one broker or
pair, ADR-0261; the review); decision (a network registers as one cluster, store groups per node kept in the native id,
links drawn from bridges, work per broker); consequences (no schema change, API additions, migration of a network
registered as a pair); alternatives (decisions 1 to 4). Number 0275 is the next free one; renumber on a collision
(`00-workflow.md`).

## Deviations from the first design

What was built differs from the text above in these places; the code is the authority.

- The refusal of a retry on a non-dead-letter subscription is the problem `retry-not-dead-letter` (409), not
  `not-dead-letter-subscription`.
- Transfer node eligibility uses the node DTO's existing `manageable` (true for Kafka); there are no
  `transferable`/`notTransferableReason` fields. Target clusters are filtered by the `transfers.queues` feature: a
  cluster that cannot take a queue transfer is not offered. Kafka as a queue-transfer target is not offered: a queue to
  Kafka relay would need a transactional producer and its own acceptance, so it is out of scope.
- Kafka partition rows carry `logDirsUnavailable`; there is no `unanswered[]` field. An ACL refusal is the problem
  `kafka-acl-refused` (403), handled first by `KafkaProblemAdvice`, not extra properties on `broker-not-authorized`.
- The network bridge kind is `activemq.network-bridge`, with ids `<connector>/<remote>`.
- The store-group label accepts any node name (up to 255 characters, no control characters), not only letters, digits,
  `.`, `-` and `_`.
- R6 and R28 shipped from `main` and this branch; no work of this change was needed beyond regression checks.
- The empty commit `641013034` carries the `BREAKING CHANGE:` marker of the API break (a subscription's destination
  may be absent; `TopologyEdgeKind` gains `NETWORK`).
