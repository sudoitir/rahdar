## Why

A plugin works inside one cluster. Its assistant tools are checked on one `clusterId`, its REST calls on the estate path have no shared guard for the clusters they name, and every plugin that lists "the clusters where you may do X" filters by hand. A plugin feature that reads from one cluster and acts on another cannot be one tool or one page with every cluster it touches checked against the acting user.

## What Changes

- **BREAKING** (plugin API, contract 20): a plugin assistant tool may declare `clusters: [{arg, permission, resourceArg?, resourceType?}]` instead of the one-cluster `scope` and `permission`. Rahdar checks each entry's permission on every cluster (and queue or address) the call names before the plugin runs. A denied cluster answers as a hidden one does today, and a call naming several clusters does not say which one was denied. `McpToolDef.Access` gains `clusters`.
- `ClusterAccessGuard.requireClusters` and `ClusterRequirement` (@PluginApi): the same check for a plugin's REST controller, shared with the assistant tools.
- `RahdarInfo.clustersHolding(permission)` (@PluginApi): the clusters on which the caller holds a permission, with their names. For a resource permission it counts grants only. The estate Alerts page uses it.
- The manifest's permission catalogue carries each permission's scope. A plugin bundle whose estate entry is gated by a permission that is not global is refused.
- Owner work is proven on two clusters: losing one suspends the work.
- The plugin template gains an estate page, "Notes across clusters", and a two-cluster assistant tool.
- ADR-0237 amends ADR-0114 and ADR-0235.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `plugin-runtime`: tools that name several clusters, the cluster listing for plugins, the global gate on estate entries, owner work on two clusters.
- `authorization`: an operation naming several clusters is checked on each before anything runs.

## Impact

- Backend: `kernel/security/ClusterAccessGuard`, `platform/clusters/RahdarInfo`, `platform/mcp/McpPluginBridge` and `McpErrors`, `kernel/plugin/McpToolDef`, `kernel/plugin/internal/descriptor/PluginDescriptor`, `kernel/plugin/internal/validation/PluginValidator`, `kernel/plugin/web/ManifestViews` and `ManifestController`, `feature/alerting/AlertService`, `Contract.VERSION` 20.
- Web: `kernel/plugins/validate.ts`, `kernel/feature.ts` `CONTRACT`, the regenerated `openapi.json` and `schema.d.ts`.
- Plugin authors: contract 20, the template and its README.
