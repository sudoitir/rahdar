## ADDED Requirements

### Requirement: The Dashboard states its freshness and each cluster's
The Dashboard SHALL state when its data was last updated. Each cluster row SHALL state whether its figures are live, stale (with their age) or unavailable (with the reason). The Dashboard SHALL pause refreshing while the tab is hidden, and SHALL refresh when it is shown again.

#### Scenario: The page's own age
- **WHEN** the Dashboard has been open for a while
- **THEN** it states how long ago its data was updated

#### Scenario: A hidden tab does not poll
- **WHEN** the Dashboard's tab is hidden
- **THEN** no overview request is made until it is shown again
