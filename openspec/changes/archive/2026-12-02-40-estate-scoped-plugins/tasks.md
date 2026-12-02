## 1. Decision and specs

- [x] 1.1 Write ADR-0237 and its index entry (verify: file present, links resolve)
- [x] 1.2 `openspec validate 40-estate-scoped-plugins --strict` passes

## 2. Guard and listing

- [x] 2.1 `ClusterAccessGuard.requireClusters` and `ClusterRequirement` (verify: `ClusterAccessGuardTest`)
- [x] 2.2 `RahdarInfo.clustersHolding` and the estate Alerts list on it (verify: `RahdarInfoTest`, the alerting service test)

## 3. Assistant tools across clusters

- [x] 3.1 `PluginDescriptor.McpTool.clusters`, `clusterEntries()`, validator rules, `McpToolDef.Access.clusters` and the catalogue (verify: `PluginValidatorTest`)
- [x] 3.2 `McpPluginBridge` checks every entry through `requireClusters`, with argument and schema checks and `CLUSTERS_DENIED`; a two-cluster call with one cluster denied is refused (verify: the plugin MCP access test, `McpToolSchemaBudgetTest`)

## 4. Owner work

- [x] 4.1 Work with needs on two clusters is suspended when one is lost (verify: `OwnerWorkIntegrationTest`)

## 5. Estate entries

- [x] 5.1 Manifest permission `scope`, `openapi.json` and `schema.d.ts` regenerated, web validation of an estate entry's permission (verify: `src/kernel/plugins/validate.test.ts`)

## 6. Contract and template

- [x] 6.1 Contract 20 in `Contract.java`, `feature.ts` and the template's pom (verify: the contract test)
- [x] 6.2 Template: global and cluster permissions, `NotesEstateController`, the `acme_notes_count` tool across clusters, the Notes across clusters page and its estate entry, the README (verify: the template's build prints `Accepted: acme-notes 1.0.0`; the estate page swept in an isolated stack, `qa/plugin-estate.md`)
- [x] 6.3 japicmp run against 2026.11.9 and its result recorded in ADR-0237 and the PR
