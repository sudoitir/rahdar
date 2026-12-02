## Context

ADR-0114 checks a plugin tool's permission on one `clusterId`. ADR-0235 gave plugins estate entries and estate slots, gated by global permissions that nothing validates. `OwnerWork` already checks a `WorkNeed` per cluster. The estate Alerts page and other callers filter the cluster list by hand.

## Goals / Non-Goals

**Goals:** one tool or one REST call that names several clusters, each checked with the permission it needs before anything runs; one helper that lists the clusters where the caller may act; estate entries gated by global permissions only.

**Non-Goals:** a new permission scope; estate-wide stream topics; the dashboard (a parallel change reshapes it); resource checks across clusters beyond what each tool entry names.

## Decisions

### Tool declaration
`plugin.json` keeps the one-cluster form, and adds an alternative: `clusters: [{arg, permission, resourceArg?, resourceType?}]`, with 1–4 entries and no top-level `scope` or `permission`.
- Each entry's permission is the plugin's own, with scope `cluster` or `resource`.
- A resource entry names `resourceArg` and `resourceType`.
- `PluginDescriptor.McpTool` exposes `clusterEntries()`, and the one-cluster form becomes one entry on `clusterId`, so the bridge has one path.

Rejected:
- one tool-wide permission, which cannot say "read the source, send to the target";
- a new scope, which is forbidden and breaks scope matching;
- moving every tool to the list.

### Call-time parsing
- An entry's argument is a UUID string or a non-empty array of them. Anything else is -32602.
- An entry's resource argument is the queue or address name, applied to each cluster of that entry.
- Pairs are de-duplicated. More than 16 distinct clusters is -32602.

### The guard
`ClusterAccessGuard.requireClusters(List<ClusterRequirement>)`, where `ClusterRequirement(UUID clusterId, String permission, ResourceRef resource)` and the resource is nullable.
- **Visibility pass, over every requirement first.** A cluster requirement needs `can(cluster, permission)`. A resource requirement needs the resource to be readable.
  - The first failure publishes `AccessRefused` and throws `NotFoundException`.
  - With one distinct cluster, the answer is the one `requireCluster` or `requireResource` gives today.
  - With several, it is "A cluster, queue or address named in the request does not exist", naming none.
- **Permission pass, for resource requirements.** A 403 names the permission and the resource, as `requireAll` does.
- The MCP bridge maps these:
  - a several-cluster not-found to `McpErrors.CLUSTERS_DENIED`;
  - a one-cluster not-found to today's `CLUSTER_DENIED` or `RESOURCE_DENIED`;
  - a 403 to the message naming the permission.

### The listing helper
`RahdarInfo.clustersHolding(String permission)` returns a `Map<UUID, String>` ordered by name, case-insensitive.
- It holds the clusters where `PermissionResolver.can(id, permission)`, which counts grants only for a resource permission.
- An unknown permission gives an empty map.
- `AlertService.firingAcrossClusters` uses it.

### Estate entries
- `ManifestPermissionView` gains `scope` (lower-case).
- `checkPlugin` refuses an estate entry whose `access` names a permission that is not in the catalogue with scope `global`.
- Entries stay under Plugins (ADR-0235 item 3).

### Owner work
No API change. A test publishes needs on two clusters, revokes one, and expects `beforeRun` to suspend the work naming that cluster, and `enable` to be refused until the grant returns.

### Contract
- `Contract.VERSION`, `CONTRACT` and the template's `rahdar.contract` all become 20.
- japicmp is run locally with `-Papi-check` and its result goes in the PR.

## Risks / Trade-offs

- A refused two-cluster call does not say which cluster was refused. The audit of refusals names it.
- The parallel dashboard change may also raise the contract. The second to merge renumbers.
