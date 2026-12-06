## MODIFIED Requirements

### Requirement: Bucket resolution is server-clamped to a bounded point count

The system SHALL clamp the requested bucket width so that a query's point count stays
within a fixed maximum, and SHALL widen the bucket rather than reject the request when the
requested width would exceed it. The response SHALL report the bucket width actually used
and SHALL indicate when it differs from what was requested.

#### Scenario: A too-fine request is widened

- **WHEN** a query's requested bucket width would return more than the maximum point count
  for the requested range
- **THEN** the system widens the bucket, returns no more than the maximum number of points,
  and marks the response as adjusted

#### Scenario: The bucket floor matches what is actually sampled

- **WHEN** a query requests a bucket width narrower than the fastest tier that samples
  metrics
- **THEN** the system clamps the bucket width up to that tier's interval, since finer
  buckets would not reflect any additional sampled precision

#### Scenario: The fifteen-minute range is sampled by the minute
- **WHEN** a query asks for the fifteen-minute range
- **THEN** its default bucket is one minute, which is not below the sampling floor, and the response is not marked adjusted

### Requirement: Charts disclose sampling gaps and coverage limits

The system SHALL render a gap in the underlying samples as a gap in the chart, not as an
interpolated line, and SHALL disclose when a shown metric has no persisted history (for
example, request-reply latency, which is a live window only).

A chart's horizontal position SHALL be a function of a sample's timestamp, not of its
position in the returned sequence, so that a stretch of time for which no sample exists
occupies proportional empty space rather than collapsing to nothing. A bucket that is
absent from the response SHALL therefore be as visible as a bucket whose value is
absent.

Tick density and tick format SHALL follow the range being displayed rather than being
fixed, so that a fifteen-minute window and a seven-day window are each legible.

#### Scenario: A cold subject shows a gap, not a flat line

- **WHEN** a subject was not sampled during part of the requested range
- **THEN** the chart shows a visible gap for that part of the range rather than connecting
  across it

#### Scenario: An omitted bucket is a gap, not a shorter interval

- **WHEN** the response omits buckets entirely for a stretch of the requested range
- **THEN** the points either side of that stretch are separated in proportion to the time
  between them, rather than drawn adjacent

#### Scenario: Latency is labelled as a live window

- **WHEN** the request-reply latency chart is shown
- **THEN** it is captioned as reflecting only the current live window, not persisted
  history

#### Scenario: Tick format follows the range

- **WHEN** an operator switches between the narrowest and widest ranges
- **THEN** the axis labels change granularity with the range rather than repeating a
  single format

#### Scenario: A bucket missing from every series is a gap
- **WHEN** no series has a sample for a bucket inside the range
- **THEN** the chart shows an empty stretch for that bucket and no line crosses it

#### Scenario: Every chart has a table
- **WHEN** a chart is shown
- **THEN** the same window can be opened as a table

## ADDED Requirements

### Requirement: A counter a system does not report is not stored
The system SHALL store a metric for a cluster only when one of its subscription kinds declares it. A metric a kind does not declare SHALL read as not reported, never as zero. While no kind of a cluster is registered yet, its metrics SHALL be stored.

#### Scenario: Kafka messages added
- **WHEN** a Kafka cluster is sampled
- **THEN** no messages-added or acknowledged sample is stored for it

#### Scenario: Unknown is not unavailable
- **WHEN** a cluster's kinds have not been registered yet
- **THEN** its metrics are stored as usual
