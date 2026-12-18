## 1. Decisions and specs

- [ ] 1.1 Write ADR 0269 "Plugins get an estate event stream and may list estate pages under Messaging", and add the "Amended by 0269" line to ADR-0235

## 2. Backend

- [ ] 2.1 `Subscriber.Held` gains `clusterId`. `SseHub` gets the estate set, the per-user cap, estate delivery, heartbeat and close walking the estate set, and the `rahdar.sse.subscribers{level}` gauge. Add `StreamTopicRegistry.pluginTopics()`
- [ ] 2.2 `EstateStreamController`: plugin topics only, 400 `stream-topics-unknown`, `resync` on reconnect, 503 when draining, 401 when signed out, five per user. Regenerate `docs/problems.json`
- [ ] 2.3 Tests: `SseHubTest` (two clusters on one estate stream, a hidden cluster, an `About` filter, a revoked grant, a builtin topic never reaching the estate set, heartbeat and close walking it) and a new `EstateStreamControllerTest` (`topics=topology` gives 400, a mixed list keeps the plugin topic, `resync` on reconnect, 503, 401, a sixth stream evicts the first). Check: `./mvnw -Dtest=SseHubTest,EstateStreamControllerTest,ProblemCatalogueTest test`

## 3. Web

- [ ] 3.1 Extract `kernel/stream/streamStatus.ts`. Add `useEstateStream`, mounted through `EstateStream` in RootLayout's estate branch. Add `RahdarFeature.estateStreamTopics`
- [ ] 3.2 `validate.ts` keeps Messaging and checks estate topics. Update the `estateGroups.ts` comment
- [ ] 3.3 Tests: `npx vitest run src/kernel/plugins/validate.test.ts src/kernel/stream/useEstateStream.test.tsx src/kernel/stream/useClusterStream.test.tsx src/kernel/nav/estateNav.test.ts`

## 4. Template, docs and contract

- [ ] 4.1 The plugin template's estate page uses `estateStreamTopics` with the key `[ID, 'estate']`
- [ ] 4.2 The plugin guide and the `module-feature.plugins`, `module-kernel.plugin` and `module-feature.estate` pages
- [ ] 4.3 Run japicmp (`-Papi-check`) and record the result in the PR. `Contract.VERSION` stays 21 unless it flags a break

## 5. Screens and finish

- [ ] 5.1 Sweep on an isolated QA stack (`df -h / /tmp` first): the estate sidebar with the template's entry under Messaging, and the freshness indicator on its estate page (live, reconnecting, offline), light and dark at 1920, 1440 and 1280, with axe and the overflow check. Design review and UX review of the captures; fix and recapture. Remove the stack
- [ ] 5.2 Code review, then fix blocking findings. Rebase on `origin/main`, push, open the PR, wait for green `ci-ok`, and check Sonar for bugs and vulnerabilities. Merge
- [ ] 5.3 Archive this change. Release with `release.yml`, then `publish-central.yml`, and check the artifact resolves on Maven Central and the SDK on npm
