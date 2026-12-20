import { countsOf, countWords, type StateCounts } from '../../ui/graph/state.ts';
import { measureFraction, measureWords, type Measure } from '../../ui/graph/measureWords.ts';
import { stateKindOf, type Tone } from '../../ui/graph/state.ts';
import type { TileTier } from '../../ui/graph/Tile.tsx';
import type { GraphEdge, GraphGroup, GraphNode, TopologyGraph } from './api.ts';
import { presenceChange, stateChange, voterWords } from './graphFacts.ts';

/**
 * What the grouped-tiles diagram decides from the neutral model, as pure functions: which tiles sit in which group and in
 * what order, what a group says about its nodes, how dense the tiles are, which groups open first, which figure a tile
 * states, and which links are listed where. The component only draws these answers.
 */

/** A plain code-unit comparison: where a tile goes must not depend on the browser's locale. */
export function compare(a: string, b: string): number {
  if (a < b) return -1;
  return a > b ? 1 : 0;
}

/** The group that holds a node whose group the server does not name. */
export const NO_GROUP: GraphGroup = { id: 'none', kind: 'cluster', label: 'Nodes', tone: 'unknown', words: null };

export interface GroupView {
  group: GraphGroup;
  /** The nodes the group places, by id. They are its tiles. */
  nodes: GraphNode[];
  counts: StateCounts;
  /** "18 serving, 1 behind, 1 down". */
  words: string;
  /** A quorum is drawn as a band above the groups, with its voters. */
  band: boolean;
  /** The group's tone as drawn: its own, or a node's when that is worse. */
  tone: Tone;
  /** Whether the group or any node in it is not ok. */
  troubled: boolean;
  /** How many nodes it counts: its tiles, or for a quorum its voters. */
  size: number;
}

export const isTroubled = (node: Pick<GraphNode, 'tone'>) => node.tone !== 'ok';

const SEVERITY: Record<Tone, number> = { ok: 0, unknown: 1, warn: 2, danger: 3 };

/** The worse of the group's own tone and its nodes': a group never says healthy over a node that is not. */
export function worstTone(own: Tone, nodes: ReadonlyArray<Pick<GraphNode, 'tone'>>): Tone {
  return nodes.reduce<Tone>((worst, n) => (SEVERITY[n.tone] > SEVERITY[worst] ? n.tone : worst), own);
}

/**
 * The groups in the order they are drawn: the controller quorum bands first, then the server's own order, then the
 * brokers outside the cluster. A node is a tile in the group that places it (the first of its groups); a group with no
 * placed node is left out, except a quorum, which lists its voters. A node whose group is not named goes in "Nodes".
 */
export function groupViews(graph: TopologyGraph): GroupView[] {
  const known = new Map(graph.groups.map((g) => [g.id, g]));
  const placed = new Map<string, GraphNode[]>();
  for (const node of graph.nodes) {
    const first = node.groupIds[0];
    const id = first && known.has(first) ? first : NO_GROUP.id;
    placed.set(id, [...(placed.get(id) ?? []), node]);
  }
  const hasVoters = (g: GraphGroup) => graph.nodes.some((n) => n.groupIds.includes(g.id));
  const make = (group: GraphGroup): GroupView => {
    // A pair lists its configured primary first: its role is configuration, so a failover moves no tile.
    const primaryFirst = (n: GraphNode) => (group.kind === 'pair' && n.role === 'Primary' ? 0 : 1);
    const nodes = [...(placed.get(group.id) ?? [])].sort(
      (a, b) => primaryFirst(a) - primaryFirst(b) || compare(a.id, b.id),
    );
    const band = group.kind === 'quorum';
    // A quorum is counted by its voters, which are mostly brokers a rack or the cluster places.
    const counted = band ? graph.nodes.filter((n) => n.groupIds.includes(group.id)) : nodes;
    return {
      group,
      nodes,
      counts: countsOf(counted),
      words: countWords(countsOf(counted)),
      band,
      tone: worstTone(group.tone, counted),
      troubled: worstTone(group.tone, counted) !== 'ok',
      size: counted.length,
    };
  };
  const keep = (g: GraphGroup) => (placed.get(g.id)?.length ?? 0) > 0 || (g.kind === 'quorum' && hasVoters(g));
  const server = graph.groups.filter(keep);
  const loose = placed.has(NO_GROUP.id) ? [NO_GROUP] : [];
  return [
    ...server.filter((g) => g.kind === 'quorum'),
    ...server.filter((g) => g.kind !== 'quorum' && g.kind !== 'external'),
    ...loose,
    ...server.filter((g) => g.kind === 'external'),
  ].map(make);
}

/** One voter of a quorum, as its band lists it. */
export interface Voter {
  id: string;
  name: string;
  leader: boolean;
  /** Its lag behind the leader, in words. */
  lag: string;
}

export function votersOf(graph: TopologyGraph, group: GraphGroup): Voter[] {
  return graph.nodes
    .filter((n) => n.groupIds.includes(group.id))
    .sort((a, b) => compare(a.id, b.id))
    .map((n) => ({
      id: n.id,
      name: n.name,
      leader: n.name === group.quorum?.leader || n.id === group.quorum?.leader,
      lag: voterWords(n),
    }));
}

/** The tiles in the order the eye and the keyboard read them: the groups as drawn, each by id. */
export const tileOrder = (views: GroupView[]): string[] => views.flatMap((v) => v.nodes.map((n) => n.id));

/* -------------------------------------------------------------- density */

/** Full tiles up to this many nodes; compact above it. */
export const COMPACT_ABOVE = 24;
/** Compact tiles up to this many; cells above it. */
export const CELLS_ABOVE = 60;
/** A tier gives way to the lighter one only at these counts, so a count that hovers does not flap. */
export const FULL_AT_OR_BELOW = 20;
export const COMPACT_AT_OR_BELOW = 50;

/**
 * The tier for a node count: full up to 24, compact up to 60, cells above. It gets denser only past a threshold and
 * lighter only when the count falls to 20 or 50, so a count moving between 24 and 25 changes the tier once.
 */
export function densityTier(count: number, previous?: TileTier): TileTier {
  const plain = (): TileTier => (count > CELLS_ABOVE ? 'cell' : count > COMPACT_ABOVE ? 'compact' : 'full');
  if (!previous) return plain();
  if (previous === 'full') return plain();
  if (previous === 'compact') {
    if (count > CELLS_ABOVE) return 'cell';
    return count <= FULL_AT_OR_BELOW ? 'full' : 'compact';
  }
  if (count > COMPACT_AT_OR_BELOW) return 'cell';
  return count <= FULL_AT_OR_BELOW ? 'full' : 'compact';
}

/** Whether a healthy group opens on first sight: only in a diagram of this many nodes or fewer. */
export const OPEN_HEALTHY_UP_TO = 24;

export const opensFirst = (view: GroupView, total: number): boolean => view.troubled || total <= OPEN_HEALTHY_UP_TO;

/** The groups that are open on first sight: every troubled group, and the healthy ones in a small diagram. */
export function initialOpen(views: GroupView[], total: number): Record<string, boolean> {
  return Object.fromEntries(views.map((v) => [v.group.id, opensFirst(v, total)]));
}

/* ----------------------------------------------------------------- load */

/** The figure every tile of a diagram states, so tiles compare: its key, and what to call it where a node has none. */
export type ClusterFigure = Pick<Measure, 'key' | 'label' | 'unit' | 'limitKind'>;

/**
 * The one load figure a diagram states on every tile: the first figure any node reports with a value and a limit, else the
 * first any node reports with a value. Null when no node reports one, and then each tile states its own first figure.
 */
export function clusterFigure(graph: TopologyGraph): ClusterFigure | null {
  for (const withLimit of [true, false]) {
    for (const node of graph.nodes) {
      const m = node.measures.find((x) => x.value != null && (!withLimit || x.limit != null));
      if (m) return { key: m.key, label: m.label, unit: m.unit, limitKind: m.limitKind };
    }
  }
  return null;
}

/**
 * The figure a tile states: the cluster's, as this node reports it, and "Not reported" (never zero) when it does not. A node
 * with no figures at all (one outside the cluster) states none. With no cluster figure the node's own first one is stated,
 * which reads "Not reported" with its reason when it has no value.
 */
export function tileFigure(node: GraphNode, figure: ClusterFigure | null = null): Measure | null {
  if (node.measures.length === 0) return null;
  if (!figure) return node.measures.find((m) => m.value != null) ?? node.measures[0];
  return (
    node.measures.find((m) => m.key === figure.key) ?? {
      ...figure,
      value: null,
      limit: null,
      atLeast: false,
      reason: null,
    }
  );
}

/* -------------------------------------------------------------- summary */

/** A node as a sentence names it: a Kafka broker by its number reads "broker 2", not "2". */
const nodeName = (node: GraphNode) => (/^\d+$/.test(node.name) ? 'broker ' + node.name : node.name);

const answered = (n: GraphNode) => stateKindOf(n) !== 'down' && stateKindOf(n) !== 'unknown';
const versionOf = (n: GraphNode) => n.facts.find((f) => f.key === 'version')?.value ?? null;

/**
 * The version most of the cluster's answering nodes run, or null when none reports one. A version is a fact of the
 * cluster, so a group's header names one only where it differs from this.
 */
export function clusterVersion(graph: TopologyGraph): string | null {
  const counts = new Map<string, number>();
  for (const n of graph.nodes) {
    const v = answered(n) ? versionOf(n) : null;
    if (v) counts.set(v, (counts.get(v) ?? 0) + 1);
  }
  let best: string | null = null;
  for (const [v, c] of [...counts].sort((x, y) => compare(x[0], y[0])))
    if (best === null || c > counts.get(best)!) best = v;
  return best;
}

/**
 * The version a tile marks beside its name: its own, when the cluster's answering nodes run more than one and this one
 * is not on the version most of them run, so an operator finds the nodes of an upgrade in progress at a glance.
 */
export function versionMark(node: GraphNode, majority: string | null): string | null {
  const v = answered(node) ? versionOf(node) : null;
  return v && majority && v !== majority ? v : null;
}

/**
 * What a group's header says under its counts when the group has no words of its own, so the lines it keeps for them are
 * never blank, and each fact is said once. The first that apply, in this order: the versions it runs, only where they
 * differ from the cluster's ("Version 2.43.0", "Versions 4.0.2 and 4.0.5"); the busiest node by the diagram's figure, only
 * where two or more report it ("Busiest kafka-a14 · Disk used 68%"); how long the one serving node of a pair has served
 * ("orders serving for 2d 4h"); the quietest node, so a glance shows how even the load is; and who holds which role. A
 * collapsed group, and a pair, show the first. Brokers outside the cluster say how they are named.
 */
export function groupSummary(view: GroupView, figure: ClusterFigure | null, majority: string | null = null): string[] {
  if (view.group.kind === 'external') return ['Brokers this cluster links to, named by host and port'];
  const loaded: { node: GraphNode; measure: Measure; level: number }[] = [];
  for (const node of view.nodes) {
    const measure = tileFigure(node, figure);
    if (measure?.value == null) continue;
    loaded.push({ node, measure, level: measureFraction(measure) ?? measure.value });
  }
  // Highest first; equal levels by name, so the line does not flicker between equals on a refresh.
  loaded.sort((a, b) => b.level - a.level || compare(a.node.name, b.node.name));
  // A figure with a scale is said as a share of it ("Memory 53%"), short enough for a pair's narrow header.
  const figureWords = (m: Measure) => {
    const share = measureFraction(m);
    return share === null || m.unit === 'ratio' ? measureWords(m) : Math.round(share * 100) + '%';
  };
  const said = (e: (typeof loaded)[number]) =>
    nodeName(e.node) + ' · ' + e.measure.label + ' ' + figureWords(e.measure);
  const versions = [
    ...new Set(
      view.nodes
        .filter(answered)
        .map(versionOf)
        .filter((v): v is string => Boolean(v)),
    ),
  ].sort(compare);
  const ownVersions = versions.length === 1 && versions[0] === majority ? [] : versions;
  const serving = view.nodes.filter((n) => stateKindOf(n) === 'live');
  const uptime =
    view.group.kind === 'pair' && serving.length === 1
      ? serving[0].measures.find((m) => m.unit === 'seconds' && m.value != null)
      : undefined;
  const roles = new Map<string, string[]>();
  for (const node of view.nodes) roles.set(node.role, [...(roles.get(node.role) ?? []), nodeName(node)]);
  const candidates = [
    ownVersions.length === 1 ? 'Version ' + ownVersions[0] : null,
    ownVersions.length > 1 ? 'Versions ' + ownVersions.slice(0, -1).join(', ') + ' and ' + ownVersions.at(-1) : null,
    loaded.length > 1 ? 'Busiest ' + said(loaded[0]) : null,
    uptime ? nodeName(serving[0]) + ' serving for ' + measureWords(uptime) : null,
    loaded.length > 1 ? 'Quietest ' + said(loaded.at(-1)!) : null,
    roles.size > 1 && view.nodes.length <= 4
      ? [...roles].map(([role, names]) => role + ' ' + names.join(', ')).join(' · ')
      : null,
  ];
  return candidates.filter((line): line is string => line !== null).slice(0, view.group.kind === 'pair' ? 1 : 2);
}

/* ---------------------------------------------------------------- links */

const PAIR_LINK_SHORT: Record<Tone, string> = {
  ok: 'Replication in step',
  warn: 'Replication needs attention',
  danger: 'Replication broken',
  unknown: 'Replication not read',
};

/**
 * How a pair states its link between its tiles: in its own words, or, where the group's header or one of the pair's tiles
 * already says them, as its glyph alone (`quiet`), with the short form for a screen reader. A fact is said once.
 */
export function pairLinkWords(
  edge: GraphEdge,
  groupWords: string | null | undefined,
  tileStates: readonly string[] = [],
): { words: string; broken: boolean; quiet: boolean } {
  const plain = (s: string) => s.trim().replace(/\.$/, '').toLowerCase();
  const words = edge.words ? plain(edge.words) : '';
  const said =
    words !== '' &&
    ((groupWords != null && plain(groupWords).includes(words)) || tileStates.some((s) => plain(s) === words));
  if (said) return { words: PAIR_LINK_SHORT[edge.tone], broken: edge.broken && edge.tone !== 'danger', quiet: true };
  return { words: edge.words, broken: edge.broken, quiet: false };
}

/** A link is listed in words when it is in trouble, or when there are few enough in step to list. */
export const IN_STEP_LISTED_UP_TO = 12;

/**
 * The network links that join a group to the one beside it, drawn between their two boxes with their words. A chain is a
 * run of groups joined one to the next; a link between groups that are not neighbours stays in words under its group.
 */
export interface Bridges {
  /** The groups in their order, each run of joined groups as one entry. */
  chains: GroupView[][];
  /** The links drawn between two neighbours, by the group they leave from. */
  between: Map<string, GraphEdge[]>;
  /** Every drawn link's id. */
  ids: Set<string>;
}

export function bridgesOf(graph: TopologyGraph, groups: GroupView[]): Bridges {
  const placing = new Map<string, string>();
  for (const v of groups) for (const n of v.nodes) placing.set(n.id, v.group.id);
  const between = new Map<string, GraphEdge[]>();
  const ids = new Set<string>();
  for (let i = 0; i + 1 < groups.length; i += 1) {
    const here = groups[i].group.id;
    const next = groups[i + 1].group.id;
    const joining = graph.edges.filter((e) => {
      const ends = [placing.get(e.from), placing.get(e.to)];
      return e.kind === 'network' && ends.includes(here) && ends.includes(next) && here !== next;
    });
    if (joining.length > 0) {
      between.set(here, joining);
      for (const e of joining) ids.add(e.id);
    }
  }
  const chains: GroupView[][] = [];
  for (const [i, view] of groups.entries()) {
    if (i > 0 && between.has(groups[i - 1].group.id)) chains[chains.length - 1].push(view);
    else chains.push([view]);
  }
  return { chains, between, ids };
}

export const linkInTrouble = (edge: Pick<GraphEdge, 'tone' | 'broken'>) => edge.broken || edge.tone !== 'ok';

export interface GroupLinks {
  /** A pair's own replication, shown between its two tiles. */
  inline: GraphEdge[];
  /** Links in trouble whose source node is in the group. */
  trouble: GraphEdge[];
  /** Links in step whose source is in the group, when there are few enough to list. */
  inStep: GraphEdge[];
  /** Links in step that are only counted. */
  inStepCounted: number;
}

/**
 * The links to state under each group. A link belongs to the group of its source node. A pair's link between its own two
 * nodes is shown inside the pair. Every other link in trouble is listed under its group; the ones in step are listed too
 * while there are 12 or fewer in all, and counted beyond that.
 */
export function linksByGroup(
  graph: TopologyGraph,
  views: GroupView[],
  /** Links drawn between two groups already (`bridgesOf`): they are not stated again under a group. */
  skip: ReadonlySet<string> = new Set(),
): Map<string, GroupLinks> {
  const placing = new Map<string, string>();
  for (const v of views) for (const n of v.nodes) placing.set(n.id, v.group.id);
  const out = new Map<string, GroupLinks>(
    views.map((v) => [v.group.id, { inline: [], trouble: [], inStep: [], inStepCounted: 0 }]),
  );
  const kinds = new Map(views.map((v) => [v.group.id, v.group.kind]));
  const rest: GraphEdge[] = [];
  for (const edge of graph.edges) {
    if (skip.has(edge.id)) continue;
    const from = placing.get(edge.from);
    const to = placing.get(edge.to);
    if (from === undefined || to === undefined) continue;
    if (from === to && kinds.get(from) === 'pair') out.get(from)!.inline.push(edge);
    else rest.push(edge);
  }
  const listInStep = rest.filter((e) => !linkInTrouble(e)).length <= IN_STEP_LISTED_UP_TO;
  for (const edge of rest) {
    const links = out.get(placing.get(edge.from)!)!;
    if (linkInTrouble(edge)) links.trouble.push(edge);
    else if (listInStep) links.inStep.push(edge);
    else links.inStepCounted += 1;
  }
  return out;
}

/* ------------------------------------------------------------- keyboard */

export interface Box {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

/**
 * The tile a key moves to. Left and right are the previous and next in reading order, Home and End the first and the
 * last; up and down are the tile whose centre is nearest above or below (the nearest row first, then the nearest
 * across). The ends stay where they are. Null for a key that moves nowhere.
 */
export function moveFocus(
  key: string,
  order: readonly string[],
  boxes: ReadonlyMap<string, Box>,
  current: string,
): string | null {
  const at = order.indexOf(current);
  if (at < 0 || order.length === 0) return null;
  if (key === 'Home') return order[0];
  if (key === 'End') return order[order.length - 1];
  if (key === 'ArrowLeft') return order[Math.max(0, at - 1)];
  if (key === 'ArrowRight') return order[Math.min(order.length - 1, at + 1)];
  if (key !== 'ArrowUp' && key !== 'ArrowDown') return null;
  const here = boxes.get(current);
  if (!here) return null;
  const hx = (here.left + here.right) / 2;
  const hy = (here.top + here.bottom) / 2;
  const sign = key === 'ArrowDown' ? 1 : -1;
  let best: { id: string; dy: number; dx: number } | null = null;
  for (const id of order) {
    const box = boxes.get(id);
    if (!box || id === current) continue;
    const dy = ((box.top + box.bottom) / 2 - hy) * sign;
    // Anything on the same row (within half a tile) is a neighbour sideways, not above or below.
    if (dy <= (here.bottom - here.top) / 2) continue;
    const dx = Math.abs((box.left + box.right) / 2 - hx);
    if (!best || dy < best.dy - 1 || (Math.abs(dy - best.dy) <= 1 && dx < best.dx)) best = { id, dy, dx };
  }
  return best?.id ?? null;
}

/* --------------------------------------------------------- announcements */

const TIER_WORDS: Record<TileTier, string> = {
  full: 'Tiles are full again',
  compact: 'Tiles are now compact',
  cell: 'Tiles are now cells',
};

/**
 * What a screen reader hears when a read changes the diagram: a change of tier, nodes that came or went, and the chosen
 * node's new state. Null when nothing it should hear changed.
 */
export function announcement(
  before: TopologyGraph,
  after: TopologyGraph,
  tiers: { before: TileTier; after: TileTier },
  selectedId: string | null,
): string | null {
  const parts = [
    tiers.before === tiers.after ? null : TIER_WORDS[tiers.after] + ': ' + after.nodes.length + ' nodes.',
    presenceChange(before, after),
    stateChange(before, after, selectedId),
  ].filter((p): p is string => p !== null);
  return parts.length > 0 ? parts.join(' ') : null;
}

/* ------------------------------------------------------------ attention */

type AttentionRow = TopologyGraph['attention'][number];

/** Whether the read is not whole: the server says so, or fewer nodes answered than are known. */
export const partialRead = (graph: TopologyGraph): boolean =>
  !graph.complete || graph.strip.answered < graph.strip.total;

/**
 * The rows Needs attention adds for the nodes that did not answer or have not been read, which the server's own rows do
 * not name: one row for a run of them in a group ("20 brokers not reached", under the group's name), one per node
 * otherwise, with the reason the system gave. Derived here from the nodes, so the list never says "nothing" while a
 * tile says down; the server's words are not changed.
 */
/**
 * Whether a server attention row (its id) is about the node (its id). Most systems use the node's own id; Kafka names
 * a row `broker:3` or `controller:3` for the node `kafka:broker:3`, `kafka:controller:3` or `kafka:broker+controller:3`,
 * so the kind in the row must be one of the node's kinds and the native ids must be equal.
 */
function isSameNode(rowId: string, nodeId: string): boolean {
  const [rowKind, ...rowNative] = rowId.split(':');
  const [, nodeKinds, ...nodeNative] = nodeId.split(':');
  if (!nodeKinds || rowNative.length === 0 || nodeNative.length === 0) return false;
  return rowNative.join(':') === nodeNative.join(':') && nodeKinds.split('+').includes(rowKind);
}

export function unreadRows(graph: TopologyGraph): AttentionRow[] {
  const covered = (node: GraphNode) =>
    graph.attention.some((row) => row.id === node.id || row.subject === node.name || isSameNode(row.id, node.id));
  const noun = (n: number) =>
    graph.system === 'kafka' ? (n === 1 ? 'broker' : 'brokers') : n === 1 ? 'node' : 'nodes';
  const runs = new Map<string, { group: string; kind: 'down' | 'unknown'; nodes: GraphNode[] }>();
  for (const node of graph.nodes) {
    const kind = stateKindOf(node);
    if (node.kind === 'external' || (kind !== 'down' && kind !== 'unknown') || covered(node)) continue;
    const group = node.groupIds[0] ?? NO_GROUP.id;
    const key = group + '|' + kind;
    const run = runs.get(key) ?? { group, kind, nodes: [] };
    run.nodes.push(node);
    runs.set(key, run);
  }
  const labels = new Map(graph.groups.map((g) => [g.id, g.label]));
  return [...runs.values()].map(({ group, kind, nodes }) => {
    const tone = kind === 'unknown' ? 'unknown' : nodes.some((n) => n.tone === 'danger') ? 'danger' : 'warn';
    const what = kind === 'down' ? 'not reached' : 'not read yet';
    if (nodes.length === 1) {
      const [node] = nodes;
      const words = (kind === 'down' ? 'Not reached' : 'Not read yet') + (node.reason ? ': ' + node.reason : '');
      return { id: 'unread:' + node.id, subject: node.name, words, tone, path: null };
    }
    return {
      id: 'unread:' + group + ':' + kind,
      subject: labels.get(group) ?? NO_GROUP.label,
      words: nodes.length + ' ' + noun(nodes.length) + ' ' + what + ': the table lists each with its reason',
      tone,
      path: null,
    };
  });
}
