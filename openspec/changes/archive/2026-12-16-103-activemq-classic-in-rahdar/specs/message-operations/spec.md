## ADDED Requirements

### Requirement: A message id is an opaque string

The system SHALL treat a message id as an opaque string in every API, MCP tool and screen, as its system gives it.

#### Scenario: A Classic message id

- **WHEN** an operator deletes the Classic message `ID:host-1234-1:1:1:1:7`
- **THEN** that message, and only it, is deleted, and the audit names the id
