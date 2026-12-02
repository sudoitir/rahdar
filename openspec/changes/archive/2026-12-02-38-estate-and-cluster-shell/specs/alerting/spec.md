## ADDED Requirements

### Requirement: Firing alerts across clusters are listed on one page

The estate SHALL have a read-only Alerts page listing every open firing, newest first, of every cluster on which the viewer may read alerts, filtered as on that cluster's alerts screen, and the installation's firings for a viewer who may read alerts installation-wide. Each row SHALL name its severity in words, its cluster (leading to that cluster's alerts) or the installation, the rule, the subject, the value and its start. A cluster filter and the page SHALL be held in the address.

#### Scenario: Only clusters the viewer may read

- **WHEN** a team member who may read alerts on `prod-eu` only opens the Alerts page while rules fire on `prod-eu` and `prod-us`
- **THEN** only `prod-eu`'s firings are listed

#### Scenario: Rule visibility as on the cluster's screen

- **WHEN** a viewer who may not see a rule's subscriptions opens the Alerts page while that rule fires
- **THEN** that firing is not listed, as it is not on the cluster's alerts screen

#### Scenario: The installation's firings

- **WHEN** an administrator opens the Alerts page while an installation rule fires
- **THEN** the firing is listed with "Installation" in place of a cluster

#### Scenario: Nothing firing

- **WHEN** a viewer opens the Alerts page and nothing fires
- **THEN** the page says that nothing is firing on the clusters they may read

#### Scenario: A cluster filter that matches nothing

- **WHEN** a viewer filters the Alerts page to a cluster with no firing
- **THEN** the page says nothing fires on that cluster and offers to clear the filter

### Requirement: The API lists firing alerts across clusters

`GET /api/v1/alerts/firing` SHALL return the same list as the Alerts page, paged and optionally narrowed to one cluster, and `GET /api/v1/alerts/firing/counts` SHALL return the per-cluster open-firing counts. A caller who may read alerts on no cluster and not installation-wide SHALL be refused with 403, and a list narrowed to a cluster the caller may not read alerts on, registered or not, SHALL be refused as not found, as that cluster's own alerts screen refuses it, never answered as empty.

#### Scenario: No permission anywhere

- **WHEN** a user who may read alerts nowhere requests `GET /api/v1/alerts/firing`
- **THEN** the request is refused with 403, and the Alerts page says which permission is needed

## MODIFIED Requirements

### Requirement: The alerts screen shows current firings, history, and rule management

The system SHALL provide a screen listing currently firing alerts for a cluster, a
browsable history of past firings and resolutions, and management of rules and their
channel bindings. Firing alerts SHALL also be reflected as an indicator on the
affected node in the cluster's topology view, as a count visible outside the
current cluster's view that leads to the estate's Alerts page, and as a count on the estate's Alerts entry.

#### Scenario: A firing alert appears on the topology graph

- **WHEN** a state-condition rule scoped to a node is firing
- **THEN** that node's topology graph representation shows a firing indicator

#### Scenario: An operator sees firing counts while viewing another cluster

- **WHEN** an operator is viewing a cluster other than the one with active firings
- **THEN** a firing count for the other cluster is still visible somewhere in the
  application shell, and choosing it opens the estate's Alerts page
