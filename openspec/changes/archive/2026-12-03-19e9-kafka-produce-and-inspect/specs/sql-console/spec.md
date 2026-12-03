## MODIFIED Requirements

### Requirement: A predicate cannot reveal a masked value

For a caller without clear access on the target cluster, the system SHALL refuse a query whose predicate references a header, a property or a record key the content policy classifies for any target destination, and the refusal SHALL name the field. Body and key predicates for such a caller SHALL be evaluated over the governed content. The same WHERE dialect, with the same refusal, SHALL filter a partitioned log's browse and tail, where it also offers the `key`, `partition` and `offset` columns.

#### Scenario: A predicate on a classified property is refused

- **WHEN** a user without clear access runs a query with a predicate on property `customerEmail`, which a rule classifies
- **THEN** the query is refused before execution with a reason naming `customerEmail`

#### Scenario: A body search does not match a masked value

- **WHEN** a user without clear access searches bodies for a card number that appears in a message
- **THEN** the message does not match, because the predicate is evaluated over the masked body

#### Scenario: A browse filter on a classified property is refused

- **WHEN** a user without clear access filters a topic's browse on property `customerEmail`, which a rule classifies
- **THEN** the browse is refused with a reason naming `customerEmail`, and no record is read
