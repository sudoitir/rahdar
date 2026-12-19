## MODIFIED Requirements

### Requirement: A view is listed by what the cluster's system declares

A navigation item MAY name a `view` instead of a `system`. It SHALL be listed for a cluster whose payload `views` contains that id, at an unchanged route. Dead letters and Transfers SHALL be listed for Artemis and Kafka and not for RabbitMQ. Not-applicable capabilities SHALL show "Not applicable" with their reason. Overview SHALL be listed first under Observe for every system, at the cluster's own address.

#### Scenario: Kafka lists the views

- **WHEN** the open cluster is Kafka
- **THEN** Dead letters and Transfers are listed

#### Scenario: RabbitMQ does not

- **WHEN** the open cluster is RabbitMQ
- **THEN** they are not listed

#### Scenario: Not applicable row

- **WHEN** the capability ledger is open on Kafka
- **THEN** Routing shows "Not applicable" and its reason

#### Scenario: Overview is first on every system

- **WHEN** the open cluster is Artemis, Kafka, RabbitMQ or ActiveMQ Classic
- **THEN** Overview is the first entry under Observe, and it is the current entry at the cluster's address

## ADDED Requirements

### Requirement: A cluster's health and attention read the same on every page that shows them

Every page that states a cluster's health verdict, what needs attention or a set of key figures SHALL use the same shared parts, so a verdict, an attention item and a figure read the same words, order and states wherever they appear. The cluster's header SHALL NOT repeat a health notice on a page that shows the health summary.

#### Scenario: Topology and Overview agree

- **WHEN** an operator reads a degraded cluster's Overview and then its Topology
- **THEN** both state the verdict, the nodes that answered and the causes in the same words and layout

#### Scenario: No repeated notice

- **WHEN** an operator opens the Overview or Topology of a degraded cluster
- **THEN** the degraded notice above the page is not shown, and the health summary carries the same causes and action

#### Scenario: The notice stays elsewhere

- **WHEN** an operator opens the Subscriptions view of a degraded cluster
- **THEN** the degraded notice is shown above the page with its action
