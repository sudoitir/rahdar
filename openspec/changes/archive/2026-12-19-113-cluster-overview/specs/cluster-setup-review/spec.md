## ADDED Requirements

### Requirement: Open findings are among the cluster's attention items

Each open finding of a cluster's latest review that is not accepted as a known risk, and whose severity is critical or warning, SHALL be an attention item on the cluster's Overview, with its title, severity in words, what it costs, when it was first found and a link to the setup review. An accepted finding SHALL NOT be an attention item.

#### Scenario: A critical finding needs attention

- **WHEN** the latest review of an Artemis cluster finds a single replication pair on quorum voting
- **THEN** the cluster's Overview lists it under Needs attention as critical, with a link to the setup review

#### Scenario: An accepted risk does not

- **WHEN** an operator accepts that finding as a known risk
- **THEN** it is no longer among the cluster's attention items

#### Scenario: Not reviewed yet

- **WHEN** a cluster that has the setup review has not been reviewed yet
- **THEN** the Overview lists no finding from it and states that the setup review has not run yet

### Requirement: The setup review page heads with the shared summary

The setup review page SHALL open with the same health summary part the Overview uses, stating the open findings by severity in words, when the review ran, how many nodes it read, and what it could not see.

#### Scenario: Open findings in the summary

- **WHEN** an operator opens the setup review of a cluster with 3 critical and 2 warning findings open
- **THEN** the summary reads "3 critical, 2 warnings open" with the time of the review and the nodes read

#### Scenario: Nothing open

- **WHEN** no finding is open
- **THEN** the summary reads "No open findings" with no colour
