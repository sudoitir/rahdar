# ADR-0268: The topology is grouped tiles in document flow, not a canvas

- **Status**: accepted
- **Date**: 2026-12-18
- **Deciders**: Mahdi Amirabdollahi (picked by delegation to the session, with the advisor's review)
- **Supersedes**: [ADR-0056](0056-bounded-views-and-topology-level-of-detail.md) for the topology; [ADR-0234](0234-one-topology-screen-for-every-system-read-as-one-neutral-model.md) in part (its "one canvas" and drawn-edges decisions)

## Context

ADR-0234 drew every system's topology on one @xyflow/react canvas: fixed 250 x 228 px boxes, deterministic columns, lines for links, and (ADR-0056) a reduced box above 12 nodes. The user found it not good enough. Three candidate models were built over the same neutral model and captured on real recorded responses and generated clusters up to 100 nodes: an improved node-link graph, lanes, and a matrix. At 100 Kafka brokers the graph fit at about 0.5 zoom (6 to 7 px text), drew 2 of 4,874 links (cutting through text), cost 1,800 DOM nodes and 670 ms for layout. The matrix fit all 100 on a screen at 180 to 205 ms and 1,190 DOM nodes but lost health words. Lanes put the troubled group in words with healthy ones collapsed but filled the screen with one open rack.

## Decision

We will draw the topology as groups of tiles in ordinary document flow, with no canvas, no pan, zoom or fit, and no drawn lines.

- A group (HA pair, rack, quorum band, cluster, outside brokers) has a header with its tone as a glyph and words, its own words and an aggregate by state; groups sit side by side and wrap.
- A tile shows the state as a glyph and in words and one load figure as a labelled bar with its number; "Not reported" is never zero. Density is full up to 24 nodes, compact up to 60, cells above, with hysteresis (24/20, 60/50) and an announced crossing.
- On first render troubled groups are open and healthy ones are open only up to 24 nodes. After that only the operator opens or closes a group, so a refresh moves nothing; a collapsed group that turns troubled says so in its header.
- Links are words in one vocabulary (tone, direction, count): under the group of a link in trouble, and in the panel of the chosen node. A pair's replication state is inside the pair.
- Primitives are plain React in `web/src/ui/graph/` with no diagram-library import.
- `@xyflow/react` and `elkjs` are no longer part of the topology. They remain for the flow and routing diagrams and `DiagramView` until issue 116 decides them.
- Budgets at 100 nodes in a real browser: ready within 400 ms of mount, selection within 100 ms, opening a group of 20 within 100 ms, no long task over 50 ms while scrolling, at most 1,500 elements. The element count is the machine-independent gate; the times are ceilings with margin and are asserted in one browser test (`Topology.browser.test.tsx`), which a slow machine may need to re-measure. CI runs that test under coverage on a shared runner, so it fails only above three times the time ceilings (and three times 50 ms for a long task), while the element count is asserted as it is. They replace the "pan and zoom" budget, which means nothing without a canvas.
- `CLAUDE.md`'s stack line says `@xyflow/react` is for the flow and routing diagrams.

## Consequences

- At 100 nodes the troubled groups are open with every tile readable and each healthy group is one header; at 2 nodes the screen is calm.
- The topology chunk no longer loads xyflow. Measured with `npm run build && npm run check:bundle` (both pass): opening Topology cost about 92 kB gzip of JavaScript on main (topology chunk 12.8 kB plus the 79.3 kB xyflow chunk) and costs about 13.6 kB now (topology chunk 10.1 kB plus a 3.5 kB shared tile chunk). The xyflow chunk stays in the build for the flow and routing diagrams. The entry chunk does not grow (135.1 kB gzip, from 137.6 kB).
- The picture of links between groups is lost. Links in trouble and the chosen node's links stay, in words. A future need to see a mesh is a new decision.
- Large pages can scroll. Healthy groups collapse above 24 nodes.
- The UI breaks: no pan, zoom, fit or mini-map. The commit is marked as breaking.
- Issue 116 can build flow and routing on the same glyph, bar and link vocabulary.

## Alternatives considered

- **Improved node-link graph on xyflow**: keeps the picture, but illegible at 100 nodes without semantic zoom, and the most expensive.
- **Lanes only**: best triage wording, but one open rack fills the screen.
- **Matrix only**: scales, but no health words or pair replication state.
- **Another graph library (Cytoscape, Sigma, D3)**: a new dependency and bundle cost for a picture that carries little at size; flow and routing would not move with it.
