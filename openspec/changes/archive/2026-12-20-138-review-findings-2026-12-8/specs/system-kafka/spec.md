## ADDED Requirements

### Requirement: A missing Kafka ACL is a permission state

When Kafka refuses the account an ACL, ACLs, Replication and Partitions SHALL show which ACL is needed and the command
that grants it, not an error. Partitions and Replication SHALL still list partitions and mark what could not be read.

#### Scenario: ACLs without Describe on the cluster

- **WHEN** an account without Describe on the cluster opens Configuration, ACLs
- **THEN** the page says "Kafka does not let this account list ACLs" and names Describe on the cluster resource

#### Scenario: Partitions without log dirs

- **WHEN** the same account opens a topic's Partitions
- **THEN** partitions are listed, Size and Lag read "Not readable", and a notice names the ACL

#### Scenario: Replication without reassignments

- **WHEN** the same account opens Replication
- **THEN** under-replicated partitions are listed and a notice says moves in progress cannot be read, naming the ACL

#### Scenario: Another failure

- **WHEN** the cluster does not answer
- **THEN** the page shows the unreachable error, not the permission state
