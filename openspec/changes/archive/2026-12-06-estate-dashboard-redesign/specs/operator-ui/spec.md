## MODIFIED Requirements

### Requirement: The Dashboard's layout and states
The Dashboard SHALL show, in order: a toolbar (range, freshness, find), attention, totals, the estate over time, clusters by system, top backlogs with stalled subscriptions, and recent changes, each panel with one chrome. A healthy estate SHALL read near-monochrome. It has loading (at final geometry), empty, error-with-retry and partial states. A refresh SHALL NOT animate; under reduced motion nothing SHALL move. Range and filters live in the address.

#### Scenario: An error with retry
- **WHEN** the overview request fails
- **THEN** the Dashboard states the cause and offers to retry, and shows no figure as zero

#### Scenario: A refresh does not move the page
- **WHEN** the Dashboard refreshes while an operator reads it
- **THEN** the figures change in place, with no animation and no change in scroll position

#### Scenario: History fails alone
- **WHEN** the history request fails while the overview succeeds
- **THEN** the charts show the error with a retry and every other panel keeps its figures

#### Scenario: No layout shift on load
- **WHEN** the Dashboard finishes loading a healthy estate
- **THEN** nothing on the page changes size or position

#### Scenario: A new finding is announced, not animated
- **WHEN** a refresh adds an attention entry
- **THEN** the entry appears without animation and is announced politely
