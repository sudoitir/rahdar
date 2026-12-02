## 1. Cluster reachability

- [x] 1.1 Add `reachability`, `healthCause` and `lastSeenAt` to `ClusterSummary`, derived from the stored node rows (`last_seen_at`, `last_error_kind`). Cover never contacted, unreachable, partial and reachable in the cluster list test.

## 2. Discovery caches and the dead-letter view

- [x] 2.1 Add `dead_letter_destination` and `destination_name` to `platform/scrape`'s baseline changeset, following the column order, primary keys and storage parameters. `SchemaLintTest` must pass.
- [x] 2.2 On the discovery tier, record dead-letter destinations through `DeadLetterDestinations` and destination names through the gateway's batched listing, under the rate limiter. Remove names that are gone, and keep the last rows on a failed read. Expose `DeadLetterCache` and `DestinationNames`. Tests: `DeadLetterCacheTest`, `DestinationNamesTest`.
- [x] 2.3 Make `DlqService` read the cache, and remove its live settings read. The never-read case reads unavailable. Test: `DlqServiceTest`.
- [x] 2.4 Make `CrossNodeAggregator.rollUp` take its kind ids from `ClusterKinds`, with no gateway call. Run the existing roll-up and triage tests.

## 3. Estate overview

- [x] 3.1 Add the `feature.estate` module: `package-info` with allowed dependencies, the module and feature descriptors, and registration in `RahdarFeatures`. Test: `ModularityTest`.
- [ ] 3.2 `EstateDigests`: a per-cluster digest with a 15 s TTL, built single-flight with no security context, from unguarded cache reads only, and never touching the gateway.
- [ ] 3.3 `EstateOverviewService`: filter per caller, sum the totals with their accuracy, apply the cluster row cap, and build the rate states. Test `EstateOverviewServiceTest` with one cluster, many, stale, unreachable (never zero), a partial reader, a restricted caller then an administrator, and the gateway mocked to throw.
- [ ] 3.4 Merge the attention items (alerts, unreachable, degraded, approvals), top backlogs, stalled subscriptions, and `AuditQueryService.recent` with its restricted state. Tests: `EstateOverviewServiceTest`, `AuditQueryServiceTest`.
- [ ] 3.5 `EstateFindService`: a minimum of 2 characters, a limit of 20 by default and 50 at most, prefix matches ranked first, resource filters applied, and a topic with no group found. Test: `EstateFindServiceTest`.
- [ ] 3.6 `EstateController` serving `GET /estate/overview` and `GET /estate/find`, with the `query-too-short` problem. Test `EstateControllerTest` as a user granted one cluster of three. Regenerate `web/openapi.json` and `schema.d.ts`.
- [ ] 3.7 The MCP read tool `estate_overview`. Tests: `McpToolSchemaBudgetTest` and the tool's test.

## 4. QA seed

- [ ] 4.1 `scripts/qa-seed.sh` adds a user granted one cluster, and `scripts/sweep/auth.ts` saves that user's session.

## 5. Web

- [ ] 5.1 Add `features/estate`: `feature.ts` (dashboard slot, palette, Subscriptions estateNav entry, `/subscriptions` route), `api.ts`, `index.ts`, and registration in `app/features.ts`, `FEATURE_IDS` and the eslint edges.
- [ ] 5.2 The Dashboard: `EstateOverview`, `AttentionStrip`, the totals, `ClusterTable` with `clusterColumns.ts`, `RateSparkline`, `TopLists` and `RecentChanges`, covering every state and the motion rules. Test `EstateOverview.test.tsx`, which asserts exactly one request.
- [ ] 5.3 Move the estate Subscriptions grid to `/subscriptions` with its URL state, and remove `EstateDashboard` and the `/` search. Test: `EstateSubscriptionsPage.test.tsx`.
- [ ] 5.4 Find across clusters in the palette and through the Dashboard button. Test: `EstatePalette.test.tsx`.
- [ ] 5.5 Sweep `routes.ts`: home reads `/estate/overview`, and add the estate Subscriptions route.

## 6. Docs

- [ ] 6.1 Add ADR-0238 and ADR-0239 to the ADR index.
- [ ] 6.2 Update the slot map in `docs/architecture.md`, add a site guide page for the Dashboard, and add the glossary terms.

## 7. Verification

- [ ] 7.1 Run the narrow backend and web checks, eslint and the format check.
- [ ] 7.2 Run the screenshot sweep (one cluster and many, light and dark, every state) and review the captures.
