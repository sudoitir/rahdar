## ADDED Requirements

### Requirement: The estate has its own sidebar

Every page that is not about one cluster SHALL show the estate sidebar, and every page of a cluster that cluster's sidebar; an entry SHALL belong to one of them, never both. The estate's headings SHALL be, in order: Overview (Dashboard, Clusters, Alerts), Messaging, Activity (Inbox, Approvals), Plugins, Administration (Administration, Settings). A heading with no entry SHALL NOT be shown. An entry needing a global permission the viewer lacks SHALL stay listed, disabled, naming it.

#### Scenario: The estate's entries

- **WHEN** an administrator opens the Inbox
- **THEN** the sidebar lists Overview (Dashboard, Clusters, Alerts), Activity (Inbox, Approvals) and Administration (Administration, Settings), with Inbox marked as the current page, and no heading without an entry

#### Scenario: A cluster's sidebar holds only that cluster

- **WHEN** an operator opens a cluster's Subscriptions view
- **THEN** the sidebar lists that cluster's views and none of the estate's entries

#### Scenario: An entry the viewer may not open

- **WHEN** an operator without `settings:read` opens the Dashboard
- **THEN** Settings is listed, disabled, and its reason names `settings:read`

### Requirement: The estate is reached from anywhere

Both sidebars SHALL start with the cluster switcher, reading "All clusters" outside a cluster, and SHALL collapse to the same icon rail. With one cluster the estate SHALL still render and SHALL NOT redirect into it. `g e` SHALL open the estate from any page, and a cluster's Events view SHALL be `g v`. On an estate page `g` and an entry's letter SHALL open it. The command palette SHALL list the estate's entries on every page.

#### Scenario: One cluster

- **WHEN** an operator with one registered cluster opens the Dashboard
- **THEN** the Dashboard is shown with the estate sidebar, and the address stays on the Dashboard

#### Scenario: Back to the estate from a cluster

- **WHEN** an operator on a cluster's Topology presses `g` then `e`
- **THEN** the Dashboard opens with the estate sidebar

#### Scenario: All clusters in the switcher

- **WHEN** an operator inside a cluster chooses "All clusters" in the cluster switcher
- **THEN** the Dashboard opens

#### Scenario: The rail at the estate

- **WHEN** an operator collapses the sidebar on the Dashboard
- **THEN** the estate entries show as icons with their names available to the keyboard and a screen reader

### Requirement: A cluster's Settings holds only that cluster

A cluster's Settings page SHALL be listed among that cluster's views and SHALL hold only what is about that cluster: its connection, its connection capabilities, its system's per-cluster sections (such as Artemis's message index), sections plugins contribute for a cluster, and, last, Remove cluster. It SHALL hold no Rahdar-wide category. Each section SHALL gate its own controls by the permission it needs on that cluster.

#### Scenario: What a cluster's Settings lists

- **WHEN** an operator opens the Settings of an Artemis cluster
- **THEN** it lists Connection, Connection capabilities and Message index under This cluster, sections plugins contributed under Plugins, and Remove cluster last, and no Rahdar category

#### Scenario: Another system

- **WHEN** an operator opens the Settings of a Kafka cluster
- **THEN** Message index is not listed

### Requirement: Installation settings are an estate page

Settings SHALL be an estate page listed under Administration, for those who hold `settings:read`. It SHALL list its sections in a vertical list under Rahdar (one per settings category, and installation-wide sections such as notification channels), then Plugins (plugin categories and sections). It SHALL list nothing about one cluster. Display preferences SHALL be on the Account page; encryption keys and Rahdar's health under Administration.

#### Scenario: Settings is not a cluster's

- **WHEN** an operator opens Settings from the estate sidebar while three clusters are registered
- **THEN** the page lists Rahdar's categories and plugin categories, and no cluster's connection, capabilities or removal

### Requirement: Settings are found by search and held in the address

Each category SHALL be edited as a form whose inputs fit each setting's kind, and a modified setting SHALL show its default and offer a reset. One search SHALL find settings across all categories, and a filter SHALL show only modified settings. The open section and the search SHALL be held in the address.

#### Scenario: The open tab survives a reload

- **WHEN** an operator opens the Broker credentials tab and reloads the page
- **THEN** the Broker credentials tab is open

#### Scenario: Search across categories

- **WHEN** an operator searches for "retention"
- **THEN** only categories with a matching setting are listed, with their match counts

### Requirement: Settings edits form one draft

Edits SHALL form one draft across categories, with a marker on each category holding unsaved changes, and leaving with unsaved changes SHALL ask first. The draft SHALL apply in one step when no approval is needed; otherwise it SHALL be reviewed first as current and new values. Enter in a field SHALL open the review. A change waiting for approval SHALL show beside its setting with its requester, its age and a way to cancel it.

#### Scenario: Change needs approval

- **WHEN** a team member edits two settings and a provider would hold the change
- **THEN** the primary action reads "Request approval", and submitting shows both changes as pending beside their settings

#### Scenario: Enter in a field reviews the draft

- **WHEN** an operator edits a setting and presses Enter in its field
- **THEN** the review of the whole draft opens, and nothing is applied until it is confirmed

#### Scenario: Leaving with unsaved edits

- **WHEN** an operator with unsaved edits navigates away
- **THEN** Rahdar asks before discarding them

### Requirement: A settings section list is keyboard operable and guards unsaved input

On the estate's Settings and a cluster's Settings, the section list SHALL be operable from the keyboard, and changing section SHALL move focus to the opened section. A section contributed by a plugin SHALL be listed under Plugins. A section whose form holds unsaved input SHALL be marked Unsaved, and changing section away from it SHALL ask before discarding that input.

#### Scenario: The tabs are keyboard operable

- **WHEN** focus is on the tab list and the operator presses the down arrow and Enter
- **THEN** the next tab opens and focus moves to its heading

#### Scenario: Unsaved connection edits survive a stray tab change

- **WHEN** an operator has edited a cluster's connection form on that cluster's Settings and opens another of its tabs
- **THEN** Rahdar asks whether to discard the edits, and staying keeps them

## MODIFIED Requirements

### Requirement: The console states where the operator is

Every page SHALL carry a document title naming the open resource where there is one, the
view, the cluster where there is one, and the product. Every page SHALL show a breadcrumb that starts at Estate: on a cluster's page the estate, the cluster, the view's group, the view and the open resource; on an estate page the estate, the entry's group and the page. Estate SHALL link to the Dashboard. The last crumb SHALL be marked as the current page.

#### Scenario: A tab says what it holds

- **WHEN** an operator opens the subscription `orders` on the Subscriptions view of cluster `prod-eu`
- **THEN** the document title reads `orders · Subscriptions · prod-eu · <product>`

#### Scenario: The breadcrumb in a cluster

- **WHEN** an operator opens the Subscriptions view of cluster `prod-eu`
- **THEN** the breadcrumb reads Estate › prod-eu › Resources › Subscriptions, and Estate leads to the Dashboard

#### Scenario: The breadcrumb at the estate

- **WHEN** an operator opens Approvals
- **THEN** the breadcrumb reads Estate › Activity › Approvals, with Approvals as the current page

### Requirement: Switching cluster keeps the current view

Choosing another cluster SHALL open the same view on that cluster, without the current
view's filters and open resource. Choosing a cluster from an estate page SHALL open the view and filters the operator last left on that cluster, or its first view when there is none.

#### Scenario: Comparing subscriptions across clusters

- **WHEN** an operator on the Subscriptions view of `prod-eu` chooses `prod-us`
- **THEN** the Subscriptions view of `prod-us` opens

#### Scenario: Returning to a cluster from the estate

- **WHEN** an operator filtered `prod-eu`'s Subscriptions, opened Administration, and chooses `prod-eu` in the switcher
- **THEN** `prod-eu`'s Subscriptions open with that filter

## REMOVED Requirements

### Requirement: Settings is presented as grouped tabs

**Reason**: Settings is installation-wide and moves to the estate; a cluster keeps only its own sections (ADR-0235). The requirement is split into the four "Installation settings…", "Settings are found…", "Settings edits form one draft" and "A settings section list…" requirements, and "A cluster's Settings holds only that cluster".

**Migration**: Open Settings from the estate sidebar's Administration heading, or `/settings`; a cluster's connection, capabilities and removal stay on that cluster's Settings.

### Requirement: Pages outside a cluster have no sidebar and lead back

**Reason**: The estate is a level of its own with its own sidebar (ADR-0235), so a page outside a cluster has navigation and a breadcrumb instead of a single line back.

**Migration**: Use the estate sidebar, the breadcrumb's Estate and cluster crumbs, the cluster switcher (which returns to the view last left on a cluster), or `g e`.
