## ADDED Requirements

### Requirement: Producing a record uses its own permission
Producing a record to a partitioned log SHALL require `message:produce`, a catalogue entry at resource scope with a description. `message:send` SHALL NOT imply it. The built-in operator and administrator roles SHALL hold it, and the viewer SHALL NOT.

#### Scenario: Send does not imply produce
- **WHEN** a role holds `message:send` and not `message:produce`, and a caller with that role previews a record
- **THEN** the preview is refused naming `message:produce`
