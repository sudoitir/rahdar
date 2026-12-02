## Context

See proposal.md for why. Today `RootLayout` renders a navbar only when the address has a `clusterId`; every other page shows `GlobalContext` (a back line). Navigation entries (`NavContribution`, `kernel/nav/groups.ts`) exist only for a cluster. Settings is the settings feature's cluster route, although `GET /api/v1/settings` is installation-wide; its sections come from the `settings.sections` slot, grouped by `SETTINGS_GROUPS` (personal, rahdar, cluster, plugins). The home page (`/`) renders the `home.estate` slot, which is the clusters feature's `EstateView` (cluster table plus subscriptions across clusters). Alerting exposes cross-cluster counts only (`GET /alerts/firing`).

## Goals / Non-Goals

**Goals:** one shell with two levels, a closed set of estate headings with a contribution point features and plugins share, the Settings split, the estate Alerts page, and seams that 39 (dashboard content), 40 (plugin estate pages), 42/43 (message search) and 38b (estate audit) fill without touching the shell again.

**Non-Goals:** the dashboard's new content, plugin estate pages beyond the navigation seam, message search, an estate audit page, an estate permission scope (there is none: an estate page is gated by a global permission).

## Decisions

### D1. The sidebar is chosen in `RootLayout` by the address, not by a layout route
`RootLayout` always renders `AppShell.Navbar` on a signed-in page: the `shell.navbar` slot (the switcher), then `ClusterViewNav` when the address has a `clusterId`, else `EstateNav`. *Rejected:* a pathless `estateRoute` mirroring `clusterRoute`. The navbar is decided in `RootLayout` anyway, every `routes.root` page is already "not a cluster", and a new parent route would break `RouteContributions` for plugin authors for nothing.

### D2. Estate navigation is its own contribution, not `nav` with a scope
`RahdarFeature.estateNav?: EstateNavContribution[]` (`group`, `order`, `label`, `icon`, `path` absolute without leading slash, `permission?`, `Badge?`, `hotkey?`, `search?`), headings from `ESTATE_NAV_GROUPS` in `kernel/nav/estateGroups.ts` (overview, messaging, activity, plugins, administration). The kernel contributes Dashboard, Inbox, Approvals and Administration from a kernel feature list (`kernel/nav/estateNav.ts`); the clusters feature contributes Clusters, alerting Alerts, settings Settings. *Rejected:* a `scope` on `NavContribution`: `navGroups`, `matchView`, `viewHotkeys`, `CommandPalette` and `validate.ts` would each need a filter, and one miss leaks an estate row into a cluster.

### D3. Administration is two rows
Under the Administration heading: Administration (`/admin`, its `SectionNav` unchanged) and Settings (`/settings`). Decided with the user. *Rejected:* a row per admin section: 13+ rows without icons for the rail, and `admin.tabs` would need icons and permissions (a second plugin API break). Administration's row is enabled for `user:admin`; for `team:admin` alone it leads to `?tab=teams`; for neither it is disabled naming `user:admin`. The user menu's Administration item is removed.

### D4. The back line goes; the breadcrumb and switcher replace it
`GlobalContext` is deleted. `matchView` gains an estate branch matching estate entries by longest path prefix, and `Breadcrumb` renders `Estate › <group> › <page>` on estate pages and `Estate › <cluster> › <group> › <view> › <resource>` in a cluster. `lastPlace` is kept: choosing a cluster in the switcher from the estate opens the view and search last left on it. The brand links to `/`.

### D5. Dashboard and Clusters
`home.estate` is renamed `estate.dashboard`. `EstateView` splits: the subscriptions across clusters remain the dashboard's contribution, with the empty-estate teaching state; the cluster table becomes `ClustersPage` at `/clusters` with Register cluster as its primary action (`cluster:write` per the registration page). TanStack Router ranks static segments before params (ctx7: index > static > dynamic), so `/clusters`, `/clusters/new` and `/clusters/$clusterId` coexist.

### D6. Settings splits into two slots
`settings.sections` keeps `{clusterId}` and is a cluster's only, under `CLUSTER_SETTINGS_GROUPS` (cluster, plugins). A new `estate.settings.sections` (no props) is under `ESTATE_SETTINGS_GROUPS` (rahdar, plugins). `SETTINGS_GROUPS` and the unused `personal` are removed. `SettingsPage` (categories, draft, apply, review) moves to the root route `settings`; notification channels move to the estate slot. A new `ClusterSettingsPage` in the clusters feature is a `SectionNav` over `useClusterSlot('settings.sections')`, listed in the cluster's Configuration group with `cluster:read`. Message index stays in the cluster slot (group cluster): it reads `/clusters/{id}/sql/index`. `validate.ts` forces a plugin's sections to plugins in both slots and refuses `system` on the estate slot. *Rejected:* one slot with an optional cluster id: a section would have to handle both, and the estate would have to guess a cluster.

### D7. Estate alerts reuse the per-cluster visibility path
`AlertService.firingAcross(clusterId?)` iterates the clusters the caller may read alerts on, runs the same visible-firing query as the per-cluster list, adds installation firings for the global grant, sorts newest first and pages. `GET /alerts/firing` returns it; counts move to `GET /alerts/firing/counts`. A caller who reads alerts nowhere gets 403. *Rejected:* one cross-cluster query: it would re-implement rule visibility and drift.

### D8. Keyboard
`g e` opens `/` from anywhere; Events moves to `g v`. Estate entries take letters only on estate pages (Clusters `c`, Alerts `l`, Inbox `i`). The palette gains an Estate group on every page. Motion: the sidebar swaps instantly (navigation done many times a day); rows keep `NavItem`'s existing hover and press.

### D9. Contract 19
The SDK exports `ESTATE_NAV_GROUPS`, `EstateNavContribution`, `CLUSTER_SETTINGS_GROUPS`, `ESTATE_SETTINGS_GROUPS`; `SETTINGS_GROUPS` and `home.estate` are gone. `CONTRACT` and `Contract.VERSION` become 19.

## Risks / Trade-offs

- [Admin and Settings pages are narrower beside a sidebar] → check at 1024 px in the sweep; the rail is what a narrow window gets.
- [Tests asserting the back line or `/clusters/x/settings` content] → updated with the change.
- [A parallel change takes contract 19] → the second to merge renumbers.
- [Counts path change breaks generated clients] → `!` and `BREAKING CHANGE:` in the commit.

## Migration Plan

No data migration. Plugin authors: contract 19 — `home.estate` → `estate.dashboard`; Rahdar-wide settings sections → `estate.settings.sections`; `SETTINGS_GROUPS` → `CLUSTER_SETTINGS_GROUPS`/`ESTATE_SETTINGS_GROUPS`; estate pages may add `estateNav`. API clients: counts at `/alerts/firing/counts`.
