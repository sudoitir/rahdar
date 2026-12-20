## ADDED Requirements

### Requirement: Capture reconcile does not fail on Classic

Capture reconcile SHALL finish on a Classic cluster: it uses the capture extension Classic provides, or skips what the
system does not offer without failing.

#### Scenario: Reconcile on broker-a

- **WHEN** capture reconcile runs on a Classic cluster
- **THEN** no "does not offer this" failure is logged and the cluster's captures are reconciled
