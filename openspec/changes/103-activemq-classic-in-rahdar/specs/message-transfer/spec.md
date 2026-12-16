## ADDED Requirements

### Requirement: A Classic backlog transfers to an Artemis queue

The system SHALL transfer messages from an ActiveMQ Classic queue to an Artemis queue on another cluster, with the estimate of the preview and a result for every message.

#### Scenario: Draining a queue

- **WHEN** an operator moves all messages of a Classic queue to an Artemis queue
- **THEN** the preview gives the exact count and projected bytes, and the run reports each message's outcome and ends with the Classic queue empty
