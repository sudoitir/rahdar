## ADDED Requirements

### Requirement: The estate overview and find show only what the caller may see
The estate overview and find SHALL include only the clusters the caller may see, and in each only the subscriptions and destinations the caller may read; totals, top lists and stalled subscriptions SHALL count only those. A cluster the caller may not see SHALL NOT be named in either response. What is computed for one caller SHALL NOT be served to another with different access.

#### Scenario: A user granted one cluster
- **WHEN** a user granted one cluster of three opens the Dashboard
- **THEN** the overview lists only that cluster, its totals count only that cluster, and no attention entry names the others

#### Scenario: Find does not reveal an ungranted cluster
- **WHEN** a user searches for a name that exists only on a cluster they may not see
- **THEN** find returns no result and does not state that one was withheld

#### Scenario: A restricted caller first, an administrator next
- **WHEN** a user granted one cluster opens the Dashboard and an administrator opens it a moment later
- **THEN** the administrator sees every cluster with full figures, and the first user saw only theirs

### Requirement: Estate signals follow their own permissions
On the estate overview, a firing-alert count SHALL be given only where the caller holds `alert:read`, a held operation only when the caller may decide it, and a cluster's rate sparkline only to a caller who reads every subscription of that cluster; otherwise it SHALL be withheld with a reason.

#### Scenario: No alert permission
- **WHEN** a user without `alert:read` on a cluster opens the Dashboard
- **THEN** that cluster's alert figure reads as withheld, not 0, and no alert entry names it

#### Scenario: A partial reader's totals
- **WHEN** a team member may read two of a cluster's ten subscriptions
- **THEN** the cluster's backlog counts only those two, and its sparkline is withheld with a reason
