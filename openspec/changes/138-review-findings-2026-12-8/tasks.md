# Tasks

Three implementers work in parallel on disjoint files: **A** backend Classic and capabilities (groups 1), **B** backend
transfer, Kafka and jobs (group 2), **C** web (group 3). Group 1.1 lands the contract (`openapi.json`,
`schema.d.ts`) first; C starts from design.md and picks up the generated types once 1.1 is committed. Groups 4 to 6 are
the session's. Narrow checks only on this machine (one test class or one vitest file; no `./mvnw verify`, no full
vitest); CI runs the rest. `<pkg>` = `src/main/java/io/github/sudoitir/rahdar`, `<test>` = its test twin, `<web>` =
`web/src`. Commits: one per finding, `fix(scope): …` (`feat` for R4, R11), written as release notes; never naming
anything outside Rahdar.

## 1. Backend: Classic and capabilities (implementer A)

- [ ] 1.1 Contract first: `ActiveMqNode.storeGroup` and `ActiveMqConnectionDetail.nodes[].storeGroup`
  (`ClusterRequests`, `ClusterViews`), `TopologyEdgeKind.NETWORK`, `MessagesProblems.NOT_DEAD_LETTER`, the
  `broker-not-authorized` properties, partition page `unanswered`, transfer node `transferable`/`notTransferableReason`,
  feature entry `cause`; regenerate `web/openapi.json`, `web/src/kernel/api/schema.d.ts`, `docs/problems.json`.
  Check: `./mvnw -Dtest=ProblemCatalogueTest test` and `./mvnw -Dtest=OpenApiContractTest test` (or the class that
  writes `openapi.json`).
- [ ] 1.2 `pom.xml` `openbroker.version` 0.23.0 (a local `-SNAPSHOT` from `~/.m2` until the release; CI refuses a
  SNAPSHOT, so the PR merges after 0.23.0 is on Central). Check: `./mvnw -q -DskipTests compile`.
- [x] 1.3 R4 registration: `ActiveMqRegistrar.found` uses store groups (native id and pair per design.md), the topology
  label table, removes its all-nodes two-serving failure, and words the per-group failure; `ActiveMqPairKey` gains the
  `store@`/`node@` forms and reads `shared-store@` as a group. Check: `./mvnw -Dtest=ActiveMqRegistrarTest test` (a
  network, a pair, a network with a pair, a pair with two serving, a legacy `shared-store@` cluster).
- [x] 1.4 R4 options: `ActiveMqConnectionOptions.spec` puts `activemq.store_groups` from stored native ids. Check:
  `./mvnw -Dtest=ActiveMqConnectionOptionsTest test` (create it if absent).
- [x] 1.5 R4 topology: `ActiveMqTopologyGraph` draws a group per store group, `network` edges from
  `activemq.network-bridge`, the strip items of design.md. Check: `./mvnw -Dtest=ActiveMqTopologyGraphTest test`.
- [x] 1.6 R4 coverage: confirm `ActiveMqHealth`, `ActiveMqScrape`, the transfer node lists and browse/send/lifecycle pass
  the node scope and cover every broker; fix any that use the whole scope for a node action. Check:
  `./mvnw -Dtest=ActiveMqScrapeTest test` and `-Dtest=ActiveMqHealthTest`.
- [ ] 1.7 R3 discovery: `ClusterService.rediscover` (857–870) and `ProbeSession.node` (51–57) seed every stored
  endpoint of each node. Check: `./mvnw -Dtest=ProbeSessionTest test` (a Classic node keeps its OpenWire endpoint).
- [ ] 1.8 R3 capture: reproduce on the QA stack, find the extension `CaptureReconciler` (≈215–230) requires, then provide
  it for Classic or skip the system that lacks it (design.md). Check: `./mvnw -Dtest=CaptureReconcilerTest test`.
- [ ] 1.9 R1: `ResourceIds.of` refuses null with 400; `QueueCalls.queues` (105–111), `QueueLifecycleService.deletePlan`
  (294) and `boundQueuesMessage` read an address-less queue by its own id; views drop `destination=null`. Check:
  `./mvnw -Dtest=QueueLifecycleServiceTest test` and `-Dtest=ResourceLifecycleMcpToolsTest`.
- [ ] 1.10 R2: per-system attributes in `QueueCalls.createQueue`/`createAddress` and
  `ResourceLifecycleMcpTools.createRequest`/`destinationRequest`; `McpResources.newId` accepts the kind's class; dry run
  through `operations().preview`. Check: `./mvnw -Dtest=QueueCallsTest test` (create it if absent) and
  `-Dtest=ResourceLifecycleMcpToolsTest`.
- [ ] 1.11 R5: `DeadLetterDestinations.resourceClass()`, `ActiveMqDeadLetterDestinations` returns `SUBSCRIPTION`,
  `DlqService.view` ids and fills rows by class. Check: `./mvnw -Dtest=ActiveMqDeadLetterDestinationsTest test` and
  `-Dtest=DlqServiceTest`.
- [ ] 1.12 R7: `MessagesMcpActionTools` `send_message` accepts a destination via `MessageService.sendById`;
  `produce_record`'s refusal text. Check: `./mvnw -Dtest=MessagesMcpActionToolsTest test`.
- [ ] 1.13 R8: `MessageService.requireAllowed`/`addressOf` check `message:send` on an address-less target, 403 not
  NotFound. Check: `./mvnw -Dtest=MessageServiceTest test`.
- [ ] 1.14 R9: one helper derives the write-evidence capabilities; `FeatureFactsReader.live` applies it for
  `SystemRegistration` systems, `CapabilityAssessments` keeps using it. Check: `./mvnw -Dtest=FeatureFactsReaderTest test`.
- [ ] 1.15 R13: `BrokerCommands.preview` asks the driver; `QueueLifecycleService.setPaused` checks verbs;
  `LifecycleKind.feature()` per verb. Check: `./mvnw -Dtest=BrokerCommandsTest test`.
- [ ] 1.16 R15: `MessageService` RETRY refuses a non-dead-letter subscription with `not-dead-letter-subscription` before
  any broker call. Check: `./mvnw -Dtest=MessageServiceTest test`.
- [ ] 1.17 R22: `KafkaRegistrar.finding` sets `applicable=false` for `UNAVAILABLE` with cause `MODE`; the feature entry
  exposes `cause`. Check: `./mvnw -Dtest=KafkaRegistrarTest test`.
- [x] 1.18 Write `docs/adr/0275-an-activemq-classic-cluster-may-be-a-network-of-brokers.md` (design.md, "ADR").

## 2. Backend: transfer, Kafka and jobs (implementer B)

- [ ] 2.1 R19: reproduce Classic → Artemis and Artemis (`ExpiryQueue`) → Classic (broker-a) on the QA stack; record each
  preview and execute request and response in the PR; fix the cause (suspects in design.md: `TransferService.preview`
  152–166, `ActiveMqTransferStaging`/`ActiveMqTransferAcceptance` node choice). Check:
  `./mvnw -Dtest=TransferServiceTest test` with a case per direction.
- [ ] 2.2 R21: `transferable`/`notTransferableReason` from the system in `TransferNodes`; `TransferService` (155–159)
  applies the same rule. Check: `./mvnw -Dtest=TransferServiceTest test` (Kafka target node accepted; Artemis node with
  no management refused).
- [ ] 2.3 R27: reproduce "Copy to topic…" from a Kafka group's row on the QA stack; record the request and the 400; fix
  the cause (suspect: missing primitive `override`, design.md); the `HttpMessageNotReadableException` handler logs the
  path and field and answers `invalid-request` naming the field. Check: `./mvnw -Dtest=TransferControllerTest test`
  (the dialog's exact body is accepted; a bad field is named).
- [ ] 2.4 R23: `BrokerProblemAdvice` copies `kafka.api`/`kafka.acl_operation`/`kafka.acl_resource` and the principal;
  `KafkaAcls.list` (65–86) lets `NOT_AUTHORIZED` through; `KafkaPartitionReads` builds `unanswered`. Check:
  `./mvnw -Dtest=KafkaPartitionReadsTest test` and `-Dtest=BrokerProblemAdviceTest`.
- [ ] 2.5 R24: `ClockOffsetService.refresh` (134) skips a node with no management URL. Check:
  `./mvnw -Dtest=ClockOffsetServiceTest test`.
- [ ] 2.6 R16: reproduce Artemis Retry on the QA stack (a message sent straight to the DLQ, and an expired one); record the
  request and response; confirm `notDoneReason` reaches the response with 0.23.0, and fix where it is dropped. Check:
  `./mvnw -Dtest=MessageServiceTest test` (a partial retry keeps its reason).
- [ ] 2.7 R18: reproduce the Artemis Move from a DLQ on the QA stack; record the request (the target id) and the
  response; confirm the cause is the address-built id (fixed by 3.8); fix any server-side part found. Check: the
  recorded request after 3.8 names the queue's own id.

## 3. Web (implementer C)

- [ ] 3.1 R4: the message-store `Select`, `sharesStoreWith`, `storeGroupsOf`, `topologyWords`, validation and
  `activeMqFieldsOf` (design.md). Check: `cd web && npx vitest run src/features/clusters/ActiveMqConnectionSettings.test.tsx`
  and `src/features/clusters/registration/RegisterClusterForm.test.tsx`.
- [ ] 3.2 R4: `network` edges render with their words; topology fixture. Check:
  `npx vitest run src/features/clusters/Topology.test.tsx` (or the topology test that reads `test/topologyGraphs.ts`).
- [x] 3.3 R2, R11: `CreateDestinationForm`, the two slot entries, `offerCreate` hidden on `UNAVAILABLE`, `createGateOf` by
  noun; `CreateSubscriptionForm` sends `autoCreateAddress`. Check: `npx vitest run
  src/features/resources/CreateDestinationForm.test.tsx` (new: Artemis, Classic, validation, no permission, unavailable,
  refusal, keyboard: focus on Name, Escape closes, focus returns to the button) and
  `src/features/resources/CreateSubscriptionForm.test.tsx`.
- [x] 3.4 R10: Destinations and Subscriptions wording with links. Check: `npx vitest run
  src/features/resources/ResourceView.test.tsx`.
- [x] 3.5 R12 panels: `Overview.module.css` grid and stretch, `Panel` fill and header row. Check: `npx vitest run
  src/features/estate/Overview.test.tsx`, then the capture in 5.2.
- [x] 3.6 R12 filter bar: labelled wrappers, widths, one height, counts. Check: `npx vitest run
  src/features/estate/ClusterGrid.test.tsx` (the four labelled controls by role and name).
- [x] 3.7 R12 charts: compact ticks, caption, legend list, stretch, note slot; find and remove the floating card. Check:
  `npx vitest run src/kernel/metrics/axis.test.ts` and `src/features/estate/Trends.test.tsx`.
- [x] 3.8 R12 inline actions: `Disclosure` as an `InlineLink` button with the chevron. Check: `npx vitest run
  src/features/estate/Trends.test.tsx` (the toggles keep `aria-expanded`).
- [x] 3.9 R14, R17, R20, R18: `DestinationPicker` (`pick`, `onPick`, portal, chips rule, option layout, tooltip, empty
  states, motion), `destinationOf` fallback in `resources/api.ts`, `MessageActions` and `BulkActionPreview` send
  `row.id`, Move and Transfer dialogs `size="lg"` with the new copy. Check: `npx vitest run
  src/features/resources/DestinationPicker.test.tsx` and `src/features/messages/MessageMutations.test.tsx`.
- [x] 3.10 R15: retry gate from the dead-letter view, the reason copy, the selector item too. Check: `npx vitest run
  src/features/messages/MessageMutations.test.tsx` (disabled with reason on a queue, enabled on the DLQ, enabled while
  loading).
- [ ] 3.11 R22: the mode group in Supported features. Check: `npx vitest run
  src/features/clusters/SupportedFeatures.test.tsx`.
- [x] 3.12 R23: `KafkaAclNotice`, ACLs, Replication and Partitions permission states, "Not readable" cells. Check:
  `npx vitest run src/features/kafka/AclsView.test.tsx`, `src/features/kafka/ReplicationView.test.tsx`,
  `src/features/kafka/PartitionsView.test.tsx`.
- [x] 3.13 R25: `SendMessage` footer. Check: `npx vitest run src/features/messages/SendMessage.test.tsx` (button
  "Send message" by role; create the test if absent).
- [ ] 3.14 R26: the group toolbar row, helper line, selection bar. Check: `npx vitest run
  src/features/messages/MessagesView.test.tsx`, then the capture in 5.2.
- [ ] 3.15 R7: "Send message…" on a destination row where `messages.send` is offered. Check: `npx vitest run
  src/features/resources/ResourceActions.test.tsx` (or the row-menu test of destinations).
- [ ] 3.16 R21: `transfer/nodes.ts` uses `transferable`. Check: `npx vitest run src/features/transfer/TransferDialog.test.tsx`.
- [ ] 3.17 R13: Pause, Resume, Update and Reset hidden by the kind's verbs (`useKindVerbRefusal`). Check: `npx vitest run
  src/features/lifecycle/` test of the subscription actions (the nearest existing file).

## 4. Tests and regression checks (session)

- [ ] 4.1 R6: `npx vitest run src/features/messages/EstateSubscriptionsRoute.test.tsx` passes on the branch (fixed on main).
- [ ] 4.2 R28: `npx vitest run src/kernel/shell/ClusterViewNav.test.tsx` and `src/kernel/nav/registry.test.ts` pass with
  Resources above Messaging (fixed on main by 97fef3bb3).
- [ ] 4.3 R1 send: `./mvnw -Dtest=MessageServiceTest test` covers a Classic queue send (fixed on main by 2571fcccb).
- [ ] 4.4 `npx tsc -p web --noEmit` and `npx eslint` on the changed web files; `npm run format:check` on them;
  `npx vitest run src/designSystem.guard.test.ts` (no raw values in the new CSS).

## 5. QA sweep (session, on this machine)

- [ ] 5.1 `df -h / /tmp`, then `just qa-up` with an ActiveMQ Classic network (broker-a and broker-b, a duplex network
  connector), an Artemis cluster and a ZooKeeper-mode Kafka cluster with SASL and an account that has no cluster ACL.
- [ ] 5.2 Drive every path of design.md's states table in the composed app, and R1, R2, R5, R7, R8, R14–R21 and R27 end to
  end in the browser and through MCP. Capture each state in light and dark at 1280, 1440 and 1920; open and judge every
  capture; fix and recapture.
- [ ] 5.3 axe on each state in both schemes; check each page stays inside its box at 1280 and at 200% zoom.
- [ ] 5.4 Add the new screens and states to the sweep (Create destination steps, picker states, permission states, mode
  group).
- [ ] 5.5 `ui-designer` (Opus) reviews the captures and code and applies its improvements; then `ux-reviewer` reviews
  captures and flows; fix its findings and recapture. Stop the QA stack and remove its volumes.

## 6. Review and finish (session)

- [ ] 6.1 `reviewer` reviews the PR; fix every blocking finding, re-review the fix round.
- [ ] 6.2 PR body lists the flows run, the captures reviewed, the `ux-reviewer` findings with fixes, and the repro
  records of R16, R18, R19, R27. CI `ci-ok` green; no new Sonar bug or vulnerability.
- [ ] 6.3 Merge, archive the change, release (`gh workflow run release.yml -f ref=main`).
