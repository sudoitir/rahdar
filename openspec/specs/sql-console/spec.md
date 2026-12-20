# sql-console Specification

## Purpose
Defines the message query console: a restricted SQL dialect an operator writes to
search messages across many queues at once, how that query is planned, costed and
executed against either the live brokers or the historical message index, what a
result row is allowed to claim about itself, and the boundaries — read-only,
bounded, and honest about what it could not see.

## Requirements

### Requirement: Messages can be queried with a restricted SQL dialect

The system SHALL accept a restricted SQL dialect: `SELECT`, one `FROM` naming subscriptions, a boolean `WHERE`
(`AND`, `OR`, `NOT`, parentheses, `BETWEEN`, `IN`, `LIKE`, `IS [NOT] NULL`), `COUNT(*)` with `GROUP BY`,
`ORDER BY` and `LIMIT`, over a fixed column catalogue. Anything else SHALL be rejected before any broker or database
is contacted, naming and marking the token. A FROM matching no subscription in scope SHALL say so, distinctly from an
empty result.

#### Scenario: A header query returns matching messages

- **WHEN** an operator runs a query selecting messages on a subscription with a priority predicate
- **THEN** only messages matching that predicate are returned

#### Scenario: A wildcard names a set of subscriptions

- **WHEN** a query's FROM target uses a system's wildcard syntax
- **THEN** every subscription in each cluster in scope matching that pattern under that system's rules is searched, and each returned row names its cluster and subscription

#### Scenario: A statement outside the subset is rejected before execution

- **WHEN** an operator runs a query containing a join, a subquery, or a statement that is not a SELECT
- **THEN** the query is rejected with the offending construct named and marked, and no broker or database is contacted

#### Scenario: An unknown column suggests a known one

- **WHEN** a query references a column that is not in the catalogue but is close to one that is
- **THEN** the rejection names the unknown column and suggests the catalogue column it resembles

#### Scenario: A FROM target matching nothing is distinguished from an empty result

- **WHEN** a query names a subscription pattern that matches no subscription in any cluster in scope
- **THEN** the response states that no subscription matched, and does not present the outcome as zero matching messages

#### Scenario: An OR across properties

- **WHEN** an operator runs a query with `WHERE (status = 'FAILED' OR retries > 3) AND NOT props.test IS NOT NULL`
- **THEN** the query is accepted and evaluated with that boolean meaning

### Requirement: A query names its source and every result states which source answered

A query SHALL be executable against either the live brokers or the historical
message index, selected by an optional source qualifier on the `FROM` target. When
the qualifier is absent the system SHALL choose the index for a subscription that is
indexed and the live brokers otherwise, and SHALL state the choice it made.

Every result set SHALL carry the source that produced it, and every row SHALL carry
the source that produced that row. A row produced from the index SHALL additionally
carry when it was observed and SHALL be presented as possibly no longer present on
the broker.

The system SHALL offer, for any row produced from the index, an action that re-reads
that message from the live broker and reports whether it is still present.

#### Scenario: The source qualifier forces the live brokers

- **WHEN** a query qualifies its FROM target with the broker source
- **THEN** the query is executed against the live brokers even though the subscription is indexed, and the result states the broker source answered

#### Scenario: An indexed row is presented as possibly stale

- **WHEN** a result set is produced from the index
- **THEN** each row carries its observation time and the result set states that the messages may have been consumed since

#### Scenario: A consumed message is verified as gone

- **WHEN** an operator verifies an indexed row against the live broker and that message has since been consumed
- **THEN** the verification reports the message as no longer present, and the row is not removed from the result

### Requirement: Predicates the broker can evaluate are pushed down and the rest are scanned

The system SHALL split a query's `WHERE` clause into the part the broker can
evaluate natively — predicates over JMS headers and application properties — and
the residual part it cannot, which includes every predicate over the message body.
The pushed-down part SHALL be evaluated by the broker; the residual part SHALL be
evaluated by the system over the messages the broker returned.

A predicate SHALL only be pushed down when its meaning is identical on both sides.
A predicate whose SQL semantics differ from the broker's selector semantics —
case-insensitive matching among them — SHALL be treated as residual rather than
translated approximately.

A pushed-down predicate SHALL be constructed from the validated query structure and
never by interpolating query text, and the identifiers it names SHALL come from the
column catalogue.

#### Scenario: A header predicate costs no scan

- **WHEN** a query's WHERE clause references only headers and application properties
- **THEN** the broker evaluates the whole predicate and no message is scanned by the system

#### Scenario: A body predicate becomes residual

- **WHEN** a query's WHERE clause references the message body
- **THEN** that predicate is evaluated by the system over the returned messages and the plan reports it as a scan

#### Scenario: A semantically different predicate is not pushed down

- **WHEN** a query uses a case-insensitive comparison that the broker's selector syntax cannot express
- **THEN** the predicate is evaluated as a residual rather than translated, and the plan says so

### Requirement: A query is planned and costed before it executes

Planning SHALL be an operation distinct from execution that resolves clusters and targets without contacting a broker,
and reports the source per target, the clusters, subscriptions and nodes to read, the pushdown split, and the
estimated messages examined. A query over the whole-query ceiling SHALL be refused before its first broker call with
the estimate, the ceiling, the largest contributors and fixes. An estimate that cannot be made SHALL be stated as
unavailable, never as zero.

#### Scenario: The plan reports the pushdown split

- **WHEN** an operator plans a query mixing a property predicate and a body predicate
- **THEN** the plan names the pushed-down predicate, names the scanned predicate, and returns without contacting a broker

#### Scenario: An over-budget query is refused, not truncated

- **WHEN** a query's estimated scan across its clusters exceeds the configured ceiling
- **THEN** the query is refused with the estimate, the ceiling, the largest contributors and fixes, and no broker call is made

#### Scenario: An unknown estimate does not refuse

- **WHEN** a target's depth cannot be read and the rest of the query is within the ceiling
- **THEN** the plan states the estimate as unavailable with its reason, and the query may be run

### Requirement: Execution is bounded, rate-limited and cancellable

Every broker read SHALL take a per-node management-call permit. Execution SHALL be bounded, for the whole query, in
targets, messages examined, rows, clusters read at once and wall-clock time. A query reaching a bound SHALL keep its
rows, name the bound and read "Stopped", never complete; the operator MAY load the next rows. Stopping or abandoning
SHALL issue no further read and keep the rows shown. Concurrent queries per operator SHALL be capped.

#### Scenario: A bounded result says it is bounded

- **WHEN** a query examines the configured maximum number of messages before exhausting its targets
- **THEN** the rows found so far are returned, the result reads "Stopped", and it states that the scan cap was reached

#### Scenario: Abandoning a query stops the broker reads

- **WHEN** a client abandons an in-flight query
- **THEN** no further broker read is issued for it

#### Scenario: A query is throttled like any other management call

- **WHEN** a query reads many pages from one node
- **THEN** each read takes that node's management-call permit

#### Scenario: Loading the next rows

- **WHEN** a result reads "first 2,000 of at least 5,400 matched" and the operator loads the next rows
- **THEN** the next rows are read under a new budget and appended, and the order of the rows already shown does not change

#### Scenario: The next rows continue each node where it stopped

- **WHEN** the clusters were read in parallel and the operator loads the next rows, with a relative time window such as the last hour
- **THEN** each node of each cluster skips the rows it already delivered, and the window is the one the first run used, so no row repeats or is dropped

#### Scenario: Stopping a search

- **WHEN** an operator stops a search, including one still starting, whichever replica holds it
- **THEN** the answer is 202 in every case, the search ends as stopped, and nothing is learned about another operator's searches

### Requirement: A node that does not answer is reported, not omitted

When a cluster or node of a query fails to answer, the result SHALL name it with the reason and SHALL be presented as
partial, with the rows from those that answered. An absent cluster or node SHALL NOT be rendered as an absence of
matching messages. A primary and its synced backup are one logical node: a matching message SHALL appear once.

#### Scenario: One node fails and the rest answer

- **WHEN** one of three nodes serving a subscription pattern does not answer a query
- **THEN** the result contains the rows from the other two, is marked partial, and names the failed node and the reason

#### Scenario: A paired cluster does not double count

- **WHEN** a query targets a subscription on a node with a synced backup endpoint
- **THEN** each matching message appears once in the result

### Requirement: A body predicate over truncated content reports an incomplete result

The management channel truncates message bodies at the broker's configured attribute
size limit. When a query evaluates a body predicate over messages read through that
channel, a truncated body can produce a false negative.

The system SHALL detect that a body predicate was evaluated against truncated
content and SHALL mark the result set as possibly incomplete, naming the limit and
the channel that would return full bodies. It SHALL NOT present such a result as
authoritative.

When the same query is served over the channel that returns full bodies, no such
warning SHALL be shown.

#### Scenario: A truncated body warns on a body predicate

- **WHEN** a query with a body predicate is served over the management channel and a returned message's body was truncated
- **THEN** the result is marked possibly incomplete, naming the size limit and the channel that returns full bodies

#### Scenario: A full-fidelity channel does not warn

- **WHEN** the same query is served over the channel that returns untruncated bodies
- **THEN** no incompleteness warning is shown

### Requirement: A result row's identity is node-local

A message identifier is issued by, and meaningful only on, the node holding the
message. A result row SHALL identify a message by the combination of its node, its
subscription and its message identifier, and SHALL NOT present the identifier alone as a
cluster-wide identity. Any action taken on a row SHALL carry that full identity.

#### Scenario: A row identifies its node and subscription

- **WHEN** a query returns messages from several subscriptions across several nodes
- **THEN** each row names the node and subscription it came from alongside its message identifier

### Requirement: Time predicates are expressed in broker time

Message timestamps are assigned by the broker, whose clock may differ from the
system's. A relative time predicate SHALL be resolved against the measured offset
for the node being queried, not against the system clock alone, so that a skewed
broker does not silently return nothing.

Where a target node's clock offset is unknown, the result SHALL state that the time
window could not be normalised for that node.

#### Scenario: A skewed broker still matches a relative window

- **WHEN** a query asks for messages from the last hour against a node whose clock is measurably offset
- **THEN** the window is resolved in that node's time and matching messages are returned

#### Scenario: An unmeasured offset is disclosed

- **WHEN** a relative time predicate targets a node whose clock offset has not been measured
- **THEN** the result states that the window was not normalised for that node

### Requirement: A query can be tailed live, and a tail is a sample

The system SHALL stream new messages matching a query as they are observed, until the client leaves or the stream
reaches its capped lifetime. A tail over targets that are not all captured SHALL read without mutating the broker or
consuming, and SHALL state, without dismissal, that it is a sample. A tail over fully captured targets SHALL say it
shows every message routed while capture was active, never for a partly covered target, and SHALL report estimated
unobserved messages.

#### Scenario: New matching messages stream to the client

- **WHEN** a tail is running and a matching message is enqueued
- **THEN** that message is delivered on the query's stream

#### Scenario: The sampling limitation is always stated

- **WHEN** a tail is running over subscriptions that are not captured
- **THEN** the interface states that messages consumed between observations are not shown, and the operator cannot dismiss that statement

#### Scenario: A captured tail states the stronger claim

- **WHEN** a tail is running over subscriptions every one of which is covered by an active capture subscription
- **THEN** the interface states that it is showing every message routed to those destinations while capture has been active, rather than the sampling statement

#### Scenario: Partial capture does not claim capture

- **WHEN** a tail's targets include one covered by capture and one that is not
- **THEN** the interface states the sampling limitation and names the target it cannot claim capture for

#### Scenario: A message consumed immediately is tailed when captured

- **WHEN** a message is routed to a captured destination and consumed before any poll could observe it
- **THEN** it is delivered on the tail's stream

#### Scenario: Disconnecting ends the tail

- **WHEN** a client disconnects from a tail
- **THEN** the tail stops and no further broker read is issued for it

### Requirement: The console is read-only and every query is audited

The dialect SHALL express no mutation; acting on a row SHALL go through the message operations with their dry run,
cap and audit. A query SHALL read only clusters where the caller holds the message read permission, and only
subscriptions in the caller's scope, saying when a matching subscription was excluded. Every query SHALL be audited
with its text, its targets, the sources and the rows, with classified literals masked and clear values served
counted.

#### Scenario: A mutating statement is not expressible

- **WHEN** an operator submits a statement that would delete or move messages
- **THEN** it is rejected at parse time as outside the dialect

#### Scenario: An out-of-scope subscription is named, not hidden

- **WHEN** a query's FROM pattern matches a subscription the caller has no access to on a searched cluster
- **THEN** the response states that a matching subscription was excluded by permission, rather than silently omitting it

#### Scenario: A query is audited

- **WHEN** an operator executes a query
- **THEN** an audit record is written with the query text, the resolved target count, the answering source and the row count

#### Scenario: A sensitive literal is masked in the audit record

- **WHEN** an operator runs a query comparing a classified property with a literal email address
- **THEN** the audit record's query text shows the literal masked

### Requirement: The console teaches its own syntax and its cost model

The page SHALL provide, without leaving it, the column catalogue per system, each system's wildcard rules, the
functions, and worked examples, each placed into the editor in one action without running it. The editor SHALL report
errors as the operator types. Before a run and on first load, the page SHALL state the clusters to be searched,
the pushdown split and the estimated cost.

#### Scenario: The syntax reference is reachable from the console

- **WHEN** an operator opens the Examples tab of the Queries panel
- **THEN** the column catalogue per system, the wildcard rules and runnable examples are shown without leaving the page

#### Scenario: An example is placed into the editor

- **WHEN** an operator chooses a worked example
- **THEN** that query is placed into the editor, its cost is shown, and it does not run

#### Scenario: A syntax error is reported before running

- **WHEN** an operator types a query with an unknown column
- **THEN** the error is reported against the query without the operator running it

#### Scenario: The cost is stated before the query runs

- **WHEN** an operator has typed a query requiring a body scan
- **THEN** the interface states that a scan is required and how many messages it estimates, before the query is run

### Requirement: A query is shareable

The query text and whether the tail is running SHALL be held in the address's fragment, so a search can be linked
and restored. A restored query SHALL show its scope and cost and SHALL NOT run until the operator runs it. A relative
time window SHALL stay relative in a link, and the page SHALL say so. Where the reader cannot read some clusters the
query names, the page SHALL say how many, naming none the reader cannot see.

#### Scenario: A console link restores the query

- **WHEN** an operator copies the page's link while a query is loaded and opens it elsewhere
- **THEN** the same query text is restored in the editor with its cost, and nothing runs

#### Scenario: A link names clusters the reader cannot read

- **WHEN** an operator opens a link whose query names five clusters, two of which they cannot read
- **THEN** the page states that 2 of 5 clusters cannot be read by them

### Requirement: Message bodies can be searched by word and phrase, with relevance ordering

The dialect SHALL provide a full-text predicate over the message body supporting whole
words, quoted phrases, and the exclusion of a term, and SHALL allow results to be ordered by
how well they match it.

The predicate SHALL be evaluated by the stored index and SHALL NOT be offered against a live
broker, which has no such facility. A query using it against a live broker SHALL be refused
with that reason, in the same way as any other index-only column.

Relevance ordering SHALL be available only when the query contains the full-text predicate,
and SHALL be refused with its reason otherwise.

#### Scenario: A phrase search matches only the phrase

- **WHEN** an operator searches for a quoted phrase
- **THEN** only messages whose body contains that sequence of words are returned

#### Scenario: An excluded term removes matches

- **WHEN** an operator searches for a term while excluding another
- **THEN** messages containing the excluded term are not returned

#### Scenario: Full-text against a live broker is refused with its reason

- **WHEN** a query uses the full-text predicate against the broker source
- **THEN** it is refused, naming the predicate and stating that it is answerable only from the stored index

#### Scenario: Relevance ordering without a full-text predicate is refused

- **WHEN** a query orders by relevance without a full-text predicate
- **THEN** it is refused with that reason

### Requirement: Query text is not carried in a URL

The system SHALL NOT transmit query text in a request URL: a query is submitted in a request body and its stream is
opened by reference. The page's restorable address MAY carry the query in its fragment, which a browser never sends,
and the fragment SHALL NOT be sent to error telemetry or any other endpoint. A query SHALL NOT be limited in length
by what a URL can carry.

#### Scenario: Query text is not in the request URL

- **WHEN** an operator runs any query, static or tailed
- **THEN** no request URL contains the query text

#### Scenario: A long query runs

- **WHEN** an operator runs a query longer than a URL can carry
- **THEN** it executes normally

#### Scenario: The fragment is not reported

- **WHEN** the page reports a console error while a query is in its fragment
- **THEN** the reported address carries no fragment

### Requirement: A running query can be stopped from the interface

While a query is executing, the interface SHALL offer a control that stops it, for a static
query as well as for a tail. An operator SHALL NOT have to navigate away to stop a query
that is fanning out across a cluster.

#### Scenario: A static query can be stopped

- **WHEN** a static query is executing
- **THEN** a control that stops it is available, and using it stops the broker reads

### Requirement: A result states its provenance per row and its coverage per node

Where a result can contain rows from more than one source, each row SHALL state which source
it came from, and a captured row SHALL be distinguishable from a sampled one — the first
records everything routed to a destination while capture was active, the second records only
what happened to be observed.

Coverage SHALL be reported per node. A result whose targets are captured on some nodes and
not others SHALL name the nodes it cannot answer for, rather than presenting the rows it has
as the answer.

#### Scenario: Captured and sampled rows are distinguishable

- **WHEN** a result contains both captured and sampled rows
- **THEN** each row states which it is

#### Scenario: Partial node coverage is named

- **WHEN** a query's targets are captured on one node and not on another
- **THEN** the result names the node it cannot answer for

### Requirement: The console retains what was run and can export what was returned

The system SHALL keep, on the server and per user, the queries that user ran in the last 30 days, with when each
ran, its clusters, its row count and its outcome, and SHALL reload one into the editor without running it. A user
SHALL be able to delete one entry or all of them, and history SHALL be deleted with its user. The rows of a result
SHALL be exportable in a machine-readable form.

#### Scenario: A previous query can be reloaded

- **WHEN** an operator selects a previously run query from the history
- **THEN** its text is loaded into the editor without being executed

#### Scenario: A result can be exported

- **WHEN** an operator exports a result
- **THEN** the rows are produced in a machine-readable form

#### Scenario: History expires

- **WHEN** a history entry is older than 30 days
- **THEN** it is deleted by the retention job and no longer listed

### Requirement: A tail can be paused without being stopped

While a tail is running, the interface SHALL allow it to be paused. While paused the tail
SHALL continue to receive rows and SHALL state how many have arrived, and resuming SHALL
present them without having lost any.

The interface SHALL NOT move the operator's position in the results while they are reading
rows above the newest.

#### Scenario: Pausing holds the view and counts what arrives

- **WHEN** an operator pauses a running tail and matching messages continue to arrive
- **THEN** the displayed rows do not change and the number of rows waiting is stated

#### Scenario: Resuming loses nothing

- **WHEN** an operator resumes a paused tail
- **THEN** the rows that arrived while it was paused are shown

### Requirement: Result rows and exports are governed

Every result row, whether streamed, tailed, or returned in the final result, SHALL carry content governed by the content policy for the caller, with each masked, dropped, withheld or clear-by-grant value identified. An export of results SHALL contain exactly the governed content the caller was shown, and the interface SHALL state that exported content is masked where it was masked on screen.

#### Scenario: A tailed row is governed

- **WHEN** a user without clear access tails a query over messages carrying card numbers
- **THEN** each streamed row shows the card numbers partially masked

#### Scenario: An export carries masked content

- **WHEN** a user without clear access exports results that contained masked values
- **THEN** the exported file contains the masked values, not originals

### Requirement: A predicate cannot reveal a masked value

For a caller without clear access on a cluster, a query SHALL be refused, naming the field and the cluster, when any
predicate in its boolean tree or its `GROUP BY` references a header, property or key the content policy classifies
there. Body and key predicates for such a caller SHALL be evaluated over governed content. The same dialect and
refusal SHALL filter a partitioned log's browse and tail.

#### Scenario: A predicate on a classified property is refused

- **WHEN** a user without clear access runs a query with a predicate on property `customerEmail`, which a rule classifies
- **THEN** the query is refused before execution with a reason naming `customerEmail`

#### Scenario: OR is not an existence oracle

- **WHEN** a user without clear access runs `WHERE status = 'X' OR customerEmail = 'a@b.c'`, where `customerEmail` is classified
- **THEN** the query is refused naming `customerEmail`, and no row reveals whether that value exists

#### Scenario: Grouping by a classified property is refused

- **WHEN** a user without clear access groups by a classified property
- **THEN** the query is refused naming the property

#### Scenario: A body search does not match a masked value

- **WHEN** a user without clear access searches bodies for a card number that appears in a message
- **THEN** the message does not match, because the predicate is evaluated over the masked body

#### Scenario: A browse filter on a classified property is refused

- **WHEN** a user without clear access filters a topic's browse on property `customerEmail`, which a rule classifies
- **THEN** the browse is refused with a reason naming `customerEmail`, and no record is read

### Requirement: The dialect's columns and plan codes are named by role
The dialect's catalogue SHALL name the columns that identify where a message is by role: `subscription`, `destination` and `orig_destination`, never one system's words for them. The planner's findings SHALL use role codes in the same way (`NO_SUBSCRIPTION_MATCHED`, `DESTINATION_SCOPED_CAPTURE`). A query using an old system-specific column name SHALL be rejected at parse time, naming the column to use.

#### Scenario: A query selects by subscription
- **WHEN** an operator runs a query that filters on the `subscription` column
- **THEN** it is accepted on a cluster of any system, and each returned row names its subscription

#### Scenario: An old column name is refused
- **WHEN** an operator runs a query that uses the column `queue`
- **THEN** it is rejected before any broker is contacted, and the message names `subscription`

### Requirement: The console queries Kafka topics and RabbitMQ streams live

On Kafka and RabbitMQ the search SHALL read topics and streams live and evaluate WHERE in Rahdar within the query's
limits. A Kafka row SHALL carry partition, offset, record time and timestamp type; a RabbitMQ row its exchange and
routing key. A RabbitMQ classic or quorum queue SHALL be refused by name with its fix unless capture covers it. The
message index SHALL be offered on Artemis, ActiveMQ Classic and RabbitMQ.

#### Scenario: A WHERE on a Kafka topic

- **WHEN** an operator queries a Kafka topic with a WHERE on a property
- **THEN** only the matching records come back, each with its partition, offset and timestamp type

#### Scenario: A classic RabbitMQ queue

- **WHEN** an operator queries a classic queue by name that capture does not cover
- **THEN** that target is refused, naming the queue, saying that RabbitMQ can browse only streams, and offering to use a stream or turn on capture

#### Scenario: A captured RabbitMQ queue

- **WHEN** an operator queries a quorum queue that capture covers
- **THEN** its rows come from the message index, marked captured

### Requirement: Message search is an estate page

Message search SHALL be an estate page under the estate's Messaging heading, opened with `g` then `w` from any
page. A cluster SHALL have no view of its own for it: the old cluster address SHALL redirect to the search scoped to
that cluster, and a queue, topic or stream page SHALL link to the search scoped to it, without running it. The page
SHALL be open to anyone with the message read permission on a cluster they can see; anyone else SHALL be told which
permission it needs.

#### Scenario: Reached from a cluster

- **WHEN** an operator on a cluster's Topology presses `g` then `w`
- **THEN** Message search opens with the estate sidebar and the header reading "All clusters"

#### Scenario: The old address redirects

- **WHEN** an operator opens `/clusters/prod-eu/sql`
- **THEN** Message search opens with `WHERE cluster = 'prod-eu'` in the editor, and nothing runs

#### Scenario: Searching from a queue

- **WHEN** an operator chooses "Search messages" on queue `orders` of cluster `prod-eu`
- **THEN** the editor holds `SELECT * FROM orders WHERE cluster = 'prod-eu'`, its cost is shown, and nothing runs

#### Scenario: No readable cluster

- **WHEN** a user without the message read permission on any cluster opens Message search
- **THEN** the page states that searching needs the message read permission on a cluster and who grants it, and offers no editor

### Requirement: A search spans the clusters the query names

A `cluster` column SHALL take `=`, `IN`, `<>` and `NOT IN`, and a `system` column SHALL name the broker kind. With
no predicate on `cluster` the scope SHALL be every cluster the caller can read whose system can answer. Each cluster
SHALL be read from its brokers or the message index, per target, under one budget for the whole query. The scope
SHALL be stated before the run, counting the clusters left out because they cannot browse or capture.

#### Scenario: No cluster clause searches every readable cluster

- **WHEN** a caller who can read 14 clusters, 2 of which cannot browse or capture, runs `SELECT * FROM orders`
- **THEN** 12 clusters are searched, and the scope says "12 clusters" and "2 left out" with a link to their Supported features

#### Scenario: A cluster list narrows the search

- **WHEN** a caller runs a query with `WHERE cluster IN ('prod-eu','prod-us')`
- **THEN** only those two clusters are read, and each returned row names its cluster

#### Scenario: A system narrows the search

- **WHEN** a caller runs a query with `WHERE system = 'kafka'`
- **THEN** only the Kafka clusters the caller can read are searched

### Requirement: Each cluster reports its own outcome

A search SHALL report for each cluster one of: running, complete, partial, failed, not searched (permission, budget
or busy), or not supported, with the messages examined, the rows matched, the source and, when it did not complete,
the cause and whether a retry can help. Rows from clusters that answered SHALL be kept when another fails, the search
SHALL then read partial, and a failed cluster SHALL be retryable on its own.

#### Scenario: One cluster fails and the rest answer

- **WHEN** a search covers four clusters and one is stopped
- **THEN** the rows of the other three are shown, the search reads "Partial", and the stopped cluster is named with its cause and a retry

#### Scenario: Retrying one cluster

- **WHEN** an operator retries the failed cluster of a partial search
- **THEN** only that cluster is read again, and its rows join the result

### Requirement: A query can count and group what it matched

The dialect SHALL accept `COUNT(*)` with `GROUP BY` over catalogue columns, `cluster`, `system`, `props.<name>`
and `body->>'<path>'`. Every count SHALL state how many messages it was counted over. The number of groups and of
histogram buckets SHALL be capped; a query over a cap SHALL say which cap it reached rather than drop groups silently.

For a query that returns messages, the result SHALL include a histogram of the matched messages over time, stacked by
cluster.

#### Scenario: Counting by cluster

- **WHEN** an operator runs `SELECT cluster, COUNT(*) FROM orders WHERE status = 'FAILED' GROUP BY cluster`
- **THEN** each cluster's count is returned with the number of messages examined to produce it

#### Scenario: Too many groups

- **WHEN** a grouped query produces more groups than the cap
- **THEN** the result shows the groups up to the cap and states that the group cap was reached

### Requirement: An error points at its place in the query and offers its fix

A query that cannot be accepted SHALL be refused with the range of the query text at fault, a stable code, a reason
and, where one exists, one or more fixes, each an exact edit of the text. A near-miss SHALL be suggested for
columns, subscriptions, functions and clusters. The interface SHALL report these as the operator types, before a run.

#### Scenario: A misspelt column

- **WHEN** an operator types `WHERE staus = 'FAILED'`
- **THEN** the error marks `staus`, says the column is unknown, and offers "Use status", which replaces it

#### Scenario: An unknown cluster

- **WHEN** an operator names a cluster that does not exist
- **THEN** the error marks the name and says the cluster is unknown, without saying whether a cluster of that name exists for anyone else

### Requirement: Completion knows the estate and the messages

The editor SHALL complete, by position: visible clusters, their subscriptions, columns for the systems in scope,
keywords, functions, and header, property and JSON-path names and values from a few sampled messages. Sampled values
SHALL be governed for the caller like result rows, after the caller's access to each cluster is checked, SHALL be
labelled as sampled and masked where policy masks, and SHALL never serve one caller's clear values to another.

#### Scenario: Completing a property name

- **WHEN** an operator types `props.` in a query over `orders`
- **THEN** the property names seen in sampled `orders` messages are offered, with a note that they come from a sample

#### Scenario: A masked value is not offered in clear

- **WHEN** a caller without clear access asks for values of a classified property
- **THEN** the values offered are masked

#### Scenario: Another caller's sample is not reused in clear

- **WHEN** a caller with clear access sampled a field and a caller without clear access then completes the same field
- **THEN** the second caller is offered masked values only

### Requirement: Queries can be saved and shared

An operator SHALL be able to save a query by name as Private or Shared. Only its owner SHALL edit, rename, share or
delete it. A Shared query's text SHALL be visible to everyone who can open the page, and the interface SHALL say so
when sharing. A cluster named in a shared query SHALL be shown only to a viewer who can see that cluster. Running a
saved query SHALL check every cluster for the person who runs it.

#### Scenario: A shared query runs under the runner's permissions

- **WHEN** an operator runs a query another operator shared, naming a cluster the runner cannot read
- **THEN** that cluster is not searched for the runner and is reported as not searched because of permission, or as unknown when the runner cannot see it

#### Scenario: Only the owner changes a saved query

- **WHEN** an operator who does not own a shared query tries to edit or delete it
- **THEN** the change is refused and the query is unchanged

### Requirement: Key, partition and offset are columns of a log's records

A query SHALL be able to use `key`, `partition` and `offset` in WHERE, SELECT, GROUP BY and ORDER BY. A Kafka record
SHALL have all three and a RabbitMQ stream record an offset; on any other message, including every queue and the
index, they SHALL be NULL. A target that lacks a column a top-level AND condition needs SHALL be left out of the plan
before anything is read, and a cluster left with nothing to read SHALL be reported as not searched with the reason.

#### Scenario: A key condition reads only the clusters that have keys

- **WHEN** an operator searches a Kafka cluster and an Artemis cluster with `WHERE key = 'x'`
- **THEN** only the Kafka topics are read, and the Artemis cluster is reported not searched because it has no key and the query needs one

#### Scenario: A masked key is refused

- **WHEN** a key is covered by a masking rule and the caller has no clear access
- **THEN** a condition, grouping or ordering on it is refused like any masked field

#### Scenario: A comparison leaves a NULL out

- **WHEN** a condition compares a column the message lacks (`key = 'x'`, `IN`, `LIKE`, `BETWEEN` or `IS NOT NULL`)
- **THEN** the row is left out, and `key IS NULL` keeps it

#### Scenario: A condition that keeps NULL rows keeps every cluster

- **WHEN** the condition is `key IS NULL`, or an OR that names `key`
- **THEN** every cluster is read and the plan says which of them have no key

### Requirement: ORDER BY orders the rows of every cluster together

A query with ORDER BY SHALL read every cluster in scope before it cuts to its LIMIT, and SHALL order the rows of all
clusters together, by cluster name and system name too, and by relevance for `match_rank`. The final event SHALL name
the rows that are the answer, in order, and the grid SHALL show them in that order. Each row SHALL carry an identity
made by the server, so the same message id on two partitions or two nodes is never one row, and a message id SHALL be
sent as text.

#### Scenario: A LIMIT keeps the best rows of the estate

- **WHEN** an operator orders by timestamp descending with a LIMIT across three clusters
- **THEN** the rows shown are the newest of all three clusters together, not the first rows to arrive

#### Scenario: Two Kafka partitions with the same offset

- **WHEN** records of partition 0 and partition 1 both have offset 7
- **THEN** both rows are shown, each its own

### Requirement: FROM and the Kafka body are read the way each system reads them

FROM SHALL read Kafka and RabbitMQ `*` as any characters, Artemis `*` as one word and `#` as any words, ActiveMQ Classic `*` as one segment and `>` as the rest, and a lone `*` as every queue or topic. A bare wildcard name SHALL be read without quotes, and `regex('…')` SHALL be matched against subscription names on every system, bounded in steps. A Kafka record decoded through the schema registry SHALL be searched and shown as its JSON, and a plain JSON record as itself.

#### Scenario: A lone star on ActiveMQ Classic

- **WHEN** an operator searches `FROM *` on an ActiveMQ Classic cluster
- **THEN** every queue of the cluster is searched

#### Scenario: A plain JSON record on a cluster with a schema registry

- **WHEN** a Kafka record was produced as plain JSON on a topic bound to the json serde or to none
- **THEN** its body is shown and searched as that JSON, not reported as not decoded

### Requirement: Time is bounded the way each system can bound it

A time predicate SHALL bound the read where the system allows it: Kafka SHALL start each partition at the first
offset at or after the start time; a RabbitMQ stream SHALL start at the named time, to the second; Artemis and
Classic SHALL carry the bound in the selector. The interface SHALL name the timestamp each system searches, with the
Kafka timestamp type.

#### Scenario: A Kafka time window seeks

- **WHEN** an operator searches a Kafka topic for the last 15 minutes
- **THEN** each partition is read from the offset for that time, and the messages examined are those after it, not the whole log

### Requirement: Each system is searched in its own terms

The search SHALL read each system in its own terms and state each system's limit in words naming that system:
Kafka topics by partition and offset, Artemis and Classic queues by browse with a selector, RabbitMQ streams by
offset. Rows SHALL carry each system's own columns: Kafka key, partition, offset and timestamp type; RabbitMQ exchange
and routing key; JMS priority, type and group. FROM SHALL match with each system's wildcard rules.

#### Scenario: A RabbitMQ queue is refused by name

- **WHEN** a search covers a RabbitMQ classic queue `payments` that capture does not cover
- **THEN** that target is refused naming `payments` and the fix, and the rest of the search runs

### Requirement: An export cannot carry a formula

An exported CSV SHALL contain only governed rows, and a string cell beginning with `=`, `+`, `-`, `@`, a tab or a
carriage return SHALL be prefixed with a single quote.

#### Scenario: A body starting with a formula

- **WHEN** an operator exports a result whose body cell starts with `=HYPERLINK(`
- **THEN** the exported cell starts with `'=HYPERLINK(`

### Requirement: Search holds under load

A search SHALL take one heavy-request permit for its caller and one permit per cluster it reads, counted across
replicas, so that many callers cannot pile onto one cluster. A caller over the permits SHALL be refused with how many
searches are running and when to retry. A stream SHALL have a capped lifetime and release every permit and stop every
read when it completes, errors, times out or is abandoned.

#### Scenario: A busy cluster refuses the next search

- **WHEN** a cluster's permits are all held by running searches and another search targets it
- **THEN** that cluster reads "Not searched: busy" with when to retry, and the other clusters are searched

#### Scenario: Abandoning releases the permits

- **WHEN** a caller closes the page while a search is running
- **THEN** no further broker read is issued and every permit it held is released

### Requirement: A tail is limited in scope and rate

A tail SHALL cover one cluster, or only targets the message index covers; a wider tail SHALL be refused before it
starts, naming what blocks it and offering the fix. A tail SHALL be capped in rows per second and SHALL say when the
cap held rows back. A tail SHALL re-check the caller's permission on every cluster when it opens and on every poll,
and a revoked cluster SHALL drop out and be reported as not searched.

#### Scenario: A wide tail is refused with its fix

- **WHEN** an operator tails a query covering three clusters whose targets are not all captured
- **THEN** the tail is refused before it starts, naming the clusters that block it and offering to narrow to one cluster

#### Scenario: A revoked cluster drops out of a tail

- **WHEN** the caller's read permission on a tailed cluster is revoked while the tail runs
- **THEN** that cluster stops being read on the next poll and is reported as not searched because of permission

### Requirement: A cluster the caller cannot see is never revealed

A cluster the caller cannot see SHALL be absent from the page, the completion, the results and the errors; naming it
SHALL give the same "unknown cluster" error as a name that does not exist. A cluster the caller sees without the
message read permission SHALL be listed disabled with the permission it needs, and SHALL be reported as not searched
because of permission when a query names it, also when the request comes straight to the API.

#### Scenario: An unseen cluster is not revealed

- **WHEN** a caller names a cluster they cannot see in `WHERE cluster = 'x'`
- **THEN** the error is the same "unknown cluster" error a nonexistent name gets, and no read of that cluster happens

#### Scenario: A crafted request for an unreadable cluster is refused by the server

- **WHEN** a caller who can see cluster `prod-us` without the read permission sends a query naming it directly to the API
- **THEN** `prod-us` is not read and the result reports it as not searched because of permission

### Requirement: A search is audited once and per cluster

Every search SHALL write one audit record naming the clusters it touched, and one record per cluster touched sharing
the search's id, so that an auditor scoped to one cluster sees that cluster's part. Reading sampled values for
completion SHALL be audited once per sample read, not once per keystroke.

#### Scenario: A search over two clusters is audited

- **WHEN** an operator executes a query over two clusters
- **THEN** one audit record names both clusters, and one record per cluster shares its id

### Requirement: A Classic browse window is named per queue

When a search reads an ActiveMQ Classic queue deeper than the broker's browse page size, the cluster's outcome SHALL
name the queue, the page size and how many messages the broker returned, and SHALL offer capture as the way to search
past it.

#### Scenario: A Classic browse stops at its window

- **WHEN** a search reads a Classic queue deeper than the broker's browse page size of 400
- **THEN** the cluster's outcome names the queue, says the broker returns at most 400 messages to a browse, and offers capture
