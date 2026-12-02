## ADDED Requirements

### Requirement: A cluster is registered from the estate's Clusters page

Registering a cluster SHALL start from the estate's Clusters page, whose primary action opens the registration page; an empty estate's Dashboard SHALL offer the same. A cluster's Settings SHALL NOT offer to register another cluster. An operator without the permission to register SHALL see the action disabled with the permission it needs.

#### Scenario: Registering from Clusters

- **WHEN** an administrator chooses Register cluster on the Clusters page
- **THEN** the registration page opens, and the new cluster is listed on Clusters once registered

#### Scenario: Without the permission

- **WHEN** an operator without the permission to register opens the Clusters page
- **THEN** Register cluster is disabled and names the permission it needs
