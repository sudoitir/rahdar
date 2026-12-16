## ADDED Requirements

### Requirement: One add-a-cluster flow serves every loaded system

The system SHALL register a cluster of any loaded system through one form: the system picker, then identity, the system's endpoints, credentials and TLS. Check SHALL show, before anything is saved, each node's reach and role and which features will be available, unavailable with their reasons, or unknown.

#### Scenario: Check previews the features

- **WHEN** an operator checks an ActiveMQ Classic connection
- **THEN** the response lists each node's reach and whether it serves, and the features with their verdicts, and nothing is stored

#### Scenario: The same form for every system

- **WHEN** an operator picks Kafka, RabbitMQ, Artemis or ActiveMQ Classic
- **THEN** the same form shows, with only the endpoints section particular to the system

#### Scenario: No permission

- **WHEN** a user without `clusters:write` opens the page
- **THEN** Save is shown disabled with the reason, and the server refuses a request

### Requirement: A shared-store pair with two live brokers is not registered

The system SHALL refuse to register an ActiveMQ Classic cluster whose check found two serving nodes, with the problem `two-serving-nodes`.

#### Scenario: Two live at registration

- **WHEN** both declared nodes serve
- **THEN** Check reports the failure `two-serving`, and Save is refused
