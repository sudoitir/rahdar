## 1. Primitives

- [ ] 1.1 `ui/graph/`: StateGlyph, LoadBar, Tile (full, compact, cell), GroupHeader, LinkEntry, with unit tests (words always present, "Not reported" never zero, over-limit full bar)
- [ ] 1.2 `features/clusters/topologyView.ts`: tile order, counts by state, density tier with hysteresis, open-set seed, with unit tests

## 2. Server words (Java tests first)

- [ ] 2.1 Artemis: mixed versions note and pair words (warn tone)
- [ ] 2.2 RabbitMQ: mixed versions note and cluster-group words
- [ ] 2.3 Kafka: version fact "Not reported" with its reason; no mixed-version claim

## 3. The diagram

- [ ] 3.1 `TopologyGroups` replaces `TopologyCanvas`: columns of groups, quorum band, outside groups, legend, links under groups, density tiers with announcement, collapse and open all
- [ ] 3.2 Keyboard model, selection in the address, focus return, table twin in step
- [ ] 3.3 Remove the canvas, layout, edge, geometry and view-fit code and the two `designSystem.exemptions.ts` entries; replace the local loading wrapper and notices with `ui/` parts
- [ ] 3.4 Browser test: states (empty, loading, error, 409, incomplete, degraded set), axe, stability, keyboard, budgets at 100 nodes

## 4. Documents

- [ ] 4.1 ADR-0268 (supersedes ADR-0056 for topology and ADR-0234 in part), README index, partial-supersede status lines
- [ ] 4.2 `CLAUDE.md` stack line, glossary terms, the Topology guide page, the demo if it names the canvas
- [ ] 4.3 Fix the QA stack's demo variant (Connect depends on a service the demo replaces), in its own commit

## 5. Verify

- [ ] 5.1 Sweep of Topology on an isolated QA stack, light and dark, every state; open key captures
- [ ] 5.2 ux-reviewer round, fix round
- [ ] 5.3 Bundle delta measured against main
