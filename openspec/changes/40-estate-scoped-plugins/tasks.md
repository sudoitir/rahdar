## 1. Decision and specs

- [x] 1.1 Write ADR-0237 and its index entry (verify: file present, links resolve)
- [x] 1.2 `openspec validate 40-estate-scoped-plugins --strict` passes

## 2. Guard and listing

- [ ] 2.1 `ClusterAccessGuard.requireClusters` and `ClusterRequirement` (verify: `ClusterAccessGuardTest`)
- [ ] 2.2 `RahdarInfo.clustersHolding` and the estate Alerts list on it (verify: `RahdarInfoTest`, the alerting service test)

## 3. Assistant tools across clusters

- [ ] 3.1 `PluginDescriptor.McpTool.clusters`, `clusterEntries()`, validator rules, `McpToolDef.Access.clusters` and the catalogue (verify: `PluginValidatorTest`)
- [ ] 3.2 `McpPluginBridge` checks every entry through `requireClusters`, with argument and schema checks and `CLUSTERS_DENIED`; a two-cluster call with one cluster denied is refused (verify: the plugin MCP access test, `McpToolSchemaBudgetTest`)

## 4. Owner work

- [ ] 4.1 Work with needs on two clusters is suspended when one is lost (verify: `OwnerWorkIntegrationTest`)

## 5. Estate entries

- [ ] 5.1 Manifest permission `scope`, `openapi.json` and `schema.d.ts` regenerated, web validation of an estate entry's permission (verify: `src/kernel/plugins/validate.test.ts`)

## 6. Contract and template

- [ ] 6.1 Contract 20 in `Contract.java`, `feature.ts` and the template's pom (verify: the contract test)
- [ ] 6.2 Template: global and cluster permissions, `NotesEstateController`, the `acme_notes_count` tool across clusters, the Notes across clusters page and its estate entry, the README (verify: the template's build)
- [ ] 6.3 japicmp run and its result recorded in the PR
