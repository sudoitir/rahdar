## ADDED Requirements

### Requirement: A node near its memory or store limit raises an alert

The system SHALL offer node load rules that fire when a node's memory, store or temporary store use passes a fraction of its limit, and SHALL seed Store near limit, Memory near limit and Temp store near limit, warning at 80% for 5 minutes, for every ActiveMQ Classic cluster.

#### Scenario: A store fills

- **WHEN** a Classic node's store stays above 80% of its limit for 5 minutes
- **THEN** Store near limit fires for that node

#### Scenario: No limit reported

- **WHEN** a node reports no store limit, or stops answering
- **THEN** the rule neither fires nor resolves for that node, and its evaluation records the measure as unavailable with the reason

### Requirement: Split-brain and Node down cover every system with a pair

The system SHALL seed Split-brain (critical) and Node down for ActiveMQ Classic clusters as for Artemis.

#### Scenario: Two live on Classic

- **WHEN** both nodes of a Classic pair serve
- **THEN** Split-brain fires as critical
