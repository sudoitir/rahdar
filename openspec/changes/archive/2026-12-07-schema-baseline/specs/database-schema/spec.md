## ADDED Requirements

### Requirement: Every release upgrades the database in place
Rahdar SHALL upgrade a database created by any release since the baseline release to the current schema on startup,
without data loss and without asking the operator to recreate it. A released changeset SHALL never be edited; a
schema change SHALL be a new changeset.

#### Scenario: An operator upgrades
- **WHEN** an operator starts a new release on a database created by an earlier release since the baseline
- **THEN** the schema is migrated in place and equals the schema of a fresh install

#### Scenario: A released changeset is edited
- **WHEN** a pull request changes a changeset that a release since the baseline shipped
- **THEN** CI fails and names the file

### Requirement: A schema change is safe for a rolling upgrade
A schema change SHALL keep the previous release working on the new schema, so replicas can be replaced one at a
time. A change that removes, renames or retypes what the previous release uses SHALL wait for a later release and be
marked as a contract change naming the release in which the old code stopped using it.

#### Scenario: The previous release runs on the new schema
- **WHEN** the newest release starts on a database upgraded by the pull request
- **THEN** it starts and validates its mapping

#### Scenario: An unsafe change is written
- **WHEN** a new changeset drops or renames a column, changes a type, adds a NOT NULL column without a default, builds
  an index without CONCURRENTLY, or adds a constraint without NOT VALID
- **THEN** the changeset lint fails and names the changeset and the rule, unless the change is a marked contract
