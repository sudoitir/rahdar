## MODIFIED Requirements

### Requirement: Dead-letter and expiry addresses are discovered from broker settings

The system SHALL determine a cluster's dead-letter and expiry addresses by reading the broker's address settings (`getAddressSettingsAsJSON`) on the scrape's discovery tier, never by matching names against a pattern, and SHALL keep the last addresses read. The DLQ view and the estate overview SHALL read those kept addresses without reading the broker. When the settings have never been read, the view SHALL say so rather than guess from names.

#### Scenario: Addresses come from settings

- **WHEN** the DLQ view is opened for a cluster whose address settings define a dead-letter address
- **THEN** that address and its queues are listed

#### Scenario: Unreadable settings are stated, not guessed

- **WHEN** the broker's address settings have never been read
- **THEN** the view reports that the dead-letter configuration is unavailable and lists nothing inferred from names

#### Scenario: Opening the view does not read the broker

- **WHEN** the DLQ view is opened
- **THEN** its addresses come from the last discovery read, and no settings read is sent to a broker
