## ADDED Requirements

### Requirement: A Classic backlog transfers to an Artemis queue

The system SHALL transfer messages from an ActiveMQ Classic queue to an Artemis queue on another cluster, with the estimate of the preview and a result for every message.

#### Scenario: Draining a queue

- **WHEN** an operator moves all messages of a Classic queue to an Artemis queue, with no filter
- **THEN** the preview gives the exact count and a projected size that it says is an estimate, and the run reports each message's outcome and ends with the Classic queue empty

#### Scenario: A filter past what Classic can page in reports an unknown remainder

- **WHEN** an operator moves the messages that match a filter, and ActiveMQ Classic, which examines only the messages it can page into memory, leaves matching messages behind that the browse cannot count
- **THEN** the run ends partial, shows the number not transferred as unknown with the reason and the remedy (the destination policy's maxPageSize or memoryLimit, or moving without a filter), and never reports zero
