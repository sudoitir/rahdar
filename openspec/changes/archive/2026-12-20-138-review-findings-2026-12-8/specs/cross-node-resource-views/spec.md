## ADDED Requirements

### Requirement: Artemis and Classic destinations can be created from the Destinations page

The Destinations page of an Artemis or Classic cluster SHALL offer creating a destination: a name and routing types
on Artemis, a topic name on Classic. It SHALL be previewed, then confirmed, and audited. It SHALL be hidden when the
cluster cannot manage destinations and disabled with its reason when the user lacks `destination:create`.

#### Scenario: Creating an Artemis address

- **WHEN** an operator with `destination:create` previews `orders.created` with routing type multicast and confirms
- **THEN** the address exists with routing type multicast and a success is announced

#### Scenario: Creating a Classic topic

- **WHEN** an operator creates the topic `audit.events` on a Classic cluster
- **THEN** the topic exists and is durable

#### Scenario: No permission

- **WHEN** a user without `destination:create` opens Destinations
- **THEN** "New destination" is visible, disabled, and says "Creating a destination needs the destination:create permission."

#### Scenario: The cluster cannot manage destinations

- **WHEN** `destinations.manage` is unavailable on the cluster
- **THEN** no create button is shown, and Supported features lists the reason

#### Scenario: A name with a space

- **WHEN** an operator enters `orders created` and leaves the field
- **THEN** the field says "A name has no spaces." and nothing is sent

#### Scenario: The broker refuses

- **WHEN** the broker refuses the create
- **THEN** the dialog shows the cause and next step, stays open, and nothing is created

### Requirement: Classic Destinations says where queues are

A Destinations page with one destination kind SHALL say how many brokers it reads and SHALL name the cluster's
subscription kinds with a link to Subscriptions; the Subscriptions page SHALL link back.

#### Scenario: Classic topics page

- **WHEN** an operator opens Destinations on a two-broker Classic cluster
- **THEN** it reads "Topics on this cluster, read live from its 2 brokers. Queues and Durable subscriptions are listed under Subscriptions." with a working link
