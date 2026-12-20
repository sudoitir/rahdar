## ADDED Requirements

### Requirement: Dashboard panels line up

Panels in one Dashboard row SHALL share its height and grid, panel headers SHALL be one height, and the filter bar's
controls SHALL share one height and one label line.

#### Scenario: A wide window

- **WHEN** the Dashboard is opened at 1920 px
- **THEN** Top backlogs, Stalled subscriptions and Recent changes sit in one row of equal height

#### Scenario: The filter bar

- **WHEN** the Clusters by system panel is shown
- **THEN** System, Environment, Health and View each have a visible label on one line and controls of one height

### Requirement: Charts read like a monitoring tool

The Over time charts SHALL show compact ticks without units or "≈", the unit once as an axis caption, the legend under
the plot, equal panel heights, and their notes inside the panel.

#### Scenario: Low throughput

- **WHEN** throughput is 0.3 messages per second
- **THEN** the ticks read like "0.3" on one line and the caption reads "Messages per second"

#### Scenario: Estimated backlog

- **WHEN** the backlog includes Kafka lag
- **THEN** the caption reads "Messages, estimated" and no tick carries "≈"

### Requirement: Inline actions share one style

Disclosure toggles and panel links on the Dashboard SHALL share one underlined link style.

#### Scenario: Chart footer

- **WHEN** an operator looks at a chart's footer
- **THEN** "Which clusters were left out" and "Show this window as a table" look like the panel's "Open …" link
