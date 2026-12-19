## MODIFIED Requirements

### Requirement: A metric view leads with the current values

The system SHALL present, above the charts, the current value of each metric the view
covers, together with how it moved across the displayed window. Values SHALL be rendered
with tabular figures and SHALL carry their unit. The current values SHALL be presented
through the same figure band the cluster's Overview uses, so a figure reads the same on both.

The data behind the displayed window SHALL additionally be available as a table, so that
the view is usable without reading a rendered plot.

#### Scenario: The headline values are readable without a chart

- **WHEN** an operator opens a metric view
- **THEN** the current depth, ingress rate, egress rate and consumer count are stated as
  values, each with its unit

#### Scenario: A value with no current sample is stated, not blank

- **WHEN** a metric has no sample recent enough to state a current value
- **THEN** the view says so rather than rendering an empty or zero value

#### Scenario: The window is available as a table

- **WHEN** an operator chooses the tabular presentation of a metric view
- **THEN** the buckets of the displayed window are presented as rows with their
  timestamps and values

#### Scenario: Movement is in words, not colour

- **WHEN** the depth rose across the displayed window
- **THEN** its figure says "up" and by how much, with an arrow and no colour
