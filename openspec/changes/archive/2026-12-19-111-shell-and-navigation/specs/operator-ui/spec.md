## MODIFIED Requirements

### Requirement: The estate is reached from anywhere

The header SHALL hold the context switcher on every page, reading "All clusters" outside a cluster, and both sidebars SHALL collapse to the same icon rail. With one cluster the estate SHALL still render and SHALL NOT redirect into it. `g e` SHALL open the estate from any page, and a cluster's Events view SHALL be `g v`. On an estate page `g` and an entry's letter SHALL open it. The command palette SHALL list the estate's entries on every page.

#### Scenario: One cluster

- **WHEN** an operator with one registered cluster opens the Dashboard
- **THEN** the Dashboard is shown with the estate sidebar, and the address stays on the Dashboard

#### Scenario: Back to the estate from a cluster

- **WHEN** an operator on a cluster's Topology presses `g` then `e`
- **THEN** the Dashboard opens with the estate sidebar

#### Scenario: All clusters in the switcher

- **WHEN** an operator inside a cluster chooses "All clusters" in the header's context switcher
- **THEN** the Dashboard opens

#### Scenario: The rail at the estate

- **WHEN** an operator collapses the sidebar on the Dashboard
- **THEN** the estate entries show as icons with their names available to the keyboard and a screen reader, and the context switcher stays in the header

### Requirement: Every way into a hidden feature explains itself

A feature the cluster cannot do SHALL have no sidebar row, `g` shortcut, slot, row or selection action, or form option. Its address SHALL say it is not available on this cluster, or not on this kind of cluster when it cannot exist on the system, with the reason, the remedy and a link to Supported features. A palette search SHALL rank it among the real results, marked with its reason; a shortcut for it SHALL say why. A remembered last place whose feature is hidden SHALL fall back to the cluster's first view.

#### Scenario: A direct address
- **WHEN** an operator opens the address of Schemas on a Kafka cluster with no schema registry
- **THEN** the page is titled Schemas, says it is not available on this cluster, gives the reason and the remedy, and links to the feature's row in Supported features

#### Scenario: Not applicable
- **WHEN** an operator opens the address of Routes on a Kafka cluster
- **THEN** the page says routing does not exist on Kafka and gives no remedy

#### Scenario: The palette
- **WHEN** an operator on a Kafka cluster without a schema registry types "sche" in the palette
- **THEN** Schemas is listed under its sidebar heading, ranked by the same match as the real rows, dimmed, tagged "Not on this cluster" with its reason, and Enter opens its row in Supported features

#### Scenario: A hidden feature does not outrank a better match
- **WHEN** an operator types a query that a real view's label starts with and a hidden feature's label only contains
- **THEN** the real view is listed before the hidden feature

#### Scenario: A short query lists no hidden feature
- **WHEN** an operator types one character in the palette
- **THEN** no hidden feature is listed

#### Scenario: A shortcut
- **WHEN** an operator presses `g` and the letter of a hidden view
- **THEN** a notice says it is not available on this cluster, with an action to see why

#### Scenario: Keyboard
- **WHEN** a keyboard user opens the unavailable page
- **THEN** focus starts on the heading and the remedy's copy button and both links are reachable in order

### Requirement: Estate pages report the estate stream's state

An estate page SHALL report the estate stream's state (connecting, live, reconnecting, offline) in the same freshness mark and banner a cluster page uses, whenever the estate stream is open, and SHALL report polling when no estate stream is open. Inside a cluster, the estate stream SHALL be closed.

#### Scenario: The freshness bar on an estate page
- **WHEN** an operator opens a plugin's estate page that declares estate stream topics and the stream connects
- **THEN** the freshness mark says the view is live

#### Scenario: The stream drops
- **WHEN** the estate stream cannot reconnect after its retries
- **THEN** the freshness mark and the banner say the view is offline, in words

#### Scenario: Entering a cluster closes it
- **WHEN** the operator moves from that estate page into a cluster
- **THEN** the estate stream is closed and the cluster's stream reports the state

## ADDED Requirements

### Requirement: The header carries the place

The header SHALL state where the operator is, once, after the brand: "All clusters" on an estate page, and inside a cluster its name, environment, node count and health in words. This context switcher SHALL be the one control that picks a cluster, SHALL list only the clusters the user may read, grouped by environment, and SHALL keep its size while they load. No line above the breadcrumb SHALL repeat the cluster's facts.

#### Scenario: Inside a cluster

- **WHEN** an operator opens Subscriptions on `prod-eu`, a three-node Production cluster that is healthy
- **THEN** the header's switcher reads prod-eu, Production, 3 nodes and Healthy, and nothing above the breadcrumb repeats them

#### Scenario: On an estate page

- **WHEN** an operator opens Approvals
- **THEN** the header's switcher reads "All clusters"

#### Scenario: A cluster the user cannot read is not listed

- **WHEN** an operator without `cluster:read` on `prod-us` opens the switcher
- **THEN** `prod-us` is not listed, and searching for it finds nothing

#### Scenario: Registering without permission

- **WHEN** an operator without `cluster:write` opens the switcher
- **THEN** "Register cluster" is listed, disabled, with "Needs the cluster:write permission"

#### Scenario: The clusters cannot be loaded

- **WHEN** the cluster list fails while an operator is inside `prod-eu`
- **THEN** the switcher still names prod-eu with its health as unknown, and its list states the cause and offers "Try again"

#### Scenario: Operated from the keyboard

- **WHEN** a keyboard user focuses the switcher, presses Enter, types "us", presses Enter, and later reopens it and presses Escape
- **THEN** the search takes focus, the first match opens, and Escape closes the list with focus back on the switcher

#### Scenario: No shift while the clusters load

- **WHEN** the Dashboard is opened while the cluster list is still loading
- **THEN** the switcher holds its box and no other part of the header or page moves when the list arrives

### Requirement: The sidebar carries only the level's views

The sidebar SHALL list the open cluster's views on a cluster's pages and the estate's entries on every other page, and nothing of Rahdar's above them; a plugin's `shell.navbar` contribution SHALL render above them. Moving between views SHALL keep the header, the sidebar and the sidebar's scroll position still.

#### Scenario: The first row is a view

- **WHEN** an operator opens a cluster's Topology
- **THEN** the sidebar's first content is the first group heading and its views, with no cluster card above it

#### Scenario: Moving between views keeps the shell still

- **WHEN** an operator scrolled the sidebar's list and opens ten views in turn from it
- **THEN** the sidebar's scroll position is unchanged, and neither the header nor the sidebar shows a loading state

### Requirement: Entering a cluster does not move the page

On entering a cluster, the console SHALL paint the breadcrumb, the cluster's notices and the view together, holding one loading state for the column until then. A notice that needs a row (the cluster is degraded, two nodes are live in one pair, its features are from its last check) SHALL take a full row above the view; a healthy cluster SHALL have none.

#### Scenario: A healthy cluster

- **WHEN** an operator enters a healthy cluster from the estate
- **THEN** the view appears with its breadcrumb and no notice, and the layout shift from navigation start is at most 0.01

#### Scenario: A degraded cluster

- **WHEN** an operator enters a cluster that is degraded
- **THEN** the warning notice is in the first paint of the view, above it, and nothing moves afterwards

#### Scenario: Split-brain

- **WHEN** two nodes of one pair are live
- **THEN** a danger notice "Two nodes are live in one pair" is announced as an alert, with a link to Topology

#### Scenario: The cluster cannot be read

- **WHEN** an operator opens the address of a cluster that was removed
- **THEN** the page shows the route error with the cause and a way back to the estate, not an endless loading state

### Requirement: Error, not-found and unavailable pages share one layout

A page that cannot show what was asked SHALL be built from the page header with the breadcrumb and one empty or error state with one primary action: a route that failed, an address that matches nothing, a view the cluster cannot do, and a plugin page that is not there. Not found SHALL keep the address it was given and offer "Go to the estate".

#### Scenario: Not found

- **WHEN** an operator opens `/nowhere`
- **THEN** the page is titled "Page not found", names `/nowhere`, and offers "Go to the estate"

#### Scenario: A route error

- **WHEN** a view's request fails with a server error
- **THEN** the page says the view failed to load, the rest of the console still works, shows the cause and request id, and offers Retry and "Go to the estate"

#### Scenario: A plugin page that is not there

- **WHEN** a reader opens the page of a plugin that is disabled
- **THEN** the page says the plugin is installed but disabled and offers "Go to the estate", and an administrator is offered "Open Plugins" instead

### Requirement: The header's place is Rahdar's own

A runtime plugin SHALL NOT contribute to the header's place. A plugin that contributes to it SHALL have its screens refused with that reason; a plugin's `shell.navbar` and `shell.header` contributions SHALL keep rendering.

#### Scenario: A plugin tries to replace the switcher

- **WHEN** an administrator activates a plugin whose web bundle contributes to `shell.context`
- **THEN** the plugin's screens are refused with a reason naming `shell.context`, and the header still shows Rahdar's switcher

#### Scenario: A plugin panel in the sidebar

- **WHEN** an active plugin contributes to `shell.navbar`
- **THEN** its panel renders in the sidebar above the level's views

### Requirement: The palette ranks every match by one score and remembers each level

The command palette SHALL order its matches by one score whatever their kind, keep each view under its sidebar heading, list the recent places of the current level (a cluster's views inside a cluster, the estate's pages elsewhere), show a view's `g` shortcut while single-key shortcuts are on, list a view the operator lacks permission for disabled with the permission it needs, and appear without an opening animation.

#### Scenario: Estate recents

- **WHEN** an operator opened Approvals and then Administration, and opens the palette on the Dashboard
- **THEN** the Recent group lists Administration then Approvals

#### Scenario: A view without permission

- **WHEN** an operator without `cluster:write` on a cluster opens the palette there
- **THEN** the views that need it are listed, disabled, with "Needs the cluster:write permission on this cluster"

#### Scenario: Shortcut hints

- **WHEN** an operator with single-key shortcuts on opens the palette in a cluster
- **THEN** Topology is listed with the keys `g` `t`, and with the shortcuts off no keys are shown

#### Scenario: A better match comes first

- **WHEN** an operator types "sub" in a cluster
- **THEN** Subscriptions, whose label starts with it, is listed before rows that only contain it

### Requirement: The shortcuts list is grouped by level

The shortcuts popover SHALL group its shortcuts by level: everywhere, the open cluster's views under their sidebar headings, and the estate's pages. Inside a cluster it SHALL list only the views that cluster has, and SHALL say how many it does not with a link to Supported features.

#### Scenario: Grouped by level in a cluster

- **WHEN** an operator on a Kafka cluster without a schema registry presses `?`
- **THEN** the list shows Everywhere, this cluster's views under their headings without Schemas, a line saying one view is not on this cluster with a link to Supported features, and the estate's pages

#### Scenario: On the estate

- **WHEN** an operator on the Dashboard presses `?`
- **THEN** the list shows Everywhere, the estate's pages, then every cluster view's letter under "In a cluster"

### Requirement: The sidebar's headings start on its labels' edge

In the sidebar, every group heading SHALL start at the same inline position as the labels of the rows under it, after the icon track, at every zoom and in either scheme. The sidebar's collapse control SHALL be a row of the rows' geometry at its foot, naming its action and shortcut.

#### Scenario: Labels and headings share an edge in the sidebar

- **WHEN** a cluster's sidebar is shown at 100 % and at 200 % zoom, in light and in dark
- **THEN** every group heading starts at the same inline position as the labels of the rows under it

#### Scenario: The collapse row lines up with the rows

- **WHEN** the sidebar is expanded
- **THEN** its foot holds a "Collapse sidebar" row whose icon and label start on the rows' icon and label edges, and on the rail it is an icon named "Expand sidebar"

#### Scenario: A section list keeps its edge

- **WHEN** a cluster's Settings is shown
- **THEN** its group headings and its section labels start at the same inline position

### Requirement: Every shell state is captured in both schemes

Every state of the header, the switcher, the sidebar, the freshness mark and banner, the palette, the shortcuts help, the error pages and the public screens SHALL be captured in light and dark at 1920, 1440 and 1280 px and at 200 % zoom, each passing axe and staying inside its box.

#### Scenario: The sweep covers the shell

- **WHEN** the sweep runs the shell scenes
- **THEN** each state listed in the change's capture matrix has a light and a dark capture at every width with no axe violation and no page overflow
