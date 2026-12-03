## ADDED Requirements

### Requirement: A record is produced through an MCP tool like the screen
The MCP server SHALL offer, for Kafka clusters only, a tool that previews and produces a record. Called without an etag it SHALL return the preview and its etag and write nothing; called with that etag it SHALL produce under `message:produce`, held by the approval gate and audited like the screen. The message send tool SHALL refuse a Kafka topic, naming the produce tool.

#### Scenario: An assistant produces a record
- **WHEN** an assistant calls the produce tool without an etag
- **THEN** it receives the preview and its etag and nothing is written, and a second call with that etag produces the record through the same gate and audit as the screen

#### Scenario: Produce without the permission
- **WHEN** an assistant acting for a user without `message:produce` calls the produce tool
- **THEN** the call is refused naming `message:produce`, and nothing is previewed or held

### Requirement: The browse tool filters a log
The MCP browse tool SHALL accept a filter in the SQL WHERE dialect on a partitioned log, with the screen's scan cap and masked-field refusal, and SHALL return what it scanned.

#### Scenario: An assistant filters a topic
- **WHEN** an assistant browses a Kafka topic with a filter
- **THEN** it receives the matching records and the scanned offsets, and whether more may match
