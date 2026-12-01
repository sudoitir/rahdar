import type { GraphEdge, GraphFact, GraphMeasure, GraphNode, GraphTone, TopologyGraph } from './api.ts';

export const NOT_REPORTED = 'Not reported';

type Unit = GraphMeasure['unit'];
type BadgeTone = 'neutral' | 'info' | 'warning' | 'danger';

const IEC = ['B', 'KiB', 'MiB', 'GiB', 'TiB', 'PiB'] as const;
const COUNT = new Intl.NumberFormat('en-US');

function bytesWords(value: number): string {
  let scaled = Math.abs(value);
  let step = 0;
  while (scaled >= 1024 && step < IEC.length - 1) {
    scaled /= 1024;
    step += 1;
  }
  const digits = step === 0 || scaled >= 10 ? 0 : 1;
  const sign = value < 0 ? '-' : '';
  return `${sign}${scaled.toFixed(digits)} ${IEC[step]}`;
}

function percentWords(ratio: number): string {
  const percent = ratio * 100;
  return `${percent >= 10 || Number.isInteger(percent) ? Math.round(percent) : percent.toFixed(1)}%`;
}

function durationWords(seconds: number): string {
  const total = Math.max(0, Math.round(seconds));
  const days = Math.floor(total / 86_400);
  const hours = Math.floor((total % 86_400) / 3_600);
  const minutes = Math.floor((total % 3_600) / 60);
  if (days > 0) return `${days}d ${hours}h`;
  if (hours > 0) return `${hours}h ${minutes}m`;
  if (minutes > 0) return `${minutes}m ${total % 60}s`;
  return `${total}s`;
}

/** A number in the words of its unit: bytes in IEC, a ratio as a percent, seconds as a duration. */
export function unitWords(unit: Unit, value: number): string {
  switch (unit) {
    case 'bytes':
      return bytesWords(value);
    case 'ratio':
      return percentWords(value);
    case 'seconds':
      return durationWords(value);
    case 'records':
      return `${COUNT.format(value)} ${value === 1 ? 'record' : 'records'}`;
    case 'count':
      return COUNT.format(value);
  }
}

/** A measure's value as the box states it; a value the system did not report is "Not reported", never zero. */
export function measureValueWords(measure: GraphMeasure): string {
  if (measure.value === null || measure.value === undefined) return NOT_REPORTED;
  const atLeast = measure.atLeast ? 'at least ' : '';
  const value = `${atLeast}${unitWords(measure.unit, measure.value)}`;
  // A floor is a minimum the value should stay above: it is said as one, never as a share of a limit.
  return measure.limitKind === 'floor' && measure.limit != null
    ? `${value}, minimum ${unitWords(measure.unit, measure.limit)}`
    : value;
}

/** The panel's sentence: the value, and its limit where it has one. */
export function measureWords(measure: GraphMeasure): string {
  const value = measureValueWords(measure);
  if (measure.value === null || measure.value === undefined) {
    // The reason is said once: where it only repeats the value it is left out.
    return measure.reason && measure.reason !== value ? `${value}: ${measure.reason}` : value;
  }
  if (measure.limit === null || measure.limit === undefined || measure.limitKind === 'floor') return value;
  return `${value} of ${unitWords(measure.unit, measure.limit)}`;
}

/** Whether a value is on the wrong side of its limit: above a ceiling, or below a floor. */
export function beyondLimit(measure: GraphMeasure): boolean {
  if (measure.value === null || measure.value === undefined || measure.limit === null || measure.limit === undefined) {
    return false;
  }
  return measure.limitKind === 'floor' ? measure.value < measure.limit : measure.value > measure.limit;
}

/** How full a measure is, as a fraction of its limit (a ratio is its own fraction), or null when it has no scale. May exceed 1. */
export function measureFraction(measure: GraphMeasure): number | null {
  // A floor has no fill toward its limit: more of it is better, so a bar would read as danger.
  if (measure.value === null || measure.value === undefined || measure.limitKind === 'floor') return null;
  if (measure.limit !== null && measure.limit !== undefined && measure.limit > 0) return measure.value / measure.limit;
  return measure.unit === 'ratio' ? measure.value : null;
}

const BADGE: Record<GraphTone, BadgeTone> = { ok: 'neutral', unknown: 'info', warn: 'warning', danger: 'danger' };

export const toneBadge = (tone: GraphTone): BadgeTone => BADGE[tone];

/** The verdict a tone stands for, in words. */
const WORDS: Record<GraphTone, string> = {
  ok: 'Healthy',
  warn: 'Degraded',
  danger: 'Critical',
  unknown: 'Not fully read',
};

export const toneWords = (tone: GraphTone): string => WORDS[tone];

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

export function edgeSentence(graph: TopologyGraph, edge: GraphEdge): string {
  const name = (id: string) => graph.nodes.find((n) => n.id === id)?.name ?? id;
  const count = edge.count === null || edge.count === undefined ? '' : ` (${COUNT.format(edge.count)})`;
  const link = edge.directed ? `${name(edge.from)} to ${name(edge.to)}` : `${name(edge.from)} and ${name(edge.to)}`;
  return `${link}: ${edge.words}${count}${edge.broken ? ', broken' : ''}`;
}

/**
 * What an edge's label draws. A line that is in step is a short chip, its exact count where it has one (the words are in
 * the list a screen reader reads and in the panel); a line in trouble says its words, which are the news.
 */
export function edgeLabel(edge: GraphEdge): string {
  if (edge.tone !== 'ok' || edge.count === null || edge.count === undefined) return edge.words;
  return COUNT.format(edge.count);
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
