# ADR-0286: The identity is the lane, in one teal and Overpass

- **Status**: accepted; supersedes [ADR-0250](0250-iris-and-ink-identity.md) and amends
  [ADR-0251](0251-the-shell-and-page-parts-take-the-iris-ink-identity.md) (page header, sidebar and tables)
- **Date**: 2026-12-22
- **Deciders**: Mahdi Amirabdollahi

## Context

ADR-0250 gave the console a measured palette, but the result was generic: an indigo accent that had nothing to do with the
product's teal mark, cards around everything, and backlogs shown as columns of figures that have to be read one by one.
Three directions were built as working screens over one dataset and compared in both schemes. The one chosen draws what a
broker does: messages arrive, wait and leave.

## Decision

1. **The lane is the signature.** One strip: a road in, a channel that fills from its exit with what waits, a road out. It
   has the mark's two round corners. A node is one tile with the same corners.
2. **One scale.** A lane has one step for every power of ten, from 1 to 1,000,000, on every screen. An amount is as long
   wherever it is drawn, and a part of a total is measured from the exit like the total. The scale is written beside it,
   because lengths on it are not proportional.
3. **One accent, the mark's teal.** It means the primary action, focus, selection and the open row. Everything else is ink
   with a petrol tint. Colour in the data is only for trouble: amber, and signal red. Petrol carries lanes, information
   and the quiet series; orchid is the third series, the sequence and the numbers of code. The `blue`, `red` and
   `yellow` aliases stay. The names `iris` and `lagoon` stay too, as aliases of teal and petrol for installed plugins
   only: a plugin keeps its colours and the contract version does not move. The guard refuses both in the console's own
   code.
4. **Every floor of the contrast test stays.** The prototype broke four of them, and its colours moved, not the floors:
   - links on light are a step darker than the mark (4.5:1 on a selected row);
   - red is darker on light and amber lighter on dark, so the two are 1.5:1 apart in lightness;
   - petrol shares teal's hue, so where the two meet it is a lightness step away (0.12 in OKLab);
   - a control's edge is darker (3:1 on every row tint).

   New floors cover the row open beside its list, the marks of a lane and the words on it.
5. **Overpass and Overpass Mono**, bundled. Overpass comes from the lettering of road signs. Its zero is plain, so a
   resource's name takes the dotted zero of Overpass Mono (`--as-font-name`). Its middle dot has no width, so that
   character comes from the fallback face. The metric-matched fallback faces stay. Ligatures are off
   everywhere: Overpass draws "ffi" as one shape, which in the monospace takes one column of three.
6. **One title line.** The way back to the cluster, the title, what qualifies it and what is wrong with the cluster share
   it, so a fault that starts or ends moves nothing. Outside a cluster the sidebar says where the page is.
7. **Tables have no frame.** The first value stands on the page's start edge and the row's boxes in the gutter; inside a
   card a table stays inside.

## Consequences

- Every capture changes. The dashboard, the overview, subscriptions and messages take the lane in the changes that follow.
- In Overpass a capital I and a small l differ only by the cut of the l. Keys, bodies and code are in the monospace, where
  they differ clearly; a name is not.
- A state has no box, so two states side by side are told apart by the space between them.
- `npm run captures` in `web/` photographs the main screens over a fixed dataset, with no backend.

## Alternatives considered

- **A linear scale.** 5 and 1,204 are the same sliver beside 60,000.
- **A scale per list.** The same subscription would be long on one screen and short on the next.
- **Lower contrast floors to keep the prototype's colours.** The floors are what lets a tired reader tell states apart.
- **Keep Atkinson Hyperlegible.** Its identifiers are the clearest of the candidates, but it carries no character of its
  own; the dotted zero covers the confusion that matters most in names.
