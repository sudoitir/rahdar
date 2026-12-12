## MODIFIED Requirements

### Requirement: The surface publishes what the caller can see and do

The system SHALL expose, as read-only context requiring no arguments, the catalogue of
clusters the caller may see, what the caller's own credential is permitted to do, and per
cluster its topology and its feature ledger.

Where a feature is unavailable because the cluster cannot do it, the published ledger
SHALL say so explicitly with the reason and the remedy, including the exact configuration
needed to enable it. A feature SHALL NEVER be silently absent. A tool that acts through an
unavailable feature SHALL fail with the same reason.

#### Scenario: The catalogue is filtered to the caller

- **WHEN** the cluster catalogue is read with a token granted on one cluster
- **THEN** only that cluster appears

#### Scenario: Missing broker capability is stated with its remedy

- **WHEN** the feature ledger is read for a cluster that cannot do a feature
- **THEN** that feature is reported unavailable together with the remedy that would enable it

#### Scenario: A tool acts through an unavailable feature

- **WHEN** a tool changes something through a feature that is unavailable for the cluster
- **THEN** it fails with the feature's reason
