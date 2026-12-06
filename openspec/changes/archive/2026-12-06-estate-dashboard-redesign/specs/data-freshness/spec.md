## MODIFIED Requirements

### Requirement: The Dashboard states its freshness and each cluster's
The Dashboard SHALL state when its data was last updated and how many clusters are current, stale or unavailable, beside the global freshness indicator and not in place of it. Each cluster SHALL state whether its figures are live, stale (with their age) or unavailable (with the reason). The Dashboard SHALL pause refreshing while the tab is hidden, and SHALL refresh when it is shown again. A failed read SHALL say that the figures shown are from the last good read.

#### Scenario: The page's own age
- **WHEN** the Dashboard has been open for a while
- **THEN** it states how long ago its data was updated

#### Scenario: A hidden tab does not poll
- **WHEN** the Dashboard's tab is hidden
- **THEN** no overview request is made until it is shown again

#### Scenario: A failed read keeps the last figures
- **WHEN** a refresh fails after an earlier success
- **THEN** the Dashboard says the latest read failed, shows the age of the figures it keeps and offers a retry

#### Scenario: Pause is global
- **WHEN** refreshing is paused
- **THEN** the Dashboard says refreshing is paused and neither request refetches
