import type { EstateClusterRow, EstateOverview } from './api.ts';
import { elapsedLabel } from '../../kernel/time/time.ts';

export type Tone = 'neutral' | 'warning' | 'danger';
export type Cluster = EstateClusterRow & { systemId: string; systemName: string };

/** Attention clusters shown as full cards; the rest of them are one-line tiles. */
export const CARD_CAP = 12;
/** Above this many healthy clusters on view their tiles fold into one line per system. */
export const FOLD_ABOVE = 96;

const HEALTH_WORD: Record<EstateClusterRow['health'], string> = {
  OK: 'Healthy',
  DEGRADED: 'Degraded',
  CRITICAL: 'Critical',
  UNKNOWN: 'Unknown',
};

/**
 * A cluster's state in one word. A cluster whose brokers do not answer is unreachable, which is a different fact
 * from a degraded one, so it is never called by its last health.
 */
export function stateOf(c: EstateClusterRow): { word: string; tone: Tone } {
  if (c.reachability === 'NEVER_CONTACTED') return { word: 'Never contacted', tone: 'warning' };
  if (c.reachability === 'UNREACHABLE') return { word: 'Unreachable', tone: 'danger' };
  if (c.health === 'CRITICAL') return { word: HEALTH_WORD.CRITICAL, tone: 'danger' };
  if (c.health === 'DEGRADED') return { word: HEALTH_WORD.DEGRADED, tone: 'warning' };
  return { word: c.reachability === 'PARTIAL' ? 'Partly reachable' : HEALTH_WORD[c.health], tone: 'neutral' };
}

/** "4 min": how old the figures of a stale cluster are. */
export function ageOf(c: EstateClusterRow, now: number): string | null {
  return c.freshness.asOf ? elapsedLabel(now - Date.parse(c.freshness.asOf)) : null;
}

/**
 * The word on a cluster's badge. A cluster whose figures are not current says so beside its health and never wears a
 * bare "OK": "Stale · 4 min" carries the staleness, and the health it last had is written next to it.
 */
export function badgeOf(c: EstateClusterRow, now: number): { word: string; tone: Tone } {
  const state = stateOf(c);
  if (state.tone !== 'neutral') return state;
  if (c.freshness.state === 'STALE') {
    const age = ageOf(c, now);
    return { word: age ? `Stale · ${age}` : 'Stale', tone: 'warning' };
  }
  if (c.freshness.state === 'UNAVAILABLE') return { word: 'Unavailable', tone: 'warning' };
  return state;
}

export interface AttentionBasis {
  /** The names of the stalled subscriptions the Dashboard lists, by cluster. */
  stalled: ReadonlyMap<string, readonly string[]>;
  consumerHealthEnabled: boolean;
}

/**
 * A cluster needs attention when its health is not OK, it is not fully reachable, its figures are not current, an
 * alert is firing on it, or a subscription on it has stalled (a criterion dropped when consumer health is off).
 */
export function needsAttention(c: EstateClusterRow, basis: AttentionBasis): boolean {
  // The server's verdict is the one model (a firing alert, a stalled subscription, health, reachability); figures that
  // are not current are the console's own reason to look again.
  return (
    c.needsAttention ||
    c.health !== 'OK' ||
    c.reachability !== 'REACHABLE' ||
    c.freshness.state !== 'LIVE' ||
    (c.firingAlerts ?? 0) > 0 ||
    (basis.consumerHealthEnabled && basis.stalled.has(c.id))
  );
}

/** 0 is the most urgent: unreachable or critical, then degraded, then stale, then alerts firing, then the rest. */
export function urgency(c: EstateClusterRow): number {
  if (c.reachability === 'UNREACHABLE' || c.health === 'CRITICAL') return 0;
  if (c.health !== 'OK' || c.reachability === 'PARTIAL') return 1;
  if (c.reachability === 'NEVER_CONTACTED' || c.freshness.state !== 'LIVE') return 2;
  if ((c.firingAlerts ?? 0) > 0) return 3;
  return 4;
}

/**
 * The badge of a cluster that needs attention. It never says "Healthy": a cluster on the list for a firing alert or a
 * stalled subscription wears the severity of its finding (the same word the Needs attention table shows), and one
 * that is only partly reachable keeps its word in the warning tone.
 */
export function attentionBadgeOf(
  c: EstateClusterRow,
  now: number,
  severity?: { word: string; tone: Tone },
): { word: string; tone: Tone } {
  const badge = badgeOf(c, now);
  if (badge.tone !== 'neutral') return badge;
  if (c.reachability === 'PARTIAL') return { word: badge.word, tone: 'warning' };
  return severity && severity.tone !== 'neutral' ? severity : { word: 'Warning', tone: 'warning' };
}

/** "orders has stalled", or "3 subscriptions have stalled". */
export function stalledWords(names: readonly string[] | undefined): string {
  if (!names || names.length === 0) return 'A subscription has stalled';
  return names.length === 1 ? `${names[0]} has stalled` : `${names.length} subscriptions have stalled`;
}

/** The one line that says why a cluster is on the list; `stalled` names its stalled subscriptions. */
export function causeLine(c: EstateClusterRow, now: number, stalled?: readonly string[]): string {
  if (c.reachability === 'UNREACHABLE' || c.reachability === 'NEVER_CONTACTED' || c.health !== 'OK') {
    return c.healthCause ?? stateOf(c).word;
  }
  if (c.reachability === 'PARTIAL') return `${c.nodes.reachable} of ${c.nodes.total} nodes answer`;
  if (c.freshness.state !== 'LIVE') {
    const age = ageOf(c, now);
    return c.freshness.state === 'STALE'
      ? `Health read ${age ?? 'a while'} ago, not current`
      : (c.freshness.reason ?? 'Figures unavailable');
  }
  const firing = c.firingAlerts ?? 0;
  if (firing > 0) return `${firing} ${firing === 1 ? 'alert' : 'alerts'} firing`;
  if ((!stalled || stalled.length === 0) && (c.stalledSubscriptions ?? 0) > 1) {
    return `${c.stalledSubscriptions} subscriptions have stalled`;
  }
  return stalledWords(stalled);
}

export interface ClusterFilter {
  system?: string;
  env?: string;
  health?: 'attention' | 'healthy';
}

/** Every cluster of the overview with its system, in the order of the groups. */
export function clustersOf(overview: EstateOverview): Cluster[] {
  return overview.systems.flatMap(({ system, clusters }) =>
    clusters.map((c) => ({ ...c, systemId: system.id, systemName: system.name })),
  );
}

export function stalledClusters(overview: EstateOverview): Map<string, string[]> {
  const out = new Map<string, string[]>();
  for (const s of overview.stalled.items) out.set(s.cluster.id, [...(out.get(s.cluster.id) ?? []), s.name]);
  return out;
}

/** What the Dashboard counts as needing attention, read once from the overview. */
export function basisOf(overview: EstateOverview): AttentionBasis {
  return { stalled: stalledClusters(overview), consumerHealthEnabled: overview.consumerHealthEnabled };
}

export function applyFilter(clusters: Cluster[], filter: ClusterFilter, basis: AttentionBasis): Cluster[] {
  return clusters.filter(
    (c) =>
      (!filter.system || c.systemId === filter.system) &&
      (!filter.env || c.environmentId === filter.env) &&
      (!filter.health || needsAttention(c, basis) === (filter.health === 'attention')),
  );
}

const byUrgency = (a: Cluster, b: Cluster) => urgency(a) - urgency(b) || a.name.localeCompare(b.name);

export interface SystemClusters {
  id: string;
  name: string;
  attention: Cluster[];
  healthy: Cluster[];
}

/** The clusters grouped by system in a fixed order (by name), the ones needing attention worst first. */
export function groupBySystem(clusters: Cluster[], basis: AttentionBasis): SystemClusters[] {
  const groups = new Map<string, SystemClusters>();
  for (const c of clusters) {
    const group = groups.get(c.systemId) ?? { id: c.systemId, name: c.systemName, attention: [], healthy: [] };
    (needsAttention(c, basis) ? group.attention : group.healthy).push(c);
    groups.set(c.systemId, group);
  }
  return [...groups.values()]
    .sort((a, b) => a.name.localeCompare(b.name))
    .map((g) => ({
      ...g,
      attention: g.attention.sort(byUrgency),
      healthy: g.healthy.sort((a, b) => a.name.localeCompare(b.name)),
    }));
}

/** The ids that get a full card: the most urgent {@link CARD_CAP} attention clusters of the whole panel. */
export function cardIds(groups: SystemClusters[]): Set<string> {
  return new Set(
    groups
      .flatMap((g) => g.attention)
      .sort(byUrgency)
      .slice(0, CARD_CAP)
      .map((c) => c.id),
  );
}

/** Whether the healthy clusters fold: more than {@link FOLD_ABOVE} are on view, or the URL asks for it. */
export function folds(healthyOnView: number, healthy: 'show' | 'hide' | undefined): boolean {
  if (healthy === 'show') return false;
  return healthy === 'hide' || healthyOnView > FOLD_ABOVE;
}
