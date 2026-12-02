## MODIFIED Requirements

### Requirement: The estate has its own sidebar

Every page not about one cluster SHALL show the estate sidebar, and every page of a cluster that cluster's sidebar; an entry SHALL belong to one, never both. The estate's headings SHALL be, in order: Overview (Dashboard, Clusters, Alerts), Messaging (Subscriptions), Activity (Inbox, Approvals), Plugins, Administration (Administration, Settings). A heading with no entry SHALL NOT be shown. An entry needing a global permission the viewer lacks SHALL stay listed, disabled, naming it.

#### Scenario: The estate's entries

- **WHEN** an administrator opens the Inbox
- **THEN** the sidebar lists Overview (Dashboard, Clusters, Alerts), Messaging (Subscriptions), Activity (Inbox, Approvals) and Administration (Administration, Settings), with Inbox marked as the current page, and no heading without an entry

#### Scenario: A cluster's sidebar holds only that cluster

- **WHEN** an operator opens a cluster's Subscriptions view
- **THEN** the sidebar lists that cluster's views and none of the estate's entries

#### Scenario: An entry the viewer may not open

- **WHEN** an operator without `settings:read` opens the Dashboard
- **THEN** Settings is listed, disabled, and its reason names `settings:read`

## ADDED Requirements

### Requirement: The Dashboard's layout and states
The Dashboard SHALL show, in order: its freshness and find across clusters, the attention list, the totals, the clusters by system, top backlogs and stalled subscriptions, and recent changes. A healthy estate SHALL read near-monochrome, colour never the only carrier of a state. It SHALL have loading, empty, error-with-retry and partial states. A refresh SHALL NOT animate figures or rows, and under reduced motion nothing SHALL move.

#### Scenario: An error with retry
- **WHEN** the overview request fails
- **THEN** the Dashboard states the cause and offers to retry, and shows no figure as zero

#### Scenario: A refresh does not move the page
- **WHEN** the Dashboard refreshes while an operator reads it
- **THEN** the figures change in place, with no animation and no change in scroll position
