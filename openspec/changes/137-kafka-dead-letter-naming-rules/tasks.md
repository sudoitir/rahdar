# Tasks

Two implementers work in parallel on disjoint files: **backend** (groups 1 to 5, Java, SQL, docs, and the generated
`web/openapi.json` and `web/src/kernel/api/schema.d.ts`) and **web** (groups 6 to 10, everything else under
`web/`). Group 1 lands the API contract first; the web groups start from design.md's contract and pick up the
generated types once group 1 is committed. Group 11 is the session's integration pass. Narrow checks only on this
machine (no `./mvnw verify`, no full vitest); CI runs the rest. Paths below are relative to the repo root;
`<pkg>` is `src/main/java/io/github/sudoitir/rahdar`, `<test>` is `src/test/java/io/github/sudoitir/rahdar`.

## 1. Backend: the contract, naming rules and exclusions (implementer: backend)

Files: `<pkg>/feature/messages/{DeadLetterConventions,DeadLetterExclusions,DeadLetterMappings,MessagesProblems}.java`,
`<pkg>/feature/messages/internal/persistence/{DeadLetterRuleEntity,DeadLetterRuleRepository,DeadLetterExclusionEntity,DeadLetterExclusionRepository}.java`,
`<pkg>/feature/messages/web/{DeadLetterController,MessageViews}.java`, `<pkg>/feature/transfer/web/LogTransferViews.java`
(the enum only), `<pkg>/platform/scrape/DestinationNames.java`,
`src/main/resources/db/changelog/feature/messages/changes/{0002-dead-letter-rule,0003-dead-letter-exclusion}.sql`,
`docs/problems.json`, `web/openapi.json`, `web/src/kernel/api/schema.d.ts`, and their tests.

- [x] 1.1 Add changesets `0002-dead-letter-rule.sql` and `0003-dead-letter-exclusion.sql` exactly as in design.md
  (Persistence), each with comments and `--rollback DROP TABLE`; verify `./mvnw -Dtest=ChangesetLintTest test`
  passes.
- [x] 1.2 Add the JPA entities and repositories for both tables (Lombok, `ddl-auto=validate` compatible); verify by
  the module test in 1.9 booting.
- [x] 1.3 Add `DestinationNames.ofCluster(UUID)` (every name of the cluster, one query) and
  `DestinationNames.status(UUID)` (destinations `readAt` and `failure` from `discovery_status`); verify with a new
  case in `<test>/platform/scrape/DestinationNamesTest` (or the nearest existing test of that class).
- [x] 1.4 Add `DeadLetterConventions`: the twelve built-ins (keys, patterns, conventions, order), the grammar and its
  exact messages, compilation to a quoted, case-insensitive pattern, per-cluster overrides and custom rules from the
  repository, `matches(clusterId, names)` (first enabled rule wins, `__` skipped, origin by exact then single
  case-insensitive name), `nameOrigin(clusterId, topicId)` for re-drive (null when mapped, excluded, unmatched or the
  origin topic does not exist), and `list`, `add`, `switchRule`, `remove`, `preview` with the permission checks,
  the 50-rule cap, duplicates, `DEAD_LETTER_RULE_SET` audit (begin before store, succeed/fail after), and
  `unavailable-on-system` on a cluster without `DeadLetterTopics`. Verify with a new
  `<test>/feature/messages/DeadLetterConventionsTest`: every built-in on a positive and a negative name, case, the
  `{group}` split (`error.orders.v2.billing` → `orders.v2`), `__` skipped, first-rule-wins, a disabled built-in,
  a custom rule, an origin that does not exist, a case-insensitive origin, every grammar message, `(.*)+{origin}`
  refused, 121 characters refused, a duplicate of a built-in (409), the 51st rule (409), and a compile-time check that
  a 10 000-character candidate matches in under 50 ms.
- [x] 1.5 Add `DeadLetterExclusions`: `list` (readable topics), `exclude` (idempotent, `requireResource` with
  `dead-letter:manage`, id and kind checks with `unknown-topic` / `not-a-log` on field `topic`, `409
  dead-letter-topic-mapped` for a mapped topic, `DEAD_LETTER_EXCLUDE` audit), `include` (404 when absent,
  `DEAD_LETTER_INCLUDE` audit), `excluded(clusterId)` for the view and the probe. Verify with a new
  `<test>/feature/messages/DeadLetterExclusionsTest` (audit rows, idempotence, 403, 404, 409).
- [x] 1.6 Change `DeadLetterMappings`: remove `PATTERNS`, `suggestions()` and `suggest()`; origins may be empty
  (null reads as empty); `put` deletes an exclusion of the topic in the same transaction and audits
  `DEAD_LETTER_INCLUDE` with `reason: "mapped"`; update the class comment (ADR-0273). Verify with
  `<test>/feature/messages/DeadLetterMappingsTest` (empty origins stored; exclusion lifted and audited).
- [x] 1.7 In `MessagesProblems` add `INVALID_DEAD_LETTER_RULE` (`invalid-dead-letter-rule`, 400 and 409) and
  `DEAD_LETTER_TOPIC_MAPPED` (`dead-letter-topic-mapped`, 409) with the titles and descriptions in design.md; raise
  them through the existing field-carrying exception (`DeadLetterMappingException` takes a type, field and detail).
  Verify `./mvnw -Dtest=ProblemCatalogueTest test` and commit the regenerated `docs/problems.json`.
- [x] 1.8 In `MessageViews` add `DeadLetterNaming`, `DeadLetterRule`, `DeadLetterRuleRequest`,
  `DeadLetterRuleSwitch`, `DeadLetterRulePreview`, `DeadLetterRuleMatch`, `DeadLetterExclusion`,
  `DeadLetterExclusionRequest`; extend `DeadLetterDestination` (`source` allowable values, `evidence`, `rule`,
  `nameOrigin`) and `DeadLetterView` (`naming`); drop `@NotEmpty` from `DeadLetterMappingRequest.origins`;
  remove `DeadLetterSuggestion`. Add `NAME` to `LogTransferViews.Resolution`. In `DeadLetterController` remove
  `/mappings/suggestions` and add the rule and exclusion endpoints of design.md (`201` on `POST /rules`, `204` on
  both deletes, `topic` as a query parameter on `DELETE /exclusions`). Verify
  `<test>/feature/messages/web/DeadLetterControllerTest` and `DeadLetterMappingEndpointsTest` updated, plus a new
  `DeadLetterRuleEndpointsTest` (403 without manage, 400 field `pattern`, 409 built-in delete, 404 unknown rule,
  preview hides an unreadable topic, every response checked by the API contract extension).
- [x] 1.9 Regenerate the contract: `./mvnw -Dtest=OpenApiSnapshotTest test` (updates `web/openapi.json`), then
  `(cd web && npm run gen:api)`; verify `git diff --stat web/openapi.json web/src/kernel/api/schema.d.ts` shows the
  new schemas and no `DeadLetterSuggestion`, and `./mvnw -Dtest=MessagesModuleTest test` passes. Commit this group
  before the web groups pick up the types.

## 2. Backend: the merged view (implementer: backend)

Files: `<pkg>/feature/messages/DlqService.java`, `<test>/feature/messages/DlqServiceTest.java`.

- [x] 2.1 In `DlqService.view`, on a cluster with `DeadLetterTopics`: read declared topics, mappings, exclusions,
  rule matches over `DestinationNames.ofCluster` (partitioned kinds only) and `dead_letter_probe` results; build one
  row per topic with the precedence mapping > exclusion > broker > rule; fill `evidence`, `rule`, `nameOrigin`,
  header `origins` (as canonical ids of the dead-letter topic's kind); compute `settingsAvailable` and `naming` as
  design.md says; keep the readable-destination filter; leave Artemis behaviour unchanged with `naming = null`.
  Verify `DlqServiceTest` with new cases: the three sources merged, a mapping winning over a rule and over a
  declaration, a declaration winning over a rule, an exclusion hiding a broker row and a rule row, an unreadable
  rule match left out, names never listed (`topicNamesListed` false with the failure), nothing ever read
  (`settingsAvailable` false), header evidence and origins from a probe row, and `naming` null on Artemis.

## 3. Backend: the header probe (implementer: backend)

Files: `src/main/resources/db/changelog/feature/messages/changes/0004-dead-letter-probe.sql`,
`<pkg>/feature/messages/{DeadLetterProbe,DeadLetterProbes,MessagesJobs}.java` (the store may be JDBC like
`DeadLetterCache`), `<pkg>/feature/messages/package-info.java` (add `kernel.jobs` to `allowedDependencies`),
`<test>/feature/messages/DeadLetterProbeTest.java`.

- [x] 3.1 Add changeset `0004-dead-letter-probe.sql` as in design.md (storage parameters in the same changeset);
  verify `./mvnw -Dtest=ChangesetLintTest test`.
- [x] 3.2 Add the probe store (read results per cluster for the view, upsert one topic, delete rows not in a given set)
  and expose a read method `DlqService` uses; verify through `DeadLetterProbeTest` and `DlqServiceTest`.
- [x] 3.3 Add `DeadLetterProbe` exactly as design.md (Header check): due selection, 10 topics per cluster per run,
  bounds first, at most 3 partitions with records, 5 newest records each through `BrokerMessages.browseLog`, origin
  through the cluster's `DeadLetterOrigins`, the topic-name check on every value, at most 5 origins, sticky
  `confirmed`, failures logged at debug without the header value, stale rows deleted. Register it as
  `ScheduledJob.fixedDelay("messages.dead-letter-probe", MessagesModule id, Scope.INSTALLATION, () -> 1 min, …)` in a
  `MessagesJobs` configuration like `feature/bulk/BulkJobs`. Verify `DeadLetterProbeTest` (mocked
  `LogBounds`, `BrokerMessages`, `DeadLetterOrigins`): confirmed by `kafka_dlt-original-topic`; no header keeps name
  evidence; 40 topics x 12 partitions read at most 10 topics, 3 partitions, 5 records; unchanged ends read no record;
  a confirmed topic probed 2 h ago is skipped; a value `orders; DROP TABLE x` and a 300-character value are dropped;
  excluded and mapped topics are never read; a failure keeps the row; a topic that stopped matching is deleted.
- [x] 3.4 Verify `./mvnw -Dtest=MessagesModuleTest test` and `./mvnw -Dtest=ModularityTest,BoundaryRulesTest test`
  pass with the new dependency.

## 4. Backend: re-drive from the topic's name (implementer: backend)

Files: `<pkg>/feature/transfer/{LogTransferService,LogCopyRunner}.java`,
`<pkg>/feature/transfer/mcp/TransferMcpTools.java` (description text only),
`<test>/feature/transfer/{LogTransferPreviewTest,LogCopyRunnerTest}.java`.

- [x] 4.1 `LogTransferService`: when `mappingOf` is empty, ask `DeadLetterConventions.nameOrigin`; add
  `nameOrigin` (and the rule's pattern for the warning) to `LogPlan`; key targets by (topic, resolution) and set
  `Resolution.NAME` for records resolved from the name; add the WARN `name-resolved-records` with design.md's text;
  update the `no-origin` text. `LogCopyRunner.targetOf` falls back to `plan.nameOrigin()` after the mapping
  origin. Verify `LogTransferPreviewTest` (NAME group and warning; mapping with two origins does not use the name; a
  name whose origin is missing leaves records unresolved; execute without acknowledging is refused) and
  `LogCopyRunnerTest` (`targetOf` order: header, mapping, name).
- [x] 4.2 Confirm the plan's JSON mapper ignores unknown properties, so an old replica can read a new plan (design.md,
  Risks); if it does not, annotate the new fields `@JsonInclude(NON_NULL)`. Mention `NAME` in the transfer MCP
  preview tool's description. Verify `./mvnw -Dtest=McpToolSchemaBudgetTest test` passes unchanged.

## 5. Backend: decision records (implementer: backend)

Files: `docs/adr/0273-kafka-dead-letter-topics-are-matched-by-naming-rules-and-confirmed-by-headers.md`,
`docs/adr/0242-a-dead-letter-topic-is-declared-by-the-broker-or-mapped-by-an-operator.md` (status line and a note on
its first alternative only), `docs/adr/README.md`.

- [x] 5.1 Write ADR-0273 (Nygard, `docs/adr/000-template.md`), amending ADR-0242: three sources, the built-ins and
  grammar, the bounded header check, exclusions and precedence, re-drive by name only when acknowledged; alternatives:
  names as suggestions only (operators saw an empty list), operator regex (ReDoS), searching every topic for headers
  (unbounded reads), storing matches (stale on rule change). Change ADR-0242's status to "accepted, amended by
  ADR-0273" and mark its "Guess the dead-letter topics from their names" alternative as superseded by ADR-0273, without
  editing its Decision. Add the row to `docs/adr/README.md`. If ADR-0273 is taken when this merges, renumber. Verify
  `./mvnw -Dtest=DocumentationTest test`.

## 6. Web: data and words (implementer: web)

Files: `web/src/features/messages/{api.ts,kafkaDeadLetterWords.ts,kafkaDeadLetterColumns.tsx,kafkaDeadLetterColumns.test.tsx}`.

- [x] 6.1 `api.ts`: export the new schema types; remove `useDeadLetterSuggestions` and `DeadLetterSuggestion`; add
  `useDeadLetterRules`, `useAddDeadLetterRule`, `useSwitchDeadLetterRule`, `useRemoveDeadLetterRule`,
  `useDeadLetterRulePreview(pattern, enabled)`, `useDeadLetterExclusions(enabled)`, `useExcludeDeadLetter`,
  `useIncludeDeadLetter`; keys under `['clusters', id, 'dead-letters', …]`, every mutation invalidating
  `['clusters', id, 'dead-letters']`. Verify `(cd web && npx tsc -p tsconfig.app.json --noEmit)`.
- [x] 6.2 `kafkaDeadLetterWords.ts`: `sourceWords` (the four badges) and `originWords` (the five cases in
  design.md). `kafkaDeadLetterColumns.tsx`: the `source` badge from `sourceWords`, the new `rule` column
  (identifier, low, "None"), unchanged others. Verify `npx vitest run src/features/messages/kafkaDeadLetterColumns.test.tsx`
  with cases for each badge and each origin wording.

## 7. Web: the Dead letters screen (implementer: web)

Files: `web/src/features/messages/{DeadLettersKafka.tsx,ExcludedTopics.tsx,feature.ts,DeadLettersView.kafka.test.tsx}`.

- [x] 7.1 `feature.ts`: give the dead-letters route a `validateSearch` that accepts `source` in
  `all|broker|operator|rule` (anything else reads as `all`). `DeadLettersKafka.tsx`: layout of design.md (Page
  without fill, grid `height={{ maxRows: 12 }}`), the header copy, the Named by `SegmentedControl` in
  `toolbar.start` bound to `source` (navigate `to: '.'`, scroll kept), filtered-empty with Clear filters, the
  Unavailable and Not checked yet notices, the teaching empty state with its two actions, the row menu (Edit origins,
  Remove mapping with the added sentence, Map as an operator with prefill, scroll and focus, Exclude from dead
  letters…), the exclude `ConfirmDialog` and its notify and focus rules. Remove `Suggestions`. Verify
  `npx vitest run src/features/messages/DeadLettersView.kafka.test.tsx` with: the badges; "Unknown" origin;
  `?source=rule` filters and filtered-empty clears; empty state copy names the enabled rule count and Review naming
  rules focuses the Naming rules heading; Unavailable notice; Not checked yet notice beside a mapped row; exclude by
  keyboard (focus on Cancel, Escape returns focus to the trigger, confirm moves focus to the disclosure); exclude
  failure toast; Map as an operator fills the form and focuses Origin topics; the manage controls disabled with a
  reason for a viewer.
- [x] 7.2 `ExcludedTopics.tsx`: the disclosure (`Button` + `Collapse` with the motion tokens, chevron rotation),
  the static table, loading and error states, Include again with busy state and notify. Verify in
  `DeadLettersView.kafka.test.tsx`: hidden at 0, "Excluded topics (1)" toggles `aria-expanded`, Include again calls
  `DELETE /exclusions?topic=…` and announces, error shows Retry, disabled with reason for a viewer.

## 8. Web: Add a dead-letter topic (implementer: web)

Files: `web/src/features/messages/{MapDeadLetter.tsx,MapDeadLetter.test.tsx}`.

- [x] 8.1 Retitle and recopy the form as design.md says (no "never guesses"), make origins optional (own-origin rule
  kept), "Add dead-letter topic" or "Save origins" by preset mode, the toasts' verbs, and an imperative focus of the
  Origin topics input for the prefill. Verify a new `MapDeadLetter.test.tsx`: submits with no origins, own-origin
  message on the origins field, button label per mode, server field error placed on its field.

## 9. Web: Naming rules (implementer: web)

Files: `web/src/features/messages/{NamingRules.tsx,namingRuleGrammar.ts,namingRuleGrammar.test.ts,NamingRules.test.tsx}`.

- [x] 9.1 `namingRuleGrammar.ts`: the same grammar and messages as the server, returning the first message or null.
  Verify `npx vitest run src/features/messages/namingRuleGrammar.test.ts` with the server test's grammar cases.
- [x] 9.2 `NamingRules.tsx`: the Section (`id="naming-rules"`, focusable heading for Review naming rules), the static
  rules table (columns, Switch with busy and server state, Built in or Remove with its ConfirmDialog), the add-rule form
  (blur validation, server field errors, inline ErrorState, reset on success) and the live preview region with every
  state of design.md. Mount it at the end of `DeadLettersKafka.tsx`'s page (one line, owned by group 7; coordinate
  the import). Verify `npx vitest run src/features/messages/NamingRules.test.tsx`: switch busy then server state;
  failure toast and state kept; blur message for `orders.failed`; preview after 300 ms lists `orders.failed for
  orders` and "Matches 1 topic:"; zero and names-not-listed copy; remove confirm consequence and outcome; viewer sees
  disabled controls with reasons.

## 10. Web: re-drive dialog and sweep (implementer: web)

Files: `web/src/features/transfer/{LogCopyDialog.tsx,LogCopyDialog.test.tsx}`, `web/scripts/sweep/kafka.ts`.

- [x] 10.1 `LogCopyDialog.tsx`: the `NAME` hint and the new REDRIVE lead text. Verify
  `npx vitest run src/features/transfer/LogCopyDialog.test.tsx` with a preview holding a NAME target and the
  `name-resolved-records` warning that must be acknowledged before Run is armed.
- [x] 10.2 `web/scripts/sweep/kafka.ts`: replace the suggestions stub with stubs for every state of design.md's
  table (rows with each badge, empty, filtered-empty, unavailable, names not listed, excluded disclosure open, rules
  table, rule preview, a viewer without manage) so the sweep captures them. Verify `(cd web && npx tsc -p
  tsconfig.node.json --noEmit)` or the sweep's own type check.

## 11. Integration and UI review (session)

- [ ] 11.1 Narrow checks once both sides are merged on the branch: the Java test classes named above, the vitest files
  named above, `(cd web && npm run lint)` on the changed files, `npm run format:check`, `./mvnw spotless:check`;
  `openspec validate 137-kafka-dead-letter-naming-rules --strict`.
- [ ] 11.2 Real broker (`df -h / /tmp` first, then `just qa-up`): create `orders`, `orders.dlq`, `payments`,
  `payments-dlt` with records carrying `kafka_dlt-original-topic: payments`, `lonely_dlq` with no origin header,
  and `audit-failures`. Check: rows and badges (`payments-dlt` turns "Confirmed by headers" within two minutes);
  a re-drive preview of `orders.dlq` grouped as NAME with the warning; switching `{origin}-dlt` off and adding
  `{origin}.failed`; Map as an operator on `orders.dlq` turns it "Mapped by an operator"; excluding `lonely_dlq`
  and including it again; adding `audit-failures` with no origins. Remove the QA stack afterwards.
- [ ] 11.3 Captures of every state in light and dark at 1280, 1440 and 1920, axe on each, nothing scrolls sideways at
  1280 or at 200% zoom; the `ui-designer` reviews captures and code and applies its improvements, then the
  `ux-reviewer`; fix and recapture. The PR lists the flows run, the captures and the findings with their fixes.

## Workflow follow-up

- One PR, a `feat(dlq)!:` commit series whose bodies are the release notes; the breaking body says the suggestions
  endpoint is gone and rule matches are rows with `source = "convention"`.
- `reviewer` subagent, green `ci-ok`, no Sonar bug or vulnerability, merge, archive the change into
  `openspec/specs/dlq-management`, clean up the worktree and branch.
