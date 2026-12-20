# Proposal: Kafka dead-letter topics are matched by naming rules and confirmed by their headers

## Why

On a Kafka cluster, Dead letters says "No dead-letter topic is known" even when the cluster has topics such as
`orders.dlq`. ADR-0242 lists a topic only when a share group declares it (recent brokers only) or an operator maps it;
name matches are hidden suggestions that cover only `*.dlt`, `*-dlq` and `dlq.*`, and only when the origin topic
exists under the exact name, so Spring Kafka's `*-dlt`, `*.dlq`, `*_dlq`, `*.deadletter` and Spring Cloud
Stream's `error.<destination>.<group>` are all missed. The empty state even says "Rahdar never guesses from a topic's
name" right above a list of guesses. The user decided (2026-12-20) on naming rules plus a header check: a topic a rule
matches is listed and labelled, and a few of its newest records confirm it.

## What Changes

- Dead letters on a log system (Kafka) gets a third source, **Matched by name**, beside the broker's declaration and the
  operator's mapping. Its evidence is "named like one" or "confirmed by headers", and its origin is "unknown" until
  headers or a mapping name one.
- Twelve **built-in naming rules**, on by default and case-insensitive, with `{origin}` (and `{group}` for Spring
  Cloud Stream) as placeholders. Each cluster can switch a built-in off and add its own rules; rules need
  `dead-letter:manage` and are audited as `DEAD_LETTER_RULE_SET`. A live preview shows the topics a rule would match.
- A bounded **header check**: a background job reads at most 5 newest records from at most 3 partitions of a matched
  topic, at most 10 topics per cluster per minute, and marks it confirmed when a record carries an origin header.
- **The operator curates the list.** "Map a dead-letter topic" becomes "Add a dead-letter topic", whose origins are now
  optional. A topic a rule or the broker named can be **excluded** (`DEAD_LETTER_EXCLUDE`) and **included again**
  (`DEAD_LETTER_INCLUDE`) from an "Excluded topics" disclosure. Precedence: mapping > exclusion > broker > rule.
- **Re-drive** resolves a record with no origin header and no mapping from the topic's name only when the operator
  acknowledges the new warning `name-resolved-records` in the preview, which groups those records as "resolved from
  the topic name" (resolution `NAME`).
- **BREAKING**: `GET /clusters/{id}/dead-letters/mappings/suggestions` and the `DeadLetterSuggestion` schema are
  removed; rule matches are listed rows in `GET /clusters/{id}/dead-letters`. `DeadLetterDestination.source` gains
  `convention`; `DeadLetterMappingRequest.origins` may be empty.
- New problem types `invalid-dead-letter-rule` and `dead-letter-topic-mapped`.
- A new ADR-0273 amends ADR-0242: re-drive still never guesses without the operator's confirmation, but the list may
  use names.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `dlq-management`: the Kafka dead-letter listing (three sources, naming rules, header check, exclusions), the
  operator's mapping (optional origins) and re-drive resolution (from the topic name, acknowledged), and the Kafka Dead
  letters screen that presents them.

## Impact

- Backend, `feature/messages`: `DeadLetterMappings` (suggestions removed, optional origins, lifts an exclusion),
  new `DeadLetterConventions` (rules, grammar, matching), new `DeadLetterExclusions`, new `DeadLetterProbe`
  (scheduled job), `DlqService` (merge), `DeadLetterController` (rules, preview, exclusions), `MessageViews`,
  `MessagesProblems`, three new changesets (`dead_letter_rule`, `dead_letter_exclusion`, `dead_letter_probe`).
- Backend, `platform/scrape`: `DestinationNames` gains a whole-cluster read and its listing status.
- Backend, `feature/transfer`: `LogTransferService`, `LogCopyRunner`, `LogTransferViews.Resolution.NAME`.
- Web: `features/messages` (Dead letters screen, new Naming rules and Excluded topics parts, form copy),
  `features/transfer/LogCopyDialog.tsx` (the new resolution's hint), regenerated `schema.d.ts` / `openapi.json`.
- Docs: ADR-0273, ADR-0242 marked amended, `docs/problems.json` regenerated.
- OpenBroker: nothing. Broker load: at most 10 topics x 3 partitions x 5 records per cluster per minute, through the
  per-cluster rate limiter.
- ADRs relied on: ADR-0239 (discovery cache), ADR-0242 (amended), ADR-0243 (a re-drive is a copy), ADR-0078 (audit),
  ADR-0260 (problem types), ADR-0254 (expand-only schema).
