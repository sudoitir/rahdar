## Context

ADR-0234 gave every system one Topology screen read as one neutral model (`TopologyGraphView`), drawn on one React Flow canvas: fixed 250 x 228 px boxes in deterministic columns, a few drawn lines, a reduced box above 12 nodes (ADR-0056). The user judged it not good enough. Spikes of three visual models over the same model were captured on three recorded real responses (Artemis, Kafka, RabbitMQ) and on generated clusters (Artemis 2, 6 and 24 nodes; Kafka 3, 12 and 100; RabbitMQ 3, 9 and 30), light and dark, plus the degraded states. At 100 Kafka brokers: the node-link graph fits at about 0.5 zoom (6 to 7 px text), costs 1,800 DOM nodes and 670 ms for layout; stacked lanes with collapsing healthy racks read best for triage but fail one screen; a matrix of cells fits all 100 on one screen with the three problems visible, at 180 to 205 ms and 1,190 DOM nodes. The user delegated the choice; the session chose grouped tiles that combine the lane header (health, words, aggregate, collapse) with matrix-style density.

## Goals / Non-Goals

**Goals**
- One look says what is wrong and where, for any system, at 2, 24 and 100 nodes.
- State and load never rely on colour. Nothing moves on a poll.
- Primitives the flow and routing diagrams can adopt (issue 116) without importing a diagram library.

**Non-Goals**
- Flow, routing, request-reply diagrams; DiagramView and its SDK export (ADR-0117, ADR-0120).
- New data from OpenBroker, a new endpoint, a new permission, a migration.
- Mobile.

## Decisions

### D1. Grouped tiles in document flow, no canvas

Groups are columns side by side (CSS grid, a minimum column width) and wrap to further rows; a controller quorum is a full-width band above; outside groups come last. Order is the server's group order, then node id inside a group, so it depends on ids and groups alone (as today). A joining node extends one column. Rejected: A (node-link graph on xyflow) for legibility and cost at 100 nodes; stacked lanes alone because one open rack fills the screen; a pure matrix because it loses health words and the pair's replication state.

### D2. Library: none for topology

Topology becomes plain React and CSS from `ui/graph/` and `features/clusters`. `@xyflow/react` and `elkjs` stay a dependency of flow, routing and `DiagramView`. Bundle effect is measured against main with `npm run build && npm run check:bundle` and recorded in the ADR; the entry chunk is unchanged. Kill switch (the issue's): not needed, because no library is replaced.

### D3. Seam: the neutral model, unchanged

The diagram reads `TopologyGraph` (api.ts) as it is. The only server changes are words the model already has room for: `notes` and `groups[].words/tone` for mixed versions, and a `version` fact on Kafka nodes. No schema, endpoint, permission or Contract.VERSION change.

### D4. Primitives (`web/src/ui/graph/`, no xyflow import)

- `StateGlyph` ({kind: 'live'|'standby'|'behind'|'split'|'down'|'unmanaged'|'unknown'}): an SVG shape per kind, `aria-hidden`; the words are always rendered beside it.
- `LoadBar` ({label, value, limit, unit, reason, atLeast}): a bar with the number; value null renders "Not reported" and `reason` as its text; over the limit the bar is full and the words say so.
- `Tile` ({node, tier, selected, tabStop, ...handlers}): a button; tier 'full' | 'compact' | 'cell'.
- `GroupHeader` ({group, counts, open, onToggle}): tone glyph and words, aggregate, a disclosure button.
- `LinkEntry` ({tone, directed, count, words, broken}): the one link vocabulary; used for chips under a group and in the panel; 116's edges can render the same words.
- `densityTier(count, previous)`: pure; 24/20 and 60/50 hysteresis.

Pure helpers (counts by state, tile order, tier, open-set seed) live in `features/clusters/topologyView.ts` with unit tests; tests of behaviour are in one browser test file.

### D5. Stability

Open/closed groups and the tier are local state seeded once (`useState` initialised from the first graph) and changed only by the operator or by a threshold crossing of the node count. A refresh updates tile contents by key (`node.id`). The browser test mounts a graph, applies a refresh with changed figures, states and a group turning troubled while collapsed, and asserts the bounding boxes of every surviving tile are equal; then adds and removes a node and asserts only the tiles after it in its group moved.

### D6. Keyboard

One roving tab stop over the tiles of open groups in visual order. Left and right: previous and next; up and down: the tile whose box centre is nearest above or below (`getBoundingClientRect`); Home and End; Enter chooses; Escape clears and keeps focus. Group headers are buttons in the tab order. The chosen node's group opens. The table twin remains the complete alternative.

### D7. Budgets

First render of 100 nodes within 400 ms of mount, a selection within 100 ms, opening or closing a group of 20 within 100 ms, no long task over 50 ms while scrolling, at most 1,500 elements. These replace "pan and zoom" in the issue, which has no meaning without a canvas; the PR says so.

### D8. Rolling upgrade

The server counts distinct non-null `version` facts across the nodes that answered. More than one: a note ("Mixed versions: ... An upgrade may be in progress.") and, for a group whose members differ, words appended and tone at least warn. Kafka: the driver reports one cluster version, not per broker, so each broker's version fact is null with a hint, and no claim is made either way.

### D9. Design review

An Opus UI and UX review of the captures and the code (specs, ADR and screen) and a pass by the Opus `ui-designer` settled the details after the first build: groups are quiet solid panels with a title bar (tone glyph, label, verdict and counts, a disclosure chevron); a group that spans the row puts its verdict and counts at the end of the title line, racks and pairs keep them on their own line so no count is cut; the group's third line carries its words, or, when it has none, its busiest node and version, at a fixed height so a refresh moves nothing; a node that did not answer is explained once, under Needs attention; the legend is one quiet block below the groups; the cluster header's health notice sits in a fixed line so it no longer pushes the page down; racks share the full width and tiles per row follow it.

## Risks / Trade-offs

- The picture of links between groups is gone: links are words. Accepted: the captures showed drawn lines carried almost no information at size (2 of 4,874 drawn) and cut through text. Mitigation: links in trouble sit under their group, and the chosen node lists all of its links.
- Many open groups make a long page. Mitigation: healthy groups collapse above 24 nodes; "Collapse healthy" and "Open all" controls.
- Budgets are measured in headless Chromium; the ADR states the machine-independent ones (element count) as the hard gate and the times as ceilings with margin.

## Migration

None for data. The UI breaks (no pan, zoom or fit); marked `feat(topology)!` with a BREAKING CHANGE paragraph.
