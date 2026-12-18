import { linkWords } from '../../ui/graph/linkWords.ts';
import { NOT_REPORTED, unitWords } from '../../ui/graph/measureWords.ts';
import { TONE_WORDS } from '../../ui/graph/state.ts';
import type { GraphEdge, GraphFact, GraphNode, GraphTone, TopologyGraph } from './api.ts';

// The words of a load figure live with the primitives that draw one (ui/graph), so a tile, the panel and the table read the same.
export {
  beyondLimit,
  measureCellWords,
  measureFraction,
  measureValueWords,
  measureWords,
  NOT_REPORTED,
  unitWords,
} from '../../ui/graph/measureWords.ts';

type BadgeTone = 'neutral' | 'info' | 'warning' | 'danger';

const COUNT = new Intl.NumberFormat('en-US');

const BADGE: Record<GraphTone, BadgeTone> = { ok: 'neutral', unknown: 'info', warn: 'warning', danger: 'danger' };

export const toneBadge = (tone: GraphTone): BadgeTone => BADGE[tone];

/** The verdict a tone stands for, in words. */
export const toneWords = (tone: GraphTone): string => TONE_WORDS[tone];

/** The groups a node is in beyond the one that places it, by label. */
export function otherGroups(graph: TopologyGraph, node: GraphNode): string[] {
  return node.groupIds
    .slice(1)
    .map((id) => graph.groups.find((g) => g.id === id)?.label)
    .filter((label): label is string => label !== undefined);
}

/** The group that places a node. */
export const placingGroup = (graph: TopologyGraph, node: GraphNode) =>
  graph.groups.find((g) => g.id === node.groupIds[0]);

/** The sentence that names a box: who it is, what it does, and how it is. */
export function nodeSentence(graph: TopologyGraph, node: GraphNode): string {
  const groups = [placingGroup(graph, node)?.label, ...otherGroups(graph, node)].filter(Boolean).join(', ');
  const place = groups ? ` In ${groups}.` : '';
  const reason = node.reason ? ` ${node.reason}` : '';
  return `${node.name}, ${node.role}.${place} ${node.state}.${reason}`;
}

/** A quorum voter's lag behind the leader, in words. */
export function voterWords(node: GraphNode): string {
  const lag = node.measures.find((m) => m.key === 'voterLag');
  if (lag?.value == null) return 'lag not reported';
  return lag.value === 0 ? 'caught up' : `${unitWords('records', lag.value)} behind`;
}

/** The words of one link, in the vocabulary every drawing of a link uses (ui/graph/LinkEntry). */
export function edgeSentence(graph: TopologyGraph, edge: GraphEdge): string {
  const name = (id: string) => graph.nodes.find((n) => n.id === id)?.name ?? id;
  return linkWords({ ...edge, from: name(edge.from), to: name(edge.to) });
}

const TROUBLE_GLYPH: Record<GraphEdge['tone'], string> = {
  ok: '',
  unknown: '\u{2715}',
  warn: '\u{26A0}',
  danger: '\u{2715}',
};

/**
 * What an edge's chip draws, always short so chips neither overlap nor cover a box: a line in step is its count (or its
 * one word), a line in trouble is a warning or failure sign with its count. The words are in the panel, the list a
 * screen reader reads, and the chip's title.
 */
export function edgeLabel(edge: GraphEdge): string {
  const count = edge.count === null || edge.count === undefined ? '' : COUNT.format(edge.count);
  if (edge.tone === 'ok' && !edge.broken) return count || edge.words;
  const glyph = TROUBLE_GLYPH[edge.tone] || '\u{2715}';
  return `${glyph} ${count}`.trim();
}

/** The facts the panel and the table already state in their own rows, so a server fact with one of them is not shown twice. */
export const OWN_FACT_KEYS: ReadonlySet<string> = new Set(['node', 'name', 'state', 'role', 'group']);

export const isOwnFact = (fact: Pick<GraphFact, 'key' | 'label'>): boolean =>
  OWN_FACT_KEYS.has(fact.key) || OWN_FACT_KEYS.has(fact.label.toLowerCase());

export const factWords = (fact: GraphFact | undefined): string => fact?.value ?? NOT_REPORTED;

export const factOf = (node: GraphNode, key: string): GraphFact | undefined => node.facts.find((f) => f.key === key);

/** A path relative to the cluster, split into the router's `to` and its search. */
export function clusterTarget(clusterId: string, path: string): { to: string; search: Record<string, string> } {
  const [pathname, query = ''] = path.split('?');
  return {
    to: `/clusters/${clusterId}/${pathname.replace(/^\//, '')}`,
    search: Object.fromEntries(new URLSearchParams(query)),
  };
}

/** What changed between two reads that a screen reader should hear: boxes that came or went. */
export function presenceChange(before: TopologyGraph, after: TopologyGraph): string | null {
  const was = new Set(before.nodes.map((n) => n.id));
  const is = new Set(after.nodes.map((n) => n.id));
  const parts = [
    ...after.nodes.filter((n) => !was.has(n.id)).map((n) => `${n.name} appeared`),
    ...before.nodes.filter((n) => !is.has(n.id)).map((n) => `${n.name} is gone`),
  ];
  return parts.length > 0 ? `${parts.join('. ')}.` : null;
}

/** The chosen node's new state, when it changed between two reads. */
export function stateChange(before: TopologyGraph, after: TopologyGraph, nodeId: string | null): string | null {
  if (!nodeId) return null;
  const was = before.nodes.find((n) => n.id === nodeId);
  const is = after.nodes.find((n) => n.id === nodeId);
  return was && is && was.state !== is.state ? `${is.name}: ${is.state}.` : null;
}
