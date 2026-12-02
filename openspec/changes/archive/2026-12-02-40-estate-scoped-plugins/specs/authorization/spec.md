## ADDED Requirements

### Requirement: An operation naming several clusters is checked on each before anything runs

An operation that names several clusters, each with the permission it needs there, SHALL be checked on every one of them before anything is done, and visibility SHALL be checked everywhere before any permission. A cluster the caller may not use SHALL be answered as one that does not exist; when several are named the answer SHALL NOT say which. Every refusal SHALL be recorded naming the cluster and the permission.

#### Scenario: One denied cluster refuses the whole operation

- **WHEN** a caller holding `message:browse` on cluster A but not on cluster B asks for an operation needing it on both
- **THEN** the operation is refused before anything is done, the answer names neither cluster, and the refusal records cluster B

#### Scenario: One cluster answers as today

- **WHEN** the operation names a single cluster the caller holds nothing on
- **THEN** the answer is the not-found that names that cluster, exactly as a one-cluster operation answers

#### Scenario: A readable queue without the permission names it

- **WHEN** the caller may read queue `orders` on cluster A and lacks `message:send` on it, and every cluster named is otherwise allowed
- **THEN** the operation is refused naming `message:send` and `orders`
