## REMOVED Requirements

### Requirement: A browse filter the system lacks is disabled with the reason
**Reason**: Rahdar now filters a partitioned log itself, so the Kafka browse filter is no longer disabled.
**Migration**: See "A browse is filtered in the dialect the view names" and "A filtered log browse states what it scanned".

## ADDED Requirements

### Requirement: A browse is filtered in the dialect the view names
A queue SHALL be filtered in the broker's own selector dialect. A partitioned log SHALL be filtered by Rahdar in the SQL console's WHERE dialect, over the records it reads. The view SHALL name the dialect it accepts. Where neither the system nor Rahdar can filter a browse, the filter SHALL be disabled with the reason, and the API SHALL refuse a filter with it. A filter that does not parse SHALL be refused naming the offending token, without repeating its literals.

#### Scenario: A filter on Kafka
- **WHEN** an operator browses a Kafka topic with the filter `key = 'order-7'`
- **THEN** the filter input is labelled with the SQL WHERE dialect, and only the records whose key is `order-7` are shown

#### Scenario: An invalid filter
- **WHEN** an operator browses a Kafka topic with a filter that does not parse
- **THEN** the browse is refused naming the offending token, without repeating the filter's literals

### Requirement: A log record's headers are listed on their own
On a partitioned log, a record's headers SHALL be returned as their own list, each value as text when it is valid UTF-8 and as base64 otherwise, and a browsed row SHALL carry the number of headers. The system's own fixed fields SHALL NOT be listed as headers, and a header SHALL NOT also appear among the typed properties. A header's value SHALL be governed like a property.

#### Scenario: A Kafka record's headers
- **WHEN** an operator opens a Kafka record that carries the headers `tenant: eu` and a binary `trace` header
- **THEN** the record shows a Headers list with `tenant` as the text `eu` and `trace` as base64, and neither appears among its properties

#### Scenario: A masked header
- **WHEN** a user without clear access opens a record whose `customerEmail` header a content rule classifies
- **THEN** the header's value is masked and identified as masked


### Requirement: A filtered log browse states what it scanned
A filtered browse of a partitioned log SHALL read from the start position until it has a page of matches or has read the scan cap (a setting, default 5,000 records, shared across partitions). The response SHALL state the records scanned and matched, the offsets scanned per partition, and whether the scan reached the end. Otherwise the view SHALL say more may match, and the next page SHALL resume after the scanned offsets. A filtered-empty page SHALL say so and offer to clear the filter.

#### Scenario: The scan cap is reached
- **WHEN** an operator filters partition 3 of a topic and only 12 of the first 5,000 records from offset 1,200 match
- **THEN** the page shows the 12 records and says it scanned offsets 1,200 to 6,199, and that more may match after 6,199

#### Scenario: Nothing matches to the end
- **WHEN** an operator filters a topic and no record matches before the end of the log
- **THEN** the view says no record in the scanned range matched, states the range, and offers to clear the filter

### Requirement: A log filter cannot reveal a masked value
For a caller without clear access, a browse or tail filter that names a header, a property or the key that a content rule classifies SHALL be refused before any record is read, naming the field. A body or key predicate SHALL be evaluated over the governed record.

#### Scenario: A filter on a masked field
- **WHEN** a user without clear access filters on the header `customerEmail`, which a rule classifies
- **THEN** the browse is refused naming `customerEmail`, and no record is read

### Requirement: A log can be tailed without joining a group
An operator SHALL be able to follow a topic, or one of its partitions, from the end of the log. New records SHALL stream to the view decoded, governed and filtered like the browse. Following SHALL NOT join a group, commit an offset or change any group's position. Every record written after the tail started SHALL be delivered unless the tail reports a gap. Disconnecting SHALL stop the tail and issue no further read.

#### Scenario: A new record streams
- **WHEN** an operator follows a topic and a producer writes a record to it
- **THEN** the record appears in the view, and no consumer group appears on the cluster

#### Scenario: A filtered tail
- **WHEN** an operator follows a topic with the filter `partition = 2 AND key LIKE 'eu-%'`
- **THEN** only the matching records appear

#### Scenario: Disconnecting stops reading
- **WHEN** the operator leaves the page while following
- **THEN** the tail stops and no further read is issued for it

### Requirement: A tail states what it could not deliver
A tail SHALL report when retention or compaction removed records between two reads, naming the partition, the offsets and the count. While a partition has more new records than one read takes, the view SHALL say how far behind it is and SHALL NOT call itself live. A tail SHALL count toward the caller's stream limit, and a topic with more partitions than one tail follows SHALL be refused with the reason, offering one partition.

#### Scenario: Retention removed records between reads
- **WHEN** a followed partition's first offset moves past the next offset the tail would read
- **THEN** the view says how many records on that partition were removed, and between which offsets

#### Scenario: Too many partitions
- **WHEN** an operator follows a topic with 200 partitions
- **THEN** following is refused with the partition limit, and following one partition is offered

#### Scenario: The tail falls behind
- **WHEN** a followed partition receives more records per second than the tail reads
- **THEN** the view says how many records it is behind on that partition until it catches up


### Requirement: A followed view can be paused and stays bounded
A tail SHALL be paused without being stopped, stating how many records wait, and resuming SHALL show them. The view SHALL keep a bounded number of the newest records and say so.

#### Scenario: Pausing counts what arrives
- **WHEN** an operator pauses a tail and records keep arriving
- **THEN** the shown records do not change, the number waiting is stated, and resuming shows them

### Requirement: A record is produced after a preview
An operator SHALL be able to produce one record with a key, a value, headers and an optional partition, in an encoding per side: none, text, JSON, base64, or the side's registry serde, which SHALL NOT register a schema. Producing SHALL start with a preview that writes nothing, states where and what will be written, and refuses a record that does not fit its schema, naming the field.

#### Scenario: The preview changes nothing
- **WHEN** an operator previews a record for the topic `orders` with a key and no partition
- **THEN** the preview says the partition is chosen by the key's hash, shows the sizes and the schema version, and no record is written

#### Scenario: A record that does not fit its schema
- **WHEN** an operator previews a value with the field `amount` as text and the registered schema declares a number
- **THEN** the preview is refused naming `amount`, and no schema is registered

#### Scenario: Sending to a topic
- **WHEN** a client sends a message to a Kafka topic through the send endpoint
- **THEN** the request is refused, naming Produce

### Requirement: Producing is pinned by its preview, held and gated
A preview SHALL carry an etag over the topic's partitions, the bindings, the schema versions and the encoded record. Producing SHALL require that etag and SHALL be refused when it no longer matches. Confirming SHALL need a press and hold on a button naming the record count and the topic. Producing SHALL go through the approval gate as `message.produce` without asking the requester for anything, and an approved request whose etag no longer matches SHALL be refused.

#### Scenario: A stale preview
- **WHEN** an operator previews a record and the value's subject gets a new version before they confirm
- **THEN** producing is refused as stale, nothing is written, and the operator is asked to preview again

#### Scenario: Confirming needs a hold
- **WHEN** an operator clicks "Produce 1 record to orders" without holding it
- **THEN** nothing is produced

#### Scenario: A policy holds it
- **WHEN** an approval policy selects `message.produce` in the production environment and an operator confirms a record there
- **THEN** the request is held for approval, the approver sees the topic, the partition rule and the sizes without the content, and nothing is written until it is approved

### Requirement: Producing is audited without its content
Producing SHALL be audited before the send and updated with its outcome. The event SHALL record the topic, the partition rule, the encodings, the subjects and versions, the header names, and the sizes and hashes of the key, the value and the header values, never their content. It SHALL record the target partition's end offset before, and after the partition and offset the record landed on, or that the offset was not reported. An unacknowledged send SHALL be recorded as in doubt.

#### Scenario: The audit has before and after without content
- **WHEN** a record is produced to partition 3
- **THEN** the audit event records partition 3's end offset before and the offset the record landed on, with the record's sizes and hashes and none of its content

### Requirement: Produce is its own permission
Producing a record SHALL require `message:produce`, which `message:send` SHALL NOT imply. A caller without it SHALL see Produce disabled with the reason naming the permission, and the API and the MCP tool SHALL refuse the preview and the produce.

#### Scenario: A read-only role
- **WHEN** a viewer opens a Kafka topic's messages
- **THEN** Produce is shown disabled with the reason that it needs `message:produce`, and the API refuses a preview from that viewer

### Requirement: The browsed page can be exported
An operator SHALL be able to export the page of a log browse, or the records a tail holds, as CSV or JSON. The export SHALL contain exactly the governed content shown, including headers and the decoded key and value, and the interface SHALL state that masked values stay masked in the file.

#### Scenario: Exporting a page with masked values
- **WHEN** a user without clear access exports a page whose records carry a masked header
- **THEN** the file holds the masked value, not the original
