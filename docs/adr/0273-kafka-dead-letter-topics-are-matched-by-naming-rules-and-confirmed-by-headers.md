# ADR-0273: Kafka dead-letter topics are matched by naming rules and confirmed by headers

- **Status**: accepted
- **Date**: 2026-12-20
- **Deciders**: Mahdi Amirabdollahi
- **Change**: `openspec/changes/137-kafka-dead-letter-naming-rules`
- **Amends**: [ADR-0242](0242-a-dead-letter-topic-is-declared-by-the-broker-or-mapped-by-an-operator.md) (a dead-letter topic now has three sources; names are no longer only suggestions)
- **Relates to**: [ADR-0239](0239-discovery-caches-destination-names-and-dead-letter-destinations.md), [ADR-0243](0243-a-log-transfer-is-a-cursor-over-pinned-offsets-at-least-once.md), [ADR-0254](0254-the-schema-is-baselined-and-upgrades-in-place.md)

## Context

ADR-0242 listed a Kafka dead-letter topic only when a share group declared it or an operator mapped it, and offered name matches (`*.dlt`, `*-dlq`, `dlq.*`) as suggestions. Operators opened the Dead letters view of a cluster full of `orders.dlq` and `payments-dlt` and saw an empty list: Kafka does not mark a dead-letter topic, share groups that name one are rare, and a suggestion nobody opened listed nothing. A name is not proof, though: `audit.deadletter` may be an application's topic, and a re-drive that sends records to a wrong guess puts them in the wrong place.

Discovery already lists every topic name into `destination_name` every minute without a broker read beyond the listing. `platform` cannot import a feature, so it cannot know a cluster's rules. The origin headers of dead-lettered records (`kafka_dlt-original-topic` and others) are already read by `DeadLetterOrigins` for a re-drive.

## Decision

- A Kafka cluster's Dead letters list has three sources, one row per topic, with the precedence mapping, then exclusion, then the brokers' declaration, then a naming rule. An operator's mapping and a share group's declaration are as in ADR-0242; the third source is a **naming rule match**, labelled `convention`.
- **Rules** are twelve built-ins kept in code (`{origin}.dlq`, `{origin}-dlq`, `{origin}_dlq`, `dlq.{origin}`, `dlq-{origin}`, `{origin}.dlt`, `{origin}-dlt`, `{origin}_dlt`, `{origin}.deadletter`, `{origin}-dead-letter`, `{origin}.dead-letter`, `error.{origin}.{group}`) and up to 50 of a cluster's own, in the fixed order built-ins first, the first enabled match winning. A cluster stores only its switches on built-ins and its own rules (`dead_letter_rule`), so a release can add a built-in without a migration. A rule is a pattern, not a regular expression: at most 120 characters of letters, digits, dots, hyphens and underscores, `{origin}` exactly once, `{group}` at most once, never adjacent, with at least one literal character. It compiles to quoted literals around one unbounded group, ignoring case, so no rule can backtrack catastrophically. Matching runs in memory at read time over the cached topic names; Kafka's `__` internal topics are skipped; no match list is stored.
- A match is a statement about a name, so it is **confirmed by a bounded header check**: every minute, for the rule-matched topics that are due (never probed, unconfirmed and last probed over 15 minutes ago, or probed over a day ago), at most 10 topics per cluster per run, three partitions of each with records and the five newest records of each, read through the gateway and its per-cluster rate limit. A topic whose partitions did not move is not read again. Only origin topic names that pass a topic-name check are kept (at most five), in `dead_letter_probe`, a disposable cache; no body, key or other header is stored or logged. Confirmation is sticky while the row lives, and the row of a topic that stops matching, or is excluded or mapped, is deleted. Rule-matched topics that the check did not confirm are still listed, as matched by name.
- An operator may **exclude** a topic from the list (`dead_letter_exclusion`, `dead-letter:manage`, audited as `DEAD_LETTER_EXCLUDE` and `DEAD_LETTER_INCLUDE`) and include it again. A mapped topic cannot be excluded, and mapping an excluded topic lifts the exclusion (audited as an inclusion with the reason `mapped`), so the two never coexist. A mapping's origins are optional.
- A re-drive resolves a record from its headers, then a mapping's single origin, and **only when the operator acknowledges it** from the topic's name: the preview groups those records as resolution `NAME` and raises the warning `name-resolved-records`, which the execute step refuses without. A mapping, even without origins, takes precedence over the name, and the origin must exist.
- The suggestions endpoint is removed; its rows are the `convention` rows of the list.
- The rules, the matching, the exclusions and the check live in `feature/messages`, which owns the dead-letter view; `platform/scrape` keeps listing names and nothing more.

## Consequences

- A cluster's `orders.dlq` and `orders-dlt` topics appear without anyone mapping them, on any broker version, and the common conventions need no configuration.
- A topic that only looks like a dead-letter topic is listed until it is excluded or its rule switched off; the row says it is matched by name until headers confirm it, and a re-drive never sends to a name without an acknowledgement.
- A cluster with thousands of matched topics takes hours for the check to confirm them all; nothing is hidden meanwhile, only labelled later.
- The check reads record content the operator may not be allowed to read. It keeps only topic names that pass a strict check, and the view still filters rows by what the caller may read.
- Three tables are added (expand only, ADR-0254); the previous release ignores them. A plan previewed with a name-derived origin carries two new properties that an older replica ignores, and the older replica leaves those records unsent.
- The HTTP API breaks: `GET .../mappings/suggestions` is gone.

## Alternatives considered

- **Names as suggestions only (ADR-0242).** Operators saw an empty list; the safety it bought is kept by labelling and by the acknowledgement at re-drive.
- **Operator-written regular expressions.** A rule could backtrack catastrophically, and a regular expression is unreadable in a table; the placeholder grammar reads as a topic name.
- **Searching every topic for origin headers.** An unbounded number of broker reads on every cluster; only topics a rule matched are sampled, and only a few records of each.
- **Storing the matches at discovery time.** Stale as soon as a rule changes; matching over cached names at read time cannot go stale and costs no broker read.
- **A discovery step in `platform/scrape` for the rules.** A kernel-level contract for a single consumer; the feature that owns the view owns the rules.
- **Seeding a row per built-in rule per cluster.** A release could not add a built-in without a data migration.
