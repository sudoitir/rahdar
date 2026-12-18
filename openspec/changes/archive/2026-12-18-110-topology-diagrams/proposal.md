## Why

Topology is the picture an operator opens first in an incident, and the shipped diagram does not answer "what is wrong and where" fast enough. It draws fixed 250 x 228 px boxes on an @xyflow/react canvas; above 12 nodes it strips them to a name, a state and a role; at 100 brokers the text fits at about 6 px or the cluster does not fit; and its few drawn lines cut through the boxes. The user asked for a much better diagram and allowed a different design. Three candidate models were built over the same neutral model and captured on recorded real responses and on generated clusters of up to 100 nodes. The user handed the pick to the session (2026-12-18), and the advisor confirmed the one the captures support: grouped tiles.

## What Changes

- **BREAKING (UI):** the Topology diagram is no longer a pan-and-zoom canvas with drawn lines. It is groups side by side (an HA pair, a rack, the controller quorum, the cluster, outside brokers), each holding tiles. A tile states the node's state as a glyph and in words, then its load as a labelled bar with a number ("Not reported" is stated, never zero). The pan, zoom and fit controls, the mini-map and the reduced box above 12 nodes are removed.
- A group header carries its tone, its words and an aggregate of its nodes ("18 serving, 1 behind, 1 down"). A large cluster opens with its healthy groups collapsed and its troubled groups open; after the first render only the operator opens or closes a group, so a poll never moves a tile.
- Tile density follows the node count: full, compact and cell tiers, with hysteresis; a crossing is announced.
- Links are drawn as words. An HA pair shows its replication state inside the pair. Every other link is a chip (tone, count, words, direction) listed under the group it concerns when it is in trouble and under the chosen node always. The count of links left out by a cap stays exact.
- The server states a rolling upgrade: when the nodes that answered report more than one version, the topology says so in a note and on the group whose members differ. A system that reports no per-node version (Kafka) says "Not reported" on the node's version fact.
- The drawing primitives (state glyph, load bar, tile, group header, link chip) are plain React in `web/src/ui/graph/` with no diagram-library import, so the flow and routing diagrams can adopt them later.
- `@xyflow/react` and `elkjs` leave the topology chunk. They stay for the flow and routing diagrams and `DiagramView` (plugins use it).
- Replaces the pan and zoom budget with budgets that fit a document-flow diagram (first render, selection, expand and collapse, long tasks while scrolling), asserted in one browser test.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `cluster-topology`: the diagram requirements (groups, marks, states, keyboard, no movement, load figures, capped reads, one screen) are restated for grouped tiles; new requirements for density tiers, group collapse, link words, rolling-upgrade words and the budgets.
- `operator-ui`: Topology states each node's role and health in words, without a level-of-detail bound that hides figures.
- `system-rabbitmq`: a link is listed in words with its direction, not drawn as an arrow.

## Impact

- Web: `features/clusters/Topology*`, `layout.ts`, `canvasContext.ts`, `readableView.ts`, `useGeometry.ts` are replaced; new `ui/graph/` primitives; `designSystem.exemptions.ts` loses its two Topology entries; `web/spike/` is not committed.
- Server: `ArtemisTopologyGraph`, `RabbitMqTopologyGraph` (mixed versions) and `KafkaTopologyGraph` (version fact "Not reported") and their tests. No endpoint, schema, permission, migration or Contract.VERSION change.
- Docs: new ADR-0268 (supersedes ADR-0056 for the topology and ADR-0234 in part), glossary terms, the guide page for Topology, `CLAUDE.md`'s stack line.
- No Rahdar release and no OpenBroker change.
