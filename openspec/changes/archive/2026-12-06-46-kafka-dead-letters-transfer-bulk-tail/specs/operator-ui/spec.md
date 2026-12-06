## ADDED Requirements

### Requirement: A view is listed by what the cluster's system declares

A navigation item MAY name a `view` instead of a `system`. It SHALL be listed for a cluster whose payload `views` contains that id, at an unchanged route. Dead letters and Transfers SHALL be listed for Artemis and Kafka and not for RabbitMQ. Not-applicable capabilities SHALL show "Not applicable" with their reason.

#### Scenario: Kafka lists the views

- **WHEN** the open cluster is Kafka
- **THEN** Dead letters and Transfers are listed

#### Scenario: RabbitMQ does not

- **WHEN** the open cluster is RabbitMQ
- **THEN** they are not listed

#### Scenario: Not applicable row

- **WHEN** the capability ledger is open on Kafka
- **THEN** Routing shows "Not applicable" and its reason
