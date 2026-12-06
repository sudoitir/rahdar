## ADDED Requirements

### Requirement: A log copy is a cursor over pinned offsets

A transfer whose source is a Kafka topic SHALL run as a log run: end offsets pinned at preview, batches of at most 500 records or 8 MiB, a per-partition cursor advanced only after the target acknowledges, and records sent exactly as read. The target SHALL be a Kafka topic on the same cluster or on another Kafka cluster and SHALL never be created by the run. The run SHALL be at least once: after a crash at most one batch is in doubt, resume re-sends it, and the run SHALL report up to N possibly duplicated records.

#### Scenario: Same-cluster copy

- **WHEN** an operator copies offsets 0 to 100 of `orders` to `orders-copy` on the same cluster
- **THEN** the target holds those records exactly and the source is unchanged

#### Scenario: Cross-cluster copy

- **WHEN** the target is a topic on another registered Kafka cluster
- **THEN** the run copies there and writes one audit event per cluster, each naming the other

#### Scenario: Selection is frozen

- **WHEN** records are produced to the source after preview
- **THEN** the run copies only up to the pinned end offsets

#### Scenario: Retention removes records

- **WHEN** retention deletes offsets between preview and run
- **THEN** they are counted as missing and the run ends PARTIAL

#### Scenario: In-doubt batch on resume

- **WHEN** a run is interrupted mid-batch and resumed
- **THEN** the run reports up to N possibly duplicated records

#### Scenario: Target missing

- **WHEN** the target topic does not exist
- **THEN** the preview carries REFUSE `target-missing` and nothing is created

#### Scenario: Not Kafka

- **WHEN** the target cluster is not Kafka
- **THEN** the preview is refused with `different-system`

#### Scenario: Move is refused

- **WHEN** mode MOVE is requested on a log
- **THEN** the request is refused with `append-only` and the driver's reason

#### Scenario: A log run cannot be returned

- **WHEN** return is requested on a log run
- **THEN** 409 `action-unavailable` with the reason

### Requirement: A log copy is checked against both clusters

The source SHALL need visibility and `message:read`; the target SHALL need visibility and `message:produce`. Both SHALL be checked at preview, at execute and before every batch. A target cluster the caller cannot see SHALL answer 404 and never be named. A copy whose target is not the record's origin SHALL need unmasked read, which includes every cross-cluster copy. A filter is not offered with a copy yet and SHALL be refused with 400.

#### Scenario: Invisible target

- **WHEN** a caller cannot see the target cluster
- **THEN** the answer is 404 and the cluster is not named

#### Scenario: Target without produce

- **WHEN** a caller lacks `message:produce` on the target
- **THEN** the preview is refused naming the permission

#### Scenario: Permission lost mid-run

- **WHEN** the caller loses `message:read` during a run
- **THEN** the run stops at that batch and names the principal

#### Scenario: Masked source

- **WHEN** a masked source is copied to a topic that is not the record's origin
- **THEN** the preview is refused with `masked-source`

#### Scenario: Filter not offered

- **WHEN** a copy preview carries a filter
- **THEN** it is refused with 400 saying a filter is not offered with a copy yet

### Requirement: A log copy is held by the gate and audited without content

Executing a log copy SHALL be the gated operation `transfer.execute` whose scope names both clusters, so an approver SHALL need both. The begin audit event SHALL carry the spans and the target end offsets before; the finish event SHALL carry copied, missing, in-doubt and the end offsets after. No key, value or header value SHALL be recorded.

#### Scenario: Gate holds a copy

- **WHEN** a policy selects `transfer.execute`
- **THEN** execute answers 202 held, naming both clusters in its summary, and nothing is sent

#### Scenario: Approver needs both clusters

- **WHEN** an approver sees only the source cluster
- **THEN** the approver cannot approve the request

#### Scenario: Audit has no content

- **WHEN** a copy finishes
- **THEN** the events hold counts and offsets and no key, value or header values
