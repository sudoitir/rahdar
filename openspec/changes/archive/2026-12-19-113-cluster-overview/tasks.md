## 1. Seam and decision

- [x] 1.1 Confirm the `ClusterOverviewView` records, enums and bounds of `design.md` "API contract" against the code as it stands (estate `ClusterRow`, `TopologyGraphView`, `HealthView`, `AuditQueryService.Recent`); any change goes back into `design.md` before code
- [x] 1.2 ADR-0271 "A cluster opens on one Overview assembled from neutral sources" (landing, anatomy, neutral figure item, `ClusterSignalSource`, partial and withheld semantics, budgets); a superseding note on ADR-0234's landing clause only; `docs/adr/README.md` index

## 2. Backend core: `feature/overview`

- [x] 2.1 `EstateOverviewService.cluster(UUID)` and `ClusterFigures` in `feature/estate` (reuses `see`); test: `EstateOverviewServiceTest` gains a per-cluster case (same row as the Dashboard's for the same caller; firing count null without alert:read)
- [x] 2.2 Module skeleton: `package-info.java` (allowed dependencies of D1), `OverviewModule`, `OverviewFeature`, registered in `app/RahdarFeatures`; test: `OverviewModuleTest` (`@ApplicationModuleTest`), `ModularityTest`, `BoundaryRulesTest`
- [x] 2.3 `web/OverviewViews` records and enums exactly as the contract; `web/ClusterOverviewController` `GET /api/v1/clusters/{clusterId}/overview` with `cluster:read`
- [x] 2.4 `ClusterOverviewService`: health (D5), shared figures (the figure rules table), system figures, system attention, withheld notes and nodes from `TopologyGraphService` (D4), stalled from `ClusterFigures`, audit recent, merge, sort and bound; the budgets of D6 with the caller carried to each source
- [x] 2.5 Tests: `ClusterOverviewServiceTest` (per-system fixtures for Artemis, Kafka, RabbitMQ and ActiveMQ Classic; unreachable; never contacted; each source timing out with a fake that sleeps; figures never zero; bounds at 300 nodes and 500 items; one `topology.graph` call per Overview (the sharing across two Overviews and a Topology within 5 s is `TopologyGraphServiceTest.callersWithinAFewSecondsShareOneRead`, which counts source reads with a fake: the Overview reads through that service, so a second count here would test the same cache); topology permit refusal → nodes UNAVAILABLE); `ClusterOverviewControllerTest` (403/404 without cluster:read; no alert content without alert:read; topic names withheld without destination:read; response shape)
- [x] 2.6 Regenerate `web/src/kernel/api/schema.d.ts`; run `ProblemCatalogueTest` and confirm `docs/problems.json` is unchanged

## 3. Signals: `ClusterSignalSource`

- [x] 3.1 `platform/clusters/ClusterSignalSource` (D3), with `SignalRead`, `ClusterSignal`, `SignalState`, `SignalSeverity`
- [x] 3.2 `feature/alerting/AlertClusterSignals`; test `AlertClusterSignalsTest` (firing as attention with severity; fired and resolved as activity; WITHHELD with no items or count without alert:read; subject keys filtered by the subscription permission)
- [x] 3.3 `feature/setupreview/SetupReviewSignals`; test `SetupReviewSignalsTest` (open critical and warning findings; accepted excluded; not applicable without `artemis.setup-review`; "has not run yet")
- [x] 3.4 `feature/events/BrokerEventSignals` and `platform.clusters` added to events' allowed dependencies; test `BrokerEventSignalsTest` (newest first, bounded; not applicable without `events.live`)
- [x] 3.5 `ClusterOverviewServiceTest` covers the merge of every source, the ordering (severity, then oldest first) and "Nothing needs attention" only when every source is OK; `ModularityTest` passes

## 4. Web shared parts: `web/src/ui/overview/`

- [x] 4.1 `ui/Stat` optional `unavailableLabel` (default "Unavailable"); test in `ui/Stat.test.tsx`
- [x] 4.2 `HealthSummary`, `AttentionList`, `FigureBand`, `Sparkline`, `ActivityList`, `OverviewSkeleton` with the props, copy, tokens and states of `design.md` "UI contract"; no import of the app
- [x] 4.3 Tests: `ui/overview/HealthSummary.test.tsx` (verdict in words, notes and "and N more", one action, polite announcement only on a change of verdict), `AttentionList.test.tsx` (complete-empty, incomplete-empty with notes, more line, Open names its subject, new-item announcement), `FigureBand.test.tsx` (exact, "at least", Not reported, Withheld, Unavailable with reasons, never 0; spark spans two tracks; label is the link), `ActivityList.test.tsx` (order, outcome words, empty sentence, links), `Sparkline.test.tsx` (gaps stay gaps, description)
- [x] 4.4 Gallery entries in `ui/gallery/registry.ts` and `demos.tsx` for every part and state

## 5. Web: the Overview page and the landing

- [x] 5.1 `features/overview/` (`feature.ts`, `api.ts` naming the DTOs, `ClusterOverview.tsx`, `nodeColumns.ts`, `words.ts` for the DTO-to-props mapping), listed in `app/features.ts` and `FEATURE_IDS`; eslint boundaries allow it
- [x] 5.2 The cluster index route renders `ClusterOverview`; `ClusterLanding.tsx` and `ClusterLanding.test.tsx` removed; nav entry Observe order 1, "Overview", `IconLayoutDashboard`, hotkey `g`, `cluster:read`; the empty path works in `NavItem`, the palette and `useKeySequences` (kernel fix with its test if needed)
- [x] 5.3 Every state of the "States" table, with its copy; refresh every 15 s and on focus, no movement
- [x] 5.4 `ClusterHeader`: no health notice on the Overview or Topology; stale-features notice everywhere; update `ClusterHeader.test.tsx`
- [x] 5.5 Tests: `features/overview/ClusterOverview.test.tsx` (healthy, degraded, unreachable, never contacted, partial, alerts withheld, names withheld, API error with retry, refresh failure keeps data, per-system fixtures for the four systems, the section order and headings), `renderAppAt('/clusters/<id>')` lands on the Overview with Overview `aria-current`, `g g` opens it, `ShortcutsHelp` lists it

## 6. Adoption by Topology, Setup review and Metrics

- [x] 6.1 Topology: `HealthStrip` → `HealthSummary` plus a `FigureBand` of the strip items; `AttentionSection` → `AttentionList`; delete `HealthStrip.*` and `AttentionSection.*`; `TopologySkeleton` top from the shared loading forms; update `TopologyView.test.tsx` and `Topology.browser.test.tsx`
- [x] 6.2 Metrics: `StatRow` → `FigureBand label="Current values"` with the movement line as `detail`; delete `StatRow.*`; any local empty rendering → `EmptyState`; update `MetricsView.test.tsx`
- [x] 6.3 Setup review: `HealthSummary title="Review"` at the top with the open counts; states through `LoadingState`, `ErrorState`, `EmptyState`; update `setupreview.test.tsx`
- [x] 6.4 Diagnostics: confirm `PreparingSkeleton` wraps `LoadingState`; no change otherwise

## 7. Documents

- [x] 7.1 Guide page `site/src/guide/cluster-overview.md` and its fa and zh pages; the sidebar of each; the keyboard page's table (`g` Overview) in en, fa and zh; the Topology mentions that called it the first page
- [x] 7.2 Glossary (`glossary/technical.md`): Overview, key figure, attention item, recent activity, signal source
- [x] 7.3 `docs/architecture.md` module map: `feature.overview` and `ClusterSignalSource`; `docs/modules/` regenerated by the module documentation test
- [x] 7.4 The demo needs no change (confirm `just demo` lands on the Overview)

## 8. UI pass

- [x] 8.1 `df -h / /tmp`, `just qa-up` with Artemis, Kafka and RabbitMQ clusters (the QA stack has no ActiveMQ Classic broker, so Classic is captured from the `overview-fixture-classic` sweep fixture)
- [x] 8.2 Sweep Overview, Topology, Setup review (Artemis) and Metrics at 1280, 1440 and 1920, light and dark, in every state: loading, healthy, degraded (one Artemis node stopped, one Kafka broker stopped), unreachable (every node stopped), never contacted, partial (a source time-boxed), no alert:read (a read-only user), names withheld, empty activity; axe clean, nothing overflows, no layout shift; open and judge every capture
- [x] 8.3 Flows driven: land from the address, the switcher, the palette and `g g`; each attention Open; each figure link; a node row to Topology; the health action; the footer links; keyboard only. Not driven live: a credential rejection (no live state produced one; covered by `ClusterOverviewServiceTest` and the never-contacted fixture) and refresh while scrolled
- [x] 8.4 The `ui-designer` reviews the captures and the UI code and applies its improvements; the `ux-reviewer` judges captures and flows; fix and recapture
- [x] 8.5 Remove the QA stack

## 9. Verification

- [x] 9.1 `./mvnw -Dtest='ClusterOverview*Test,OverviewModuleTest,*ClusterSignalsTest,BrokerEventSignalsTest,EstateOverviewServiceTest,ModularityTest,BoundaryRulesTest,ProblemCatalogueTest' test`
- [x] 9.2 `npx vitest run --project unit` over the touched features and every composed-app test, `npm run lint`, `npm run format:check`, `npx tsc -b` (web; `tsc --noEmit -p .` checks no project reference)
- [x] 9.3 Privacy check of files, commits and the PR body; CI `ci-ok` green; Sonar bugs and vulnerabilities on the PR read and fixed

## 10. Archive

- [x] 10.1 `openspec archive 113-cluster-overview` merges the deltas into `openspec/specs/` (new `cluster-overview`; `operator-ui`, `cluster-topology`, `metrics`, `cluster-setup-review`), in the PR
