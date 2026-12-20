## ADDED Requirements

### Requirement: A queue without a destination is handled by its own name

Delete, list, detail and their dry runs SHALL handle a queue whose kind has no parent destination by its own id, and
SHALL never show `destination=null`. A missing name SHALL be refused 400, never a server error.

#### Scenario: Dry-run delete of a Classic queue

- **WHEN** a client previews deleting `activemq.queue/orders`
- **THEN** the preview names the queue and its message count

#### Scenario: Listing Classic queues

- **WHEN** a client lists subscriptions on a Classic cluster
- **THEN** no row has a destination and no summary contains "destination=null"

### Requirement: Create sends the attributes the system accepts

Creating a destination or subscription SHALL send the driver only the attributes the cluster's system accepts, and a
dry run SHALL say what the apply would do.

#### Scenario: Classic topic

- **WHEN** a client creates `activemq.topic/audit`
- **THEN** the driver receives only the durable attribute and the topic is created

#### Scenario: Classic queue without a destination

- **WHEN** a client creates `activemq.queue/jobs` with no destination
- **THEN** the queue is created

#### Scenario: An attribute Classic does not take

- **WHEN** a client sends `routingTypes` for a Classic topic
- **THEN** the request is refused 400 naming the attribute, and the dry run says the same

### Requirement: Lifecycle actions follow the kind's verbs

Pause, resume, update and reset SHALL be offered only for a kind that has the verb, and their dry run SHALL ask the
driver and refuse `unsupported-on-kind` when the kind cannot.

#### Scenario: Pausing a Classic queue

- **WHEN** a client previews pausing a Classic queue
- **THEN** the preview is refused `unsupported-on-kind`, and the UI offers no Pause on that queue
