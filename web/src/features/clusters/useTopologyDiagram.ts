import { useCallback, useMemo, useState } from 'react';

import type { TileTier } from '../../ui/graph/Tile.tsx';
import type { TopologyGraph } from './api.ts';
import { announcement, densityTier, groupViews, initialOpen, opensFirst, type GroupView } from './topologyView.ts';

/** What the diagram remembers between reads, and what the operator can do to it. */
export interface TopologyDiagram {
  views: GroupView[];
  tier: TileTier;
  open: Readonly<Record<string, boolean>>;
  /** What a screen reader was last told about a change of the read. */
  message: string;
  toggle: (groupId: string) => void;
  openAll: () => void;
  collapseHealthy: () => void;
}

interface Remembered {
  graph: TopologyGraph;
  tier: TileTier;
  open: Record<string, boolean>;
  message: string;
  /** The node last chosen, so choosing one opens its group once and the operator can then close it. */
  selected: string | null;
}

/**
 * The diagram's own state, owned by the page and not by the drawing, so switching to the table and back keeps it. It is
 * seeded once from the first read and then changes only when the operator opens or closes a group, chooses a node
 * (which opens its group), or the node count crosses a threshold of the tier. A refresh that only changes words and
 * figures changes none of it, so nothing moves or reopens (ADR-0268). A group seen for the first time later opens by the
 * same rule as on the first render, once.
 */
export function useTopologyDiagram(graph: TopologyGraph, selectedId: string | null): TopologyDiagram {
  const views = useMemo(() => groupViews(graph), [graph]);
  const [kept, setKept] = useState<Remembered>(() => ({
    graph,
    tier: densityTier(graph.nodes.length),
    open: initialOpen(views, graph.nodes.length),
    message: '',
    selected: null,
  }));

  let next = kept;
  if (kept.graph !== graph) {
    const tier = densityTier(graph.nodes.length, kept.tier);
    const open = { ...kept.open };
    for (const v of views) if (!(v.group.id in open)) open[v.group.id] = opensFirst(v, graph.nodes.length);
    const message = announcement(kept.graph, graph, { before: kept.tier, after: tier }, selectedId) ?? kept.message;
    next = { ...kept, graph, tier, open, message };
  }
  if (selectedId !== next.selected) {
    const open = { ...next.open };
    const chosen = views.find((v) => v.nodes.some((n) => n.id === selectedId));
    if (chosen) open[chosen.group.id] = true;
    next = { ...next, open, selected: selectedId };
  }
  if (next !== kept) setKept(next);

  const toggle = useCallback(
    (groupId: string) => setKept((k) => ({ ...k, open: { ...k.open, [groupId]: !k.open[groupId] } })),
    [],
  );
  const openAll = useCallback(
    () => setKept((k) => ({ ...k, open: Object.fromEntries(Object.keys(k.open).map((id) => [id, true])) })),
    [],
  );
  const collapseHealthy = useCallback(
    () =>
      setKept((k) => ({
        ...k,
        open: Object.fromEntries(
          views.map((v) => [v.group.id, v.troubled || selectedGroup(views, selectedId) === v.group.id]),
        ),
      })),
    [views, selectedId],
  );

  return { views, tier: next.tier, open: next.open, message: next.message, toggle, openAll, collapseHealthy };
}

/** The group that holds the chosen node: collapsing the healthy ones keeps it open. */
function selectedGroup(views: GroupView[], selectedId: string | null): string | null {
  return views.find((v) => v.nodes.some((n) => n.id === selectedId))?.group.id ?? null;
}
