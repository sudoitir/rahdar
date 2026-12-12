## MODIFIED Requirements

### Requirement: A feature declares what it contributes

Every feature SHALL declare a stable identifier, a human title, the contract version it was built against, the features it requires, and the permissions, operational settings, stream topics, agent-surface tools and cluster features it contributes. A cluster feature SHALL declare its id, label, group, whether it reads or writes, and what the cluster must have for it. The installation's catalogue of permissions, settings, topics, tools and cluster features SHALL be assembled from these declarations and from nowhere else. A plugin's cluster feature ids SHALL be inside its own namespace.

#### Scenario: Declarations assemble the catalogue

- **WHEN** the installation starts with a set of enabled features
- **THEN** the permission catalogue, settings registry, recognised stream topics, agent tool catalogue and cluster feature catalogue each contain exactly the entries those features declare

#### Scenario: Two features cannot claim the same contribution

- **WHEN** two features declare the same permission, setting key, topic, tool name or cluster feature id
- **THEN** the build fails verification before the installation can be packaged

#### Scenario: A disabled feature declares no cluster feature

- **WHEN** an optional feature is disabled at startup
- **THEN** none of its cluster features appears in any ledger
