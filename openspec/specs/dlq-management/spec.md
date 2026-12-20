# dlq-management Specification

## Purpose

Defines the dead-letter management view: how Rahdar learns which
addresses are dead-letter and expiry targets for a cluster, how it presents the
queues on those addresses across nodes, and how an operator replays messages out
of them safely.

## Requirements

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

### Requirement: DLQ queues are shown with per-node depth

The system SHALL list, for each discovered dead-letter or expiry address, the
queues on that address with their message depth per logical node, drawn from the
cached queue state.

#### Scenario: Depth per node

- **WHEN** a dead-letter queue exists on two nodes of a logical node
- **THEN** the row shows the queue's depth for each node

### Requirement: Replay from a DLQ is preview-gated and capped

The system SHALL offer replaying the messages of a dead-letter queue back to
their original addresses as a by-filter retry, subject to the same dry-run
preview, bulk cap, and audit rules as any other bulk mutation. The view SHALL
also link to the message browser for that queue.

#### Scenario: Replay all runs a previewed retry

- **WHEN** an operator chooses "replay all" on a dead-letter queue
- **THEN** a dry-run count is shown first and the retry is audited when run

#### Scenario: Replay over the cap requires override

- **WHEN** the replay count exceeds the bulk cap
- **THEN** the operator must confirm the override exactly as for any other bulk
  mutation

### Requirement: DLQ operations require the same permission as the message path they use

Viewing the DLQ SHALL require read permission at the cluster's scope. Replaying
messages from the DLQ, including replay-all, SHALL require the same write
permission the underlying move or retry operation requires.

#### Scenario: Replay-all requires write permission

- **WHEN** a user without write permission on a cluster attempts a DLQ
  replay-all
- **THEN** the request is rejected

### Requirement: An operator maps a dead-letter topic

Mapping a dead-letter topic to zero or more origin topics SHALL need `dead-letter:manage`, SHALL check that every named topic exists on the cluster, and SHALL be audited. A mapping with no origins SHALL resolve records only from their headers. Mapping a topic that is excluded SHALL lift the exclusion, audited as `DEAD_LETTER_INCLUDE`. Removing a mapping SHALL never change a topic.

#### Scenario: A mapping is audited

- **WHEN** an operator with `dead-letter:manage` maps `orders.dlt` to `orders`
- **THEN** the mapping is listed with source operator and a `DEAD_LETTER_MAP` audit event exists

#### Scenario: A topic is added with no origins

- **WHEN** an operator with `dead-letter:manage` maps `audit-failures` with an empty origin list
- **THEN** the request succeeds and the topic is listed with source operator and no origins

#### Scenario: Mapping lifts an exclusion

- **WHEN** an operator maps `lonely_dlq`, which is excluded
- **THEN** the exclusion is gone, a `DEAD_LETTER_INCLUDE` audit event with reason `mapped` exists, and the topic is listed with source operator

#### Scenario: Missing permission

- **WHEN** a caller without `dead-letter:manage` maps a topic
- **THEN** the request is refused with 403 and nothing is stored

#### Scenario: Unknown topic

- **WHEN** an origin names a topic that does not exist
- **THEN** the request is refused with `unknown-topic` naming the field

### Requirement: Re-drive copies a dead letter to the topic it came from

A re-drive SHALL resolve each record's target in order: `openbroker.origin.topic`, `kafka_dlt-original-topic`, `__connect.errors.topic`, the mapping's origin when it has exactly one, then the topic's name (see the requirement on name resolution). A record with none SHALL be counted as unresolved and not sent. Records SHALL never be removed from the dead-letter topic and SHALL keep their dead-letter headers. The preview SHALL group records by target topic and resolution.

#### Scenario: Origin by header

- **WHEN** a record carries `kafka_dlt-original-topic: orders`
- **THEN** the preview lists it under `orders` with resolution HEADER

#### Scenario: Single-origin mapping

- **WHEN** a record has no origin header and its mapping has one origin
- **THEN** it is listed under that origin with resolution MAPPING

#### Scenario: Origin from the topic name needs acknowledgement

- **WHEN** `orders.dlq` is matched by `{origin}.dlq`, is not mapped, topic `orders` exists, and a record has no origin header
- **THEN** the preview lists it under `orders` with resolution NAME and carries the WARN `name-resolved-records`, and executing without acknowledging it is refused with `transfer-unacknowledged`

#### Scenario: A mapping takes the place of the name

- **WHEN** `orders.dlq` is mapped to `orders` and `payments`, and a record has no origin header
- **THEN** the record is counted as unresolved and the name is not used

#### Scenario: A name whose origin does not exist resolves nothing

- **WHEN** `lonely_dlq` is matched by `{origin}_dlq`, no topic `lonely` exists, and a record has no origin header
- **THEN** the record is counted as unresolved and not sent

#### Scenario: Unresolved is counted, not sent

- **WHEN** a record has no header and the mapping has two origins
- **THEN** it is counted as unresolved and the run never sends it

#### Scenario: The source is untouched

- **WHEN** a re-drive finishes
- **THEN** the dead-letter topic has the same records and offsets

### Requirement: The re-drive watermark advances only over a whole range

The per-partition `redrivenThrough` offset SHALL advance only when a run over a whole range finishes. A preview overlapping an earlier run SHALL carry the WARN `redrive-overlap`, which SHALL be acknowledged and is not a refusal.

#### Scenario: Whole range advances

- **WHEN** a run over a partition's full range is DONE
- **THEN** `redrivenThrough` equals the run's pinned end

#### Scenario: A selection does not advance

- **WHEN** a run over selected ids is DONE
- **THEN** `redrivenThrough` is unchanged

#### Scenario: Overlap warns

- **WHEN** a preview covers offsets already re-driven
- **THEN** it carries `redrive-overlap` and executing without acknowledging it is refused

### Requirement: A re-drive resolves a record from the topic's name only when the operator acknowledges it

For an unmapped, unexcluded topic a naming rule matches, a record with no origin header SHALL resolve to the existing topic the name gives, with resolution `NAME`. The preview SHALL count those records as their own group and carry the WARN `name-resolved-records` naming the target and the rule, and the run SHALL be refused until it is acknowledged.

#### Scenario: Acknowledged name resolution is sent

- **WHEN** the operator acknowledges `name-resolved-records` and runs the re-drive of `orders.dlq`
- **THEN** its records without an origin header are copied to `orders` and the source keeps every record

#### Scenario: The preview names the rule

- **WHEN** a preview of `orders.dlq` resolves 7 records from its name
- **THEN** the warning says 7 records go to `orders`, read from the name by the rule `{origin}.dlq`

### Requirement: A Kafka dead-letter topic is listed from three sources

The Dead letters view of a log system SHALL list each dead-letter topic once, with its source: `broker` (declared), `operator` (mapped) or `convention` (matched by a naming rule), its origins, depth and re-drive span. A topic SHALL take the first of: mapping, exclusion (not listed), broker declaration, rule match. The view SHALL read no broker: declarations, topic names and header results come from caches.

#### Scenario: Declared topic comes from discovery

- **WHEN** a share group declares a dead-letter topic and the view is opened
- **THEN** it is listed with source broker and no broker is read

#### Scenario: A rule match is listed

- **WHEN** a topic `orders.dlq` and a topic `orders` exist, no mapping or exclusion names `orders.dlq`, and the view is opened
- **THEN** `orders.dlq` is listed with source convention, evidence name, rule `{origin}.dlq` and nameOrigin `orders`

#### Scenario: A match whose origin does not exist is still listed

- **WHEN** a topic `lonely_dlq` exists and no topic `lonely` does
- **THEN** `lonely_dlq` is listed with source convention, no origins and a null nameOrigin

#### Scenario: A mapping wins over a rule match

- **WHEN** `orders.dlq` matches a rule and an operator maps it to `orders`
- **THEN** it is listed once, with source operator and the mapping's id

#### Scenario: A broker declaration wins over a rule match

- **WHEN** a share group declares `orders.dlq` and it also matches a rule
- **THEN** it is listed once, with source broker

#### Scenario: A topic the caller may not read is not listed

- **WHEN** a caller who may not read `payments-dlt` opens the view
- **THEN** `payments-dlt` is not in the list, whatever its source

#### Scenario: Unreachable is not empty

- **WHEN** the declared topics were never read, the topic names were never listed and no mapping exists
- **THEN** the view answers `settingsAvailable` false and lists nothing inferred

#### Scenario: Topic names never listed

- **WHEN** the declared topics were read but the topic names never were
- **THEN** `naming.topicNamesListed` is false, `naming.topicNamesFailure` carries the last listing failure, and no rule match is listed

#### Scenario: Not a log system

- **WHEN** the Dead letters view of an Artemis cluster is opened
- **THEN** `naming` is null and no rule is applied

### Requirement: Built-in naming rules match dead-letter topics

Twelve built-in rules SHALL be on by default on every log-system cluster: `{origin}.dlq`, `{origin}-dlq`, `{origin}_dlq`, `dlq.{origin}`, `dlq-{origin}`, `{origin}.dlt`, `{origin}-dlt`, `{origin}_dlt`, `{origin}.deadletter`, `{origin}-dead-letter`, `{origin}.dead-letter` and `error.{origin}.{group}`. Matching SHALL be case-insensitive, SHALL skip names starting with `__`, and the first enabled rule in order SHALL win.

#### Scenario: Spring Kafka's default suffix

- **WHEN** a topic `payments-dlt` exists
- **THEN** it is matched by `{origin}-dlt` with origin text `payments`

#### Scenario: Case does not matter

- **WHEN** a topic `ORDERS.DLQ` and a topic `orders` exist
- **THEN** it is matched by `{origin}.dlq` and its nameOrigin is `orders`

#### Scenario: Spring Cloud Stream's error topic

- **WHEN** a topic `error.orders.v2.billing` exists
- **THEN** it is matched by `error.{origin}.{group}` with origin text `orders.v2`

#### Scenario: Internal topics are skipped

- **WHEN** a topic named `__dlq.internal` exists
- **THEN** no rule matches it

#### Scenario: The first rule wins

- **WHEN** a topic `dlq.orders.dlq` exists
- **THEN** it is listed once, with rule `{origin}.dlq`

### Requirement: An operator manages a cluster's naming rules

Each log-system cluster SHALL list its built-in and custom rules with whether each is on and how many readable topics it matches. Switching a rule on or off, adding a custom rule and removing one SHALL need `dead-letter:manage` at the cluster's scope, SHALL be audited as `DEAD_LETTER_RULE_SET` before it is stored, and SHALL never change a topic. A built-in rule SHALL be switched off, never removed.

#### Scenario: Switching a built-in rule off

- **WHEN** an operator with `dead-letter:manage` switches `{origin}-dlq` off
- **THEN** the rule lists as off, topics only it matched are no longer listed, and a `DEAD_LETTER_RULE_SET` event with change `disable` exists

#### Scenario: Adding a custom rule

- **WHEN** an operator adds `{origin}.failed` and a topic `orders.failed` exists
- **THEN** the rule lists as on with 1 match and `orders.failed` is listed with source convention

#### Scenario: Removing a built-in rule is refused

- **WHEN** an operator deletes a rule whose id starts with `builtin:`
- **THEN** the request is refused with 409 `invalid-dead-letter-rule` and nothing changes

#### Scenario: Missing permission

- **WHEN** a caller without `dead-letter:manage` adds, switches or removes a rule
- **THEN** the request is refused with 403, nothing is stored and no audit event is written

#### Scenario: Switching to the same state is a no-op

- **WHEN** an operator switches on a rule that is already on
- **THEN** the answer is 200 and no audit event is written

#### Scenario: Unknown rule

- **WHEN** a rule id names no rule of the cluster
- **THEN** the request is refused with 404

#### Scenario: Rules do not apply to Artemis

- **WHEN** a caller lists or changes the naming rules of an Artemis cluster
- **THEN** the request is refused with 409 `unavailable-on-system`

#### Scenario: Matches are unknown before the first listing

- **WHEN** the cluster's topic names were never listed
- **THEN** every rule's `matches` is null, not 0

### Requirement: A naming rule's pattern is validated

A custom pattern SHALL contain `{origin}` exactly once, `{group}` at most once and never adjacent to it, at least one literal character, only letters, digits, dots, hyphens and underscores besides the placeholders, and at most 120 characters. A cluster SHALL keep at most 50 custom rules, and no two rules SHALL have the same pattern ignoring case. A pattern SHALL never be read as a regular expression.

#### Scenario: Missing placeholder

- **WHEN** an operator adds the pattern `orders.failed`
- **THEN** the request is refused with 400 `invalid-dead-letter-rule`, field `pattern`, and a detail that asks for `{origin}` once

#### Scenario: Regular-expression syntax is refused

- **WHEN** an operator adds the pattern `(.*)+{origin}`
- **THEN** the request is refused with 400 `invalid-dead-letter-rule` naming the characters allowed, and nothing is compiled from it

#### Scenario: Overlong pattern

- **WHEN** an operator adds a pattern of 121 characters
- **THEN** the request is refused with 400 `invalid-dead-letter-rule`

#### Scenario: Duplicate of a built-in

- **WHEN** an operator adds `{ORIGIN}.DLQ`
- **THEN** the request is refused with 409 `invalid-dead-letter-rule` saying the rule already exists

#### Scenario: Too many rules

- **WHEN** a cluster already has 50 custom rules and an operator adds another
- **THEN** the request is refused with 409 `invalid-dead-letter-rule` and nothing is stored

### Requirement: A rule's preview lists the topics it would match

The rule preview SHALL answer, for a valid pattern, the topics of the cluster the caller may read that it matches, at most 20 by name, with the total, each topic's origin when that topic exists, and how the topic is listed today. It SHALL read no broker and change nothing.

#### Scenario: Preview of a new rule

- **WHEN** a caller previews `{origin}.failed` and topics `orders.failed` and `orders` exist
- **THEN** the answer lists `orders.failed` with origin `orders`, total 1, and nothing is stored or audited

#### Scenario: Preview is cut at 20

- **WHEN** 34 readable topics match the previewed pattern
- **THEN** the answer lists 20 of them and total 34

#### Scenario: Preview hides unreadable topics

- **WHEN** a caller who may not read `payments.failed` previews `{origin}.failed`
- **THEN** `payments.failed` is neither listed nor counted

#### Scenario: Invalid pattern

- **WHEN** a caller previews `{origin}{group}`
- **THEN** the answer is 400 `invalid-dead-letter-rule` with field `pattern`

### Requirement: A rule match is confirmed by a bounded sample of its headers

Once a minute, on one instance, Rahdar SHALL sample unconfirmed or stale rule matches that are neither mapped nor excluded: at most 10 topics per cluster per run, 3 partitions per topic and the 5 newest records per partition, through the per-cluster rate limiter. A record whose origin header names a valid topic name SHALL mark the topic confirmed by headers and record that origin. Only origin names SHALL be kept.

#### Scenario: Confirmed by headers

- **WHEN** `payments-dlt` holds records with `kafka_dlt-original-topic: payments` and the probe runs
- **THEN** the view lists it with evidence headers and origins `payments`

#### Scenario: No headers keeps the name evidence

- **WHEN** `lonely_dlq` holds records with no origin header and the probe runs
- **THEN** it is still listed with evidence name and no origins

#### Scenario: The read is bounded

- **WHEN** a cluster has 40 unconfirmed matches with 12 partitions each and the probe runs once
- **THEN** it reads bounds of at most 10 topics, at most 3 partitions of each and at most 5 records per partition

#### Scenario: Unchanged ends are not read again

- **WHEN** an unconfirmed topic was probed 20 minutes ago and its end offsets have not moved
- **THEN** the probe reads its bounds only and no record

#### Scenario: A confirmed topic is checked once a day

- **WHEN** a confirmed topic was probed less than 24 hours ago
- **THEN** the probe does not read it

#### Scenario: A hostile header value is discarded

- **WHEN** a record's `kafka_dlt-original-topic` holds `orders; DROP TABLE x` or 300 characters
- **THEN** the value is not stored and the topic is not confirmed by it

#### Scenario: Excluded and mapped topics are not read

- **WHEN** `lonely_dlq` is excluded and `orders.dlq` is mapped
- **THEN** the probe reads neither

#### Scenario: A broker failure keeps the last result

- **WHEN** reading a confirmed topic's records fails
- **THEN** its stored result is unchanged and the run goes on with the next topic

#### Scenario: Stale results are removed

- **WHEN** a probed topic stops matching any enabled rule
- **THEN** its probe result is deleted on the next run

#### Scenario: One instance per tick

- **WHEN** two Rahdar replicas share one database
- **THEN** only one of them runs the probe in a given minute

### Requirement: An operator excludes a dead-letter topic and includes it again

An operator with `dead-letter:manage` on a topic SHALL be able to exclude a topic the broker or a rule names, audited as `DEAD_LETTER_EXCLUDE`, and include it again, audited as `DEAD_LETTER_INCLUDE`. An excluded topic SHALL never be listed or probed, whatever rule matches it later. Excluding or including SHALL never change the topic. A mapped topic SHALL NOT be excluded.

#### Scenario: Excluding a rule match

- **WHEN** an operator excludes `lonely_dlq`
- **THEN** it is no longer listed, it is listed by `GET /exclusions` with who excluded it and when, `naming.excluded` counts it, and a `DEAD_LETTER_EXCLUDE` event exists

#### Scenario: A later rule does not bring it back

- **WHEN** `lonely_dlq` is excluded and an operator adds the rule `{origin}_dlq` again or another rule that matches it
- **THEN** it is still not listed

#### Scenario: Excluding a declared topic

- **WHEN** an operator excludes a topic a share group declares
- **THEN** it is not listed, and the broker's declaration is unchanged in the discovery cache

#### Scenario: Including again

- **WHEN** an operator includes `lonely_dlq` again
- **THEN** it is listed again with source convention and a `DEAD_LETTER_INCLUDE` event exists

#### Scenario: Excluding is idempotent

- **WHEN** an operator excludes a topic that is already excluded
- **THEN** the answer is 200 with the existing exclusion and no second audit event

#### Scenario: A mapped topic cannot be excluded

- **WHEN** an operator excludes `orders.dlq`, which is mapped
- **THEN** the request is refused with 409 `dead-letter-topic-mapped` and nothing changes

#### Scenario: Missing permission

- **WHEN** a caller without `dead-letter:manage` excludes or includes a topic
- **THEN** the request is refused with 403 and nothing changes

#### Scenario: Including what is not excluded

- **WHEN** an operator includes a topic that has no exclusion
- **THEN** the request is refused with 404

### Requirement: The Kafka Dead letters screen says how each topic was found

Each row SHALL state its source in words: "Declared by the broker", "Mapped by an operator", "Matched by name" or "Confirmed by headers", and for a rule match the rule. Origins SHALL read as the topic names, "<name> (from the topic's name)", "Unknown", or "From each record's headers". A "Named by" filter (All, Broker, Operator, Naming rule) SHALL live in the URL as `source`.

#### Scenario: Badges in words

- **WHEN** the screen lists `orders.dlq` (name evidence) and `payments-dlt` (header evidence)
- **THEN** their Named by cells read "Matched by name" and "Confirmed by headers" with no colour carrying the difference

#### Scenario: Unknown origin is said

- **WHEN** `lonely_dlq` has no origins and no nameOrigin
- **THEN** its Origins cell reads "Unknown", never blank

#### Scenario: Filter by source

- **WHEN** the operator picks Naming rule in the Named by filter
- **THEN** the URL carries `source=rule`, only convention rows show, and the page does not scroll

#### Scenario: Filtered-empty is not empty

- **WHEN** the filter is Broker and no topic is declared
- **THEN** the grid says no dead-letter topic is named this way and offers Clear filters, which restores All

### Requirement: The Kafka Dead letters screen teaches when nothing is listed

An empty list SHALL explain how Rahdar finds dead-letter topics, name how many naming rules are on with examples, and offer "Review naming rules" and "Add a dead-letter topic". When nothing could be read the screen SHALL say so instead of showing an empty list, and when topic names were never listed it SHALL say rule matches are not shown yet.

#### Scenario: Empty Kafka cluster

- **WHEN** a Kafka cluster has no declared, mapped or matched dead-letter topic
- **THEN** the screen explains the three ways a topic is listed, names the number of enabled rules, and offers Review naming rules and Add a dead-letter topic

#### Scenario: Review naming rules

- **WHEN** the operator activates Review naming rules
- **THEN** the Naming rules section scrolls into view and its heading receives focus

#### Scenario: Unavailable is not empty

- **WHEN** the view answers `settingsAvailable` false
- **THEN** the screen shows an Unavailable notice saying nothing is shown rather than a guess, and no teaching empty state

#### Scenario: Names not listed yet

- **WHEN** `naming.topicNamesListed` is false and a mapping exists
- **THEN** the mapped row shows and a Not checked yet notice says topics named like dead-letter topics appear once the cluster's topics are listed

### Requirement: The Kafka Dead letters screen lets an operator exclude and include topics

A broker or rule row SHALL offer "Exclude from dead letters…" in its row menu, confirmed in an ordinary dialog that says the topic is not touched, and an "Excluded topics (<n>)" disclosure under the grid SHALL list exclusions with who made them and when, each with "Include again". Every control SHALL stay visible and disabled with its reason without `dead-letter:manage`.

#### Scenario: Exclude by keyboard

- **WHEN** the operator opens a rule row's menu by keyboard, chooses Exclude from dead letters and confirms
- **THEN** focus enters the dialog on Cancel, the confirm button is busy while the request runs, the row disappears, the outcome is announced, and focus lands on the Excluded topics disclosure

#### Scenario: Escape dismisses the exclude dialog

- **WHEN** the operator presses Escape in the exclude dialog
- **THEN** nothing is excluded and focus returns to the row menu trigger

#### Scenario: Exclude fails

- **WHEN** the exclude request fails
- **THEN** a failure toast states the cause and that the topic is still listed, and the row stays

#### Scenario: Include again

- **WHEN** the operator expands Excluded topics and activates Include again on `lonely_dlq`
- **THEN** the button is busy while the request runs, the outcome is announced, and the topic returns to the grid

#### Scenario: No permission

- **WHEN** a viewer without `dead-letter:manage` opens the row menu and the disclosure
- **THEN** Exclude from dead letters and Include again are visible, disabled, and their reason is reachable by keyboard

#### Scenario: Map as an operator from a rule row

- **WHEN** the operator chooses Map as an operator on `orders.dlq` with nameOrigin `orders`
- **THEN** the Add a dead-letter topic form is filled with `orders.dlq` and `orders`, scrolled into view, and the Origin topics field has focus

### Requirement: The Kafka Dead letters screen manages naming rules

A Naming rules section SHALL list every rule with its pattern, where it comes from, its match count, an on/off switch and, for a custom rule, a Remove action confirmed in an ordinary dialog. An add-rule form SHALL validate the pattern on blur with the grammar's words and show, as the operator types a valid pattern, the topics it would match.

#### Scenario: Switching a rule

- **WHEN** the operator switches `{origin}-dlq` off
- **THEN** the switch is busy until the server answers, then shows the server's state, and the outcome is announced

#### Scenario: Switch fails

- **WHEN** switching a rule fails
- **THEN** the switch keeps its previous state and a failure toast states the cause and next step

#### Scenario: Invalid pattern on blur

- **WHEN** the operator types `orders.failed` in Pattern and leaves the field
- **THEN** the field shows "Use {origin} once, where the original topic's name goes." and no preview is requested

#### Scenario: Live preview

- **WHEN** the operator types `{origin}.failed` and stops for 300 ms
- **THEN** the preview announces "Matches 1 topic:" and lists `orders.failed` for `orders`; with no match it says no topic on this cluster matches it yet

#### Scenario: Removing a custom rule

- **WHEN** the operator removes `{origin}.failed` and confirms
- **THEN** the dialog states how many topics stop being listed and that none is touched, and the rule disappears after the server answers

#### Scenario: Built-in rules cannot be removed

- **WHEN** the operator looks at a built-in rule's row
- **THEN** it offers the switch and reads "Built in" where a custom rule offers Remove

#### Scenario: No permission on rules

- **WHEN** a viewer without `dead-letter:manage` opens the Naming rules section
- **THEN** the switches, Remove and Add rule are visible and disabled with a keyboard-reachable reason

### Requirement: A dead-letter destination carries its resource class

A system's default dead-letter names SHALL be listed with the resource class the system gives them, so a dead-letter
queue is listed as a queue with its depth and a dead-letter address as an address with its queues.

#### Scenario: The Classic DLQ

- **WHEN** `ActiveMQ.DLQ` holds two messages on a Classic cluster
- **THEN** Dead letters lists `activemq.queue/ActiveMQ.DLQ` with one subscription and depth 2, not `activemq.topic`

#### Scenario: Artemis unchanged

- **WHEN** an Artemis cluster has `DLQ` with two queues
- **THEN** Dead letters lists the address `DLQ` with both queues, as before
