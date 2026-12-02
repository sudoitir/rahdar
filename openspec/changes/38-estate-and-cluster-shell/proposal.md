## Why

Rahdar has one sidebar, and it exists only inside a cluster. Installation-wide pages (Administration, Inbox, Approvals, Account) hang off global roots with no navigation of their own, and lead back with a single line. Settings is a cluster route although every Rahdar setting is installation-wide. An operator with several brokers has no place to stand that is not a cluster. The estate dashboard, plugin estate pages and search across clusters all need that place before they can be built.

## What Changes

- An estate level with its own sidebar on every page outside a cluster, grouped Overview (Dashboard, Clusters, Alerts), Messaging, Activity (Inbox, Approvals), Plugins and Administration (Administration, Settings). A group with no entry is not shown.
- The landing page becomes the Dashboard: the subscriptions across clusters, and the teaching empty state. The cluster table moves to a new Clusters page, which is where a cluster is registered. The Clusters section of Settings is removed.
- A read-only Alerts page lists what is firing across every cluster the viewer may read alerts on.
- **BREAKING** `GET /api/v1/alerts/firing` returns the firing alerts across clusters; the per-cluster counts move to `GET /api/v1/alerts/firing/counts`.
- Settings splits. Rahdar's categories, plugin categories and installation-wide sections (notification channels) are the estate Settings page at `/settings`. A cluster's Settings keeps that cluster's connection, capabilities, message index, plugin sections that take a cluster id, and Remove cluster.
- The breadcrumb starts at Estate on every page, the cluster switcher's "All clusters" goes to the estate, and `g e` goes to the estate from anywhere. **BREAKING** Events moves from `g e` to `g v`.
- The "Back to <cluster>" line above pages outside a cluster is removed; the sidebar and the breadcrumb replace it. Administration is reached from the sidebar rather than the user menu.
- **BREAKING** (plugin API, contract 19): navigation entries for the estate (`estateNav`, groups `ESTATE_NAV_GROUPS`); the slot `home.estate` becomes `estate.dashboard`; `settings.sections` is a cluster's only, and `estate.settings.sections` is new; `SETTINGS_GROUPS` is replaced by `CLUSTER_SETTINGS_GROUPS` and `ESTATE_SETTINGS_GROUPS`.
- ADR-0235 supersedes ADR-0188 item 4 (no sidebar outside a cluster) and amends ADR-0034, ADR-0070 and ADR-0109.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `operator-ui`: the estate sidebar, the breadcrumb root, the split Settings pages, the removed back line.
- `estate-view`: the landing page is the Dashboard and the cluster table is on Clusters.
- `alerting`: firing alerts across clusters on one page, and the counts endpoint's new address.
- `cluster-registration`: registration starts from the Clusters page.
- `plugin-runtime`: plugins contribute estate navigation under Plugins, and settings sections to the estate or a cluster.

## Impact

- Web: `kernel/shell` (RootLayout, EstateNav, Breadcrumb, GlobalContext removed, UserMenu), `kernel/nav`, `kernel/slots.ts`, `kernel/feature.ts`, `kernel/plugins/validate.ts`, `kernel/keyboard`, `sdk/index.ts`; features clusters, settings, alerting, events, sql.
- Backend: `feature/alerting` (a new read across clusters, the counts path), `Contract.VERSION` 19, `web/openapi.json`.
- Plugin authors: contract 19; the template and plugin docs.
- Generated clients (`@rahdar/client`, the Java client): the counts path.
