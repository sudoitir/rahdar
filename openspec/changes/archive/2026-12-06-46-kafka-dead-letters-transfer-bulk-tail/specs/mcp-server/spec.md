## ADDED Requirements

### Requirement: copy_records previews by default and executes by plan hash

The MCP tool `copy_records` SHALL return the preview when `dryRun` is true or omitted, and SHALL execute only with the preview's `planHash`, under the same permissions, gate and audit as the REST route.

#### Scenario: Default is a dry run

- **WHEN** the tool is called without dryRun
- **THEN** it returns the preview and a planHash and copies nothing

#### Scenario: Execute needs the hash

- **WHEN** the tool is called with dryRun false and no planHash
- **THEN** it is refused

#### Scenario: Gated

- **WHEN** a policy selects `transfer.execute`
- **THEN** the tool returns the held request
