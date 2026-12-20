# Design: Kafka dead-letter topics are matched by naming rules and confirmed by their headers

See proposal.md for why. The API contract and the UI contract come first, so the backend and the web can be built at
the same time from this file. Decisions and their rejected alternatives follow.

## Context

- `DlqService.view` (feature/messages) merges the discovery cache's declared topics (`DeadLetterCache`, ADR-0239)
  with the operator's `dead_letter_mapping` rows. Name matches live only in `DeadLetterMappings.suggestions()`
  (three hard-coded patterns, origin must exist under the exact name) and are served by
  `GET /dead-letters/mappings/suggestions`.
- Discovery (`platform/scrape/DiscoveryReads`, every minute) lists every destination name into `destination_name`
  through the gateway. `platform` cannot import `feature`, so it cannot know a cluster's rules.
- Re-drive is a log copy in `feature/transfer` (`LogTransferService.redriveTargets`, `LogCopyRunner.targetOf`),
  which already depends on `feature/messages` (`DeadLetterMappings.mappingOf`). The preview raises findings; a
  `WARN` must be acknowledged before execute (`TRANSFER_UNACKNOWLEDGED`). The plan in the approved brief named
  `MessageService`; the re-drive code is in fact in `feature/transfer`, so that is where it changes.
- `KafkaDeadLetterOrigins.HEADERS` (system/kafka) names the origin headers, behind the neutral
  `platform.broker.DeadLetterOrigins` extension. `BrokerMessages.browseLog` reads a partition from a position
  through the gateway, so the per-cluster rate limiter applies.
- No MCP tool reads the dead-letter view today (checked: `feature/messages/mcp`, `platform/mcp`); the transfer MCP
  preview returns `LogTransferRunView`, so the new resolution reaches MCP through it.

## Goals / Non-Goals

**Goals:** list rule-matched topics on a log system; let each cluster switch built-ins off and add rules; confirm a
match from a bounded header sample; let the operator add any topic, exclude one and include it again; keep re-drive
from ever sending a record to a name-derived topic without the operator acknowledging it.

**Non-Goals:** searching every topic for origin headers (only rule matches are sampled); rules on Artemis, RabbitMQ or
ActiveMQ Classic (their dead-letter destinations come from configuration); an MCP tool for the dead-letter list (none
exists; adding one is its own change); renaming `dead_letter_mapping`; regex rules.

## API contract

All paths are under `/api/v1/clusters/{clusterId}/dead-letters`. Reads need the cluster to be visible
(`requireVisible`); every write needs `dead-letter:manage` and is audited before it acts (ADR-0078). Rules, preview
and exclusions answer `409 unavailable-on-system` (`BrokerProblems.UNAVAILABLE_ON_SYSTEM`) on a cluster whose system
provides no `DeadLetterTopics` extension (every system but Kafka today).

### `GET /` → `DeadLetterView` (changed)

```
DeadLetterView {
  destinations: DeadLetterDestination[]            // required
  settingsAvailable: boolean                       // required; see below
  naming: DeadLetterNaming | null                  // NEW; null on a system without dead-letter topics (Artemis …)
}
DeadLetterNaming {                                  // NEW
  topicNamesListed: boolean       // required; false when discovery has never listed the cluster's topics
  topicNamesFailure: string|null  // the last listing failure, from discovery_status.destinations_failure
  enabledRules: int               // required; built-ins switched on + custom rules switched on
  excluded: int                   // required; rows in dead_letter_exclusion for the cluster
}
DeadLetterDestination {             // existing fields unchanged unless marked
  id, kind, kindLabel, name, purpose, subscriptions, depth, redrivenThrough, mappingId
  source: "broker" | "operator" | "convention"     // CHANGED: allowableValues adds "convention"
  origins: string[]                // CHANGED meaning for convention rows: the origin topics seen in headers (ids);
                                   //   operator rows: the mapping's origins (may now be empty); broker rows: []
  evidence: "name" | "headers" | null   // NEW; convention rows only: headers once a sampled record named an origin
  rule: string | null                   // NEW; convention rows only: the pattern that matched, e.g. "{origin}.dlq"
  nameOrigin: string | null             // NEW; convention rows only: the canonical id of the topic the rule reads
                                        //   from the name, when that topic exists; null = unknown
}
```

- `settingsAvailable` on a log system is true when the declared topics were ever read, or the topic names were ever
  listed, or a mapping exists. When it is false no row is inferred.
- Rows: broker-declared (when read), then mapped, then rule-matched, one row per topic, filtered by the caller's
  readable destinations as today. Precedence per topic: mapping (source `operator`) > exclusion (row dropped) > broker
  declaration (`broker`) > rule match (`convention`). An excluded topic is never listed unless mapped, and a mapping
  removes the topic's exclusion (below), so the two never coexist.

### Rules

```
DeadLetterRule {
  id: string            // "builtin:<key>" for a built-in, the row's uuid for a custom rule
  pattern: string       // e.g. "{origin}.dlq"
  builtin: boolean
  enabled: boolean
  convention: string|null   // built-ins only: "Common", "Spring Kafka", "Spring Cloud Stream"
  matches: int|null     // topics the caller may read that this rule matches now (first-match order applies);
                        //   null when the topic names were never listed
  createdBy: string|null    // custom rules only
  createdAt: string|null    // custom rules only (ISO instant)
}
DeadLetterRuleRequest { pattern: string }          // @NotBlank
DeadLetterRuleSwitch { enabled: boolean }          // @NotNull
DeadLetterRulePreview {
  matches: DeadLetterRuleMatch[]   // at most 20, by topic name
  total: int                       // every match the caller may read
}
DeadLetterRuleMatch {
  topic: string           // canonical id
  name: string
  origin: string|null     // canonical id when the {origin} topic exists, else null
  listedAs: "broker" | "operator" | "convention" | "excluded" | null  // how the topic is shown today; null = not listed
}
```

| Method and path | Body | Answer | Audit |
| --- | --- | --- | --- |
| `GET /rules` | | `PagedView<DeadLetterRule>`: built-ins in the fixed order below, then custom rules by `createdAt` | |
| `POST /rules` | `DeadLetterRuleRequest` | `201 DeadLetterRule` (enabled) | `DEAD_LETTER_RULE_SET` `{change: "add", pattern}` |
| `PUT /rules/{ruleId}` | `DeadLetterRuleSwitch` | `200 DeadLetterRule` | `DEAD_LETTER_RULE_SET` `{change: "enable"\|"disable", ruleId, pattern}` |
| `DELETE /rules/{ruleId}` | | `204`; a built-in → `409 invalid-dead-letter-rule` | `DEAD_LETTER_RULE_SET` `{change: "remove", ruleId, pattern}` |
| `GET /rules/preview?pattern=` | | `DeadLetterRulePreview`; an invalid pattern → `400 invalid-dead-letter-rule` with `field: "pattern"` | |

An unknown `ruleId` answers `404 not-found` (`NotFoundException`). Switching a rule to the state it already has is
a no-op that still answers 200 and audits nothing.

### Exclusions

```
DeadLetterExclusion { topic: string /* canonical id */, name: string, createdBy: string, createdAt: string }
DeadLetterExclusionRequest { topic: string }       // @NotBlank
```

| Method and path | Body | Answer | Audit |
| --- | --- | --- | --- |
| `GET /exclusions` | | `PagedView<DeadLetterExclusion>` by name, readable topics only | |
| `PUT /exclusions` | `DeadLetterExclusionRequest` | `200 DeadLetterExclusion`; idempotent (an existing row is returned unchanged, no audit) | `DEAD_LETTER_EXCLUDE` `{topic}` |
| `DELETE /exclusions?topic=<id>` | | `204`; no such row → `404 not-found` | `DEAD_LETTER_INCLUDE` `{topic}` |

- `PUT` checks `dead-letter:manage` on the topic (`requireResource`, as a mapping does), that the id parses and
  names a partitioned kind (`unknown-topic` / `not-a-log`, field `topic`), but not that the topic still exists:
  hiding a topic deleted a moment ago is harmless. A topic with a mapping answers `409 dead-letter-topic-mapped`.
- `DELETE` checks `dead-letter:manage` on the topic.

### Mappings (changed)

- `DeadLetterMappingRequest.origins` loses `@NotEmpty`; null reads as `[]`. A mapping with no origins resolves
  records only from their headers.
- `PUT /mappings` on a topic that has an exclusion deletes the exclusion in the same transaction and records a
  `DEAD_LETTER_INCLUDE` audit event with `{topic, reason: "mapped"}`.
- `GET /mappings/suggestions` and `DeadLetterSuggestion` are **removed** (breaking).

### Re-drive (transfer, changed)

- `LogTransferViews.Resolution` gains `NAME`. `LogTarget` rows are keyed by (topic, resolution), so one topic may
  appear twice: once for records whose headers named it and once for records resolved from the name.
- New `WARN` finding `name-resolved-records`: "<n> records name no origin. They go to <origin>, read from this
  topic's name by the rule <pattern>." It must be acknowledged like any warning.
- The `no-origin` refusal's text becomes: "None of these records says where it came from, no mapping names a single
  origin topic, and the topic's name gives none that exists. Add the topic with its origin first."

### Problem types (`MessagesProblems`, ADR-0260)

| Slug | Title | Status | Description |
| --- | --- | --- | --- |
| `invalid-dead-letter-rule` | That naming rule cannot be saved | 400, 409 | The pattern breaks the rule grammar (400, `field: "pattern"`), repeats an existing rule (409), exceeds the 50 custom rules a cluster keeps (409), or names a built-in rule to remove (409). The detail says which. |
| `dead-letter-topic-mapped` | That topic is mapped by an operator | 409 | A mapped dead-letter topic cannot be excluded. Remove the mapping first. |

## Naming rules

### Built-in rules (fixed order; the first enabled match wins)

| Key | Pattern | Convention |
| --- | --- | --- |
| `origin.dlq` | `{origin}.dlq` | Common |
| `origin-dlq` | `{origin}-dlq` | Common |
| `origin_dlq` | `{origin}_dlq` | Common |
| `dlq.origin` | `dlq.{origin}` | Common |
| `dlq-origin` | `dlq-{origin}` | Common |
| `origin.dlt` | `{origin}.dlt` | Spring Kafka |
| `origin-dlt` | `{origin}-dlt` | Spring Kafka |
| `origin_dlt` | `{origin}_dlt` | Spring Kafka |
| `origin.deadletter` | `{origin}.deadletter` | Common |
| `origin-dead-letter` | `{origin}-dead-letter` | Common |
| `origin.dead-letter` | `{origin}.dead-letter` | Common |
| `error.origin.group` | `error.{origin}.{group}` | Spring Cloud Stream |

### Grammar (one source, mirrored in the web for blur validation)

- At most 120 characters. Characters: `[A-Za-z0-9._-]` and the placeholders `{origin}` and `{group}`.
- `{origin}` exactly once; `{group}` at most once; the two never adjacent; at least one literal character.
- Compiled as `^` + each literal run through `Pattern.quote` + `{origin}` → `(.+)`, `{group}` → `([^.]+)` + `$`,
  with `CASE_INSENSITIVE`. One unbounded group and quoted literals: no catastrophic backtracking is possible.
- Equality for duplicates is case-insensitive on the pattern text, built-ins included.
- Messages (the `detail`, and the same words on the web field):
  - "Use {origin} once, where the original topic's name goes."
  - "Use {group} at most once."
  - "Put at least one character between {origin} and {group}."
  - "Add the characters that make it a dead-letter topic's name, such as .dlq."
  - "Use only letters, digits, dots, hyphens, underscores, {origin} and {group}."
  - "Keep the pattern to 120 characters."
  - "That rule already exists." (409) / "A cluster keeps at most 50 rules of its own. Remove one first." (409) /
    "A built-in rule can be switched off, not removed." (409)

### Matching

- Candidates are the cluster's destination names of a partitioned kind from `destination_name`; names starting with
  `__` (Kafka's internal topics) are skipped.
- Each candidate is tested against the enabled rules in order; the first match wins and names the row's `rule`.
- The origin text is the `{origin}` group. It resolves to a topic by exact name first, then by a single
  case-insensitive match; otherwise `nameOrigin` is null ("unknown"). `{group}` is matched and ignored.
  `error.orders.v2.billing` reads origin `orders.v2`.
- Matching runs in memory at read time over the cached names (no broker read); 10 000 topics x 12 rules is a few
  milliseconds.

## Header check (the probe)

- `DeadLetterProbe` in feature/messages, a `ScheduledJob.fixedDelay("messages.dead-letter-probe", …,
  Scope.INSTALLATION, 1 min)`. For each registered cluster with `DeadLetterTopics`, `DeadLetterOrigins` and
  `LogBounds` extensions whose topic names were listed:
  1. Compute the rule matches (as the view does), minus mapped and excluded topics.
  2. Due topics: never probed; or unconfirmed and probed more than 15 minutes ago; or probed more than 24 hours ago.
     Never-probed first, then oldest `probed_at`. **At most 10 topics per cluster per run.**
  3. Per topic: one `LogBounds.partitions` read. If the ends equal the stored `ends`, only `probed_at` moves.
     Otherwise pick at most **3 partitions** with records (largest end first) and read at most **5 newest records**
     from each (`BrokerMessages.browseLog` from `max(start, end - 5)`, size 5, no filter).
  4. Ask `DeadLetterOrigins.originTopic(headers)` per record. Keep a value only if it matches `[A-Za-z0-9._-]{1,249}`;
     keep at most 5 distinct origins (sorted). No body or other header value is stored or logged.
  5. Upsert `dead_letter_probe`: `confirmed` becomes true when any record named an origin and stays true (sticky)
     while the row lives; `origins` is the union, capped at 5; `ends` and `probed_at` are replaced.
  6. Delete the cluster's probe rows for topics that no longer match (renamed, deleted, rule switched off, excluded or
     mapped).
- A broker failure on one topic is logged at debug and leaves its row as it was; the run goes on with the next topic.
  A failure of the whole cluster (unreachable) leaves every row as it was.
- Origin ids are built as the dead-letter topic's kind plus the header's name, as `LogTransferService.topicOf` does.
- Bound: 10 x (1 + 3) broker calls per cluster per minute at most, through the gateway's per-cluster rate limiter.

## Persistence (feature/messages, expand only, ADR-0254)

Three changesets, one concern each, under `src/main/resources/db/changelog/feature/messages/changes/`, ids
`rahdar:feature-messages-0002-dead-letter-rule`, `-0003-dead-letter-exclusion`, `-0004-dead-letter-probe`. Each
creates a new table with its indexes in the same changeset (allowed by `ChangesetLintTest` for a new table), a
`COMMENT ON` per table and column, and `--rollback DROP TABLE … ;`.

```sql
CREATE TABLE dead_letter_rule (
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    pattern text,                -- custom rule; null for a built-in's override row
    builtin_key text,            -- built-in's key; null for a custom rule
    created_by text NOT NULL,
    id uuid DEFAULT uuidv7() NOT NULL,
    cluster_id uuid NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    CONSTRAINT pk_dead_letter_rule PRIMARY KEY (id),
    CONSTRAINT ck_dead_letter_rule_kind CHECK ((pattern IS NULL) <> (builtin_key IS NULL)),
    CONSTRAINT fk_dead_letter_rule_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX ux_dead_letter_rule_builtin ON dead_letter_rule (cluster_id, builtin_key) WHERE builtin_key IS NOT NULL;
CREATE UNIQUE INDEX ux_dead_letter_rule_pattern ON dead_letter_rule (cluster_id, lower(pattern)) WHERE pattern IS NOT NULL;
CREATE INDEX ix_dead_letter_rule_cluster ON dead_letter_rule (cluster_id);   -- the FK's leading index for every row

CREATE TABLE dead_letter_exclusion (
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    topic text NOT NULL,          -- canonical id
    created_by text NOT NULL,
    cluster_id uuid NOT NULL,
    CONSTRAINT pk_dead_letter_exclusion PRIMARY KEY (cluster_id, topic),
    CONSTRAINT fk_dead_letter_exclusion_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
);

CREATE TABLE dead_letter_probe (  -- a disposable cache, like destination_name
    probed_at timestamp with time zone NOT NULL,
    topic text NOT NULL,          -- canonical id
    ends jsonb DEFAULT '{}'::jsonb NOT NULL,     -- {"<partition>": <end offset>} at the last read
    origins jsonb DEFAULT '[]'::jsonb NOT NULL,  -- origin topic names seen in headers, at most 5
    cluster_id uuid NOT NULL,
    confirmed boolean DEFAULT false NOT NULL,
    CONSTRAINT pk_dead_letter_probe PRIMARY KEY (cluster_id, topic),
    CONSTRAINT fk_dead_letter_probe_cluster FOREIGN KEY (cluster_id) REFERENCES cluster(id) ON DELETE CASCADE
) WITH (fillfactor = 85, autovacuum_vacuum_scale_factor = 0.05);
```

A built-in rule has a row only once an operator switched it; no row means on. The column order follows the alignment
rule; `SchemaLintTest` checks the catalog.

## UI contract (Kafka Dead letters, `web/src/features/messages/`)

Desktop only, 1280 to 1920 px, light and dark, 200% zoom without sideways scroll. Every part named below exists in
`web/src/ui/`; no new shared part and no new token. Spacing uses theme keys (`gap="md"` between page regions,
`"sm"` inside forms, `"xs"` in lists).

### Layout, top to bottom

```
PageHeader  "Dead letters"                                                        (h1)
Notice      only when naming.topicNamesListed = false, or settingsAvailable = false
DataTable   "Dead-letter topics"  toolbar.start: Named by [All | Broker | Operator | Naming rule]
            columns: Dead-letter topic · Named by · Naming rule · Origins · Records · Re-driven through · Actions · ⋯
Disclosure  "Excluded topics (n)"   only when naming.excluded > 0
Section     "Add a dead-letter topic"                                              (h2)
Section     "Naming rules"  id="naming-rules"                                      (h2)
              DataTable static "Naming rules"   then the "Add a naming rule" form with its live preview
```

- `Page` without `fill`; the topics grid uses `height={{ maxRows: 12 }}` so the sections below stay reachable by
  scrolling the page, not a nested scroller.
- PageHeader description: "Topics that hold the records consumers could not handle: declared by the broker, added by
  an operator, or matched by a naming rule. Records are never removed from them: a re-drive and a copy only write."

### The "Named by" filter

- A `SegmentedControl` (size `xs`) in the grid's `toolbar.start`, labelled "Named by", values `all`,
  `broker`, `operator`, `rule` with labels "All", "Broker", "Operator", "Naming rule". `rule` matches source
  `convention`. The value lives in the URL search as `source` (validated by the route's `validateSearch`;
  absent = `all`); changing it navigates `to: '.'` with `resetScroll={false}` semantics (no scroll jump).

### Columns (from `kafkaDeadLetterColumns.tsx`)

| id | Header | kind / priority | Content |
| --- | --- | --- | --- |
| `topic` | Dead-letter topic | identifier / essential | name |
| `source` | Named by | status, badge / high | `StatusBadge tone="neutral"`: broker "Declared by the broker"; operator "Mapped by an operator"; convention + evidence `name` "Matched by name"; convention + `headers` "Confirmed by headers" |
| `rule` | Naming rule | identifier / low | the pattern for a convention row, "None" otherwise |
| `origins` | Origins | text / high | see the words below |
| `depth` | Records | text / high | unchanged ("Not known" for null) |
| `redriven` | Re-driven through | text / low | unchanged |
| `actions` | Actions | slot / essential | unchanged (Re-drive, Copy) |

Origin words (`kafkaDeadLetterWords.ts`, `originWords`):
- `origins` non-empty: the names, comma-separated.
- convention, no origins, `nameOrigin` set: "<name> (from the topic's name)".
- convention, no origins, no `nameOrigin`: "Unknown".
- operator with no origins: "From each record's headers".
- broker with no origins: "None known" (unchanged).

### Row menu

- operator rows: "Edit origins" (was "Edit mapping") and "Remove mapping" (unchanged dialog; its consequence gains: "It
  stays listed if the broker declares it or a naming rule matches it.").
- broker and convention rows: "Map as an operator" (pre-fills the form with the topic and `origins`, or
  `[nameOrigin]` when origins is empty and nameOrigin is set) and "Exclude from dead letters…"
  (`IconEyeOff`). Both are `ActionMenuItem`s with `verdict={manage}` and `onExplain` (a missing permission
  keeps them visible, disabled, explained by keyboard).
- "Map as an operator" and "Edit origins" scroll the "Add a dead-letter topic" section into view
  (`scrollIntoView({ block: 'start' })`, `behavior: 'smooth'` unless reduced motion) and focus the "Origin
  topics" input with `preventScroll: true`.

### Exclude (an ordinary, non-destructive `ConfirmDialog`)

- title "Exclude <name> from dead letters?"
- consequence: "<name> stops being listed here, and Rahdar stops reading its newest records to check their headers.
  The topic and its records are not touched. A naming rule that matches it later does not bring it back; Include again
  under Excluded topics does." A broker row adds: "The broker still declares it; this only hides it here."
- confirmLabel "Exclude topic"; `pending` while the mutation runs (button busy, dialog inert).
- `notify` verb `{ verb: 'Exclude', past: 'Excluded', progressive: 'Excluding' }`, subject "topic <name>".
  Failure: cause from the error, next "The topic is still listed; nothing changed."
- On success the queries under `['clusters', id, 'dead-letters']` are invalidated and focus moves to the "Excluded
  topics" disclosure button (the row the dialog opened from is gone).

### Excluded topics disclosure

- A `Button variant="subtle" size="xs"` with `IconChevronDown` (rotates 180° when open), label "Excluded topics
  (<n>)", `aria-expanded`, `aria-controls`; local open state (transient, not in the URL). Shown only when
  `naming.excluded > 0`.
- Opening fetches `GET /exclusions` and shows, inside Mantine `Collapse`
  (`transitionDuration = theme.other.motion.base`, ease `var(--as-ease-out)`, 0 under reduced motion), a
  `DataTable variant="static"` labelled "Excluded topics" with columns Topic (identifier, essential), Excluded by
  (text, high), Excluded (time, high: relative words with the absolute time in the display zone, as other tables do),
  and an action cell "Include again" (`Button size="compact-xs" variant="default"`, inside `PermissionGate` with
  the manage verdict). Loading: the static table's placeholder rows. Error: `ErrorState variant="inline"` with Retry.
- "Include again" acts at once (it is the undo of a reversible statement): the button is `loading` while pending;
  `notify` verb `{ verb: 'Include', past: 'Included', progressive: 'Including' }`, subject "topic <name>"; failure
  next "It stays excluded; try again." The topic reappears in the grid on the next view read (it is invalidated).

### Add a dead-letter topic (`MapDeadLetter.tsx`)

- Section title "Add a dead-letter topic"; the form's `aria-label` the same.
- Lead text: "Add any topic as a dead-letter topic, whatever its name. Origins are optional: without them, a re-drive
  sends each record to the topic its headers name and leaves a record without one where it is."
- "Dead-letter topic" select unchanged. "Origin topics" becomes optional: label "Origin topics", description "Optional.
  The topics whose records land on it. With exactly one, a record without an origin header goes back to it."; the
  required rule is removed, the own-origin rule stays.
- Submit: "Add dead-letter topic"; when the form was filled by "Edit origins", "Save origins". Toasts: `{Add, Added,
  Adding}` / `{Save, Saved, Saving}`, subject "dead-letter topic <name>".
- The "never guesses" sentence is gone from this form and from the empty state.

### Naming rules section

- Section description: "Rahdar lists a topic whose name matches an enabled rule and checks a few of its newest records
  for headers that name the original topic. {origin} stands for the original topic's name, {group} for a consumer
  group's."
- `DataTable variant="static"`, label "Naming rules", `rowKey = id`:

| id | Header | kind / priority | Content |
| --- | --- | --- | --- |
| `pattern` | Rule | identifier / essential | the pattern |
| `convention` | Comes from | text / low | built-in: the convention; custom: "Added by <createdBy>" |
| `matches` | Matches | number / high | "<n> topics" (tabular figures; "1 topic"); null → "Not known" |
| `enabled` | On | status / essential | a Mantine `Switch size="sm"` whose accessible name is "Use rule <pattern>"; inside `PermissionGate` with the manage verdict |
| `remove` | Actions | status / essential | custom: `ActionIcon` (`IconTrash`, label "Remove rule <pattern>", 24 px target) → confirm; built-in: the words "Built in" |

- Switch: while its mutation is pending it is `disabled` with `aria-busy`; it shows the server's state, never an
  optimistic one. `notify` on success: "Switched on rule <pattern>" / "Switched off rule <pattern>" (verbs `{Switch
  on, Switched on, Switching on}` and off); on failure cause plus next "The rule is as shown; try again."
- Remove: ordinary `ConfirmDialog`, title "Remove rule <pattern>?", consequence "The <n> topics it matches stop being
  listed unless the broker, another rule or a mapping names them. The topics are not touched.", confirmLabel "Remove
  rule"; `notify` `{Remove, Removed, Removing}`.
- Add-rule form (`aria-label="Add a naming rule"`), one row: `TextInput` label "Pattern", description "Use
  {origin} once and {group} at most once, with letters, digits, dots, hyphens and underscores.", placeholder
  "{origin}.failed"; button "Add rule" (gated). Validate on blur with the grammar's messages; a server
  `invalid-dead-letter-rule` with `field: "pattern"` lands on the field, any other on an inline `ErrorState`
  ("Nothing was added."). Success clears the field and announces `{Add, Added, Adding}` "rule <pattern>".
- Live preview under the field, in an `aria-live="polite"` region titled by a plain line "Topics this rule matches":
  it queries `GET /rules/preview` 300 ms after typing stops, only when the client grammar passes (otherwise it shows
  nothing). States: loading → `LoadingState` holding three list lines' height; error → `ErrorState
  variant="inline"`; zero → "No topic on this cluster matches it yet."; names never listed → "Rahdar has not listed
  this cluster's topics yet, so it cannot show matches."; otherwise "Matches <total> topics:" ("Matches 1 topic:" for one) followed by a `ListRows`
  of up to 20 lines "<name> for <origin name>" or "<name>, origin unknown", each with a suffix when `listedAs` is set:
  "already listed" or "excluded"; then "and <total − 20> more" when cut.

### States of the topics grid

| State | What shows |
| --- | --- |
| Loading | the grid's own `loading` rows |
| Error | `ErrorState` with Retry in the grid's error slot |
| Unavailable (`settingsAvailable=false`) | `Notice tone="warning" title="Unavailable"`: "Rahdar has not yet read this cluster's dead-letter topics or listed its topics, so nothing is shown rather than a guess. It tries again every minute." The grid shows no rows and no teaching empty state. |
| Names not listed (`topicNamesListed=false`, settings available) | `Notice tone="neutral" title="Not checked yet"`: "Rahdar has not listed this cluster's topics yet<, because: failure>, so topics named like dead-letter topics are not shown. They appear once it has." Rows from other sources still show. |
| Empty | `EmptyState kind="empty"` title "No dead-letter topic found"; description "Kafka does not mark a topic as a dead-letter topic. Rahdar lists one when a share group declares it, when its name matches one of the <enabledRules> enabled naming rules, such as orders.dlq or orders-dlt, or when you add it."; action: `Group` of "Review naming rules" (scrolls to and focuses the Naming rules heading) and "Add a dead-letter topic" (focuses the form's first field). |
| Filtered-empty | `EmptyState kind="filtered"` title "No dead-letter topic is named this way", `onClearFilters` sets `source` to `all`. |
| No permission | every manage control (row menu items, switch, remove, Add rule, Add dead-letter topic, Include again) is visible and disabled with its keyboard-reachable reason via `permissionGate`/`PermissionGate`; while grants load, they are offered. |

### Re-drive dialog (`features/transfer/LogCopyDialog.tsx`)

- Target hint words: `HEADER` "From the record's origin header"; `MAPPING` "From the operator's mapping"; `NAME`
  "From the topic's name; acknowledge the warning below to send them".
- The REDRIVE lead text becomes: "Each record goes back to the topic it came from, on this cluster: the one its origin
  header names, else the single origin you mapped, else, once you acknowledge it, the one the topic's name gives."
- `name-resolved-records` shows in the "Needs your acknowledgement" group like any warning; no new control.

### Keyboard and motion

- Every action has a keyboard path: the row menu (existing), the filter (arrow keys within the segmented control), the
  disclosure (Enter/Space), switches (Space), remove (Enter), forms (Enter submits). Focus after each dialog closes
  returns to its opener, except Exclude (to the disclosure button, above).
- Motion: only the disclosure's collapse (base duration, ease-out) and its chevron rotation (fast, ease-out); press
  feedback is the shared buttons' own. Nothing else animates; all of it is off under reduced motion.

## Decisions

1. **The rules, matching, exclusions and probe live in feature/messages, not in platform/scrape.** The brief put the
   probe in discovery; platform cannot import a feature's rules, and an extension point for one feature would be
   speculative. Alternative rejected: a `DiscoveryStep` SPI in platform/scrape, which adds a kernel-level contract
   for one consumer.
2. **The probe's results get their own cache table, `dead_letter_probe`, owned by messages**, a disposable cache like
   `destination_name`. Alternative rejected: columns on `dead_letter_destination` (platform-owned, reaped every
   tick by the declared-topic read).
3. **Matching at read time over cached names**, no stored match list. It cannot go stale when a rule changes, and it
   costs no broker read. Alternative rejected: storing matches at discovery time, which needs invalidation on every
   rule change.
4. **A fixed grammar, not regular expressions.** Placeholders plus quoted literals cannot backtrack catastrophically and
   read as topic names. Alternative rejected: operator-written regex (ReDoS, unreadable in the table).
5. **Built-ins live in code; the table stores only overrides and custom rules.** A new release can add a built-in
   without a data migration. Alternative rejected: seeding a row per built-in per cluster.
6. **Exclusion and mapping never coexist**: mapping lifts an exclusion (audited as `DEAD_LETTER_INCLUDE`), excluding a
   mapped topic is refused. This keeps the precedence rule true without showing one topic in two lists.
7. **The name-derived re-drive target is an acknowledged warning**, using the preview's existing acknowledgement, not a
   new confirmation control. Records it covers form their own target group (`NAME`).
8. **`settingsAvailable` stays the one "nothing to show honestly" flag**; the new `naming` object carries the
   log-only facts. Alternative rejected: top-level fields that mean nothing on Artemis.
9. **The suggestions endpoint is removed, not kept beside the listing** (standing decision: the HTTP API may break).
10. **The source filter is in the URL** (`source`), so a filtered view can be shared.
11. **No MCP change beyond the transfer view's new enum value**: no dead-letter MCP tool exists, and the tool budget is
    untouched (no new input). `McpToolSchemaBudgetTest` is still run.

## Risks / Trade-offs

- [A rule matches a topic that is not a dead-letter topic, e.g. an application topic named `audit.deadletter`] →
  the row says "Matched by name" until headers confirm it, re-drive needs an acknowledged warning before sending by
  name, and the operator can exclude it or switch the rule off.
- [The probe reads records of topics whose content the operator may not read] → it stores only origin topic names
  that pass the topic-name check; no body, key or other header is kept or logged; the view still filters rows by the
  caller's readable destinations.
- [A cluster with thousands of matched topics] → 10 topics per run means a full pass may take hours; unconfirmed rows
  still list as "Matched by name", so nothing is hidden, only labelled later.
- [Rolling upgrade: a preview made on a new replica is executed by an old one] → the old `LogPlan` has no
  `nameOrigin`; Jackson ignores the unknown property (confirm `FAIL_ON_UNKNOWN_PROPERTIES` is off for the plan
  mapper; if not, mark the field `@JsonInclude(NON_NULL)`), and the old runner leaves those records unsent, which is
  the safe failure.
- [Header origins disagree with the name] → headers win; the row shows the header's topics.
- [An excluded topic is deleted and created again] → it stays excluded until included again; the Excluded list shows
  it.

## Migration Plan

Expand only: three new tables. The previous release ignores them. Rollback drops them (each changeset's rollback).
API clients of `/mappings/suggestions` move to `GET /dead-letters` rows with `source = "convention"`; the commit
is marked breaking with that step.
