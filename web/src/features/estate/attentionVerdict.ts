import type { EstateAttentionItem, EstateOverview } from './api.ts';
import { basisOf, causeLine, clustersOf, needsAttention } from './clusterState.ts';

/**
 * A finding as the panel reads it. `sinceKind` says whether `since` is an exact start (an alert's) or only when this
 * server first saw the state; the panel words them differently. The overview carries it once the API does, and until
 * then it is absent and a health finding reads "Since unknown".
 */
export type AttentionRowData = EstateAttentionItem & { sinceKind?: 'EXACT' | 'FIRST_SEEN' | null };

/** A finding's severity as a word: a cluster nobody answers is unreachable, not merely critical. */
export function severityOf(item: AttentionRowData): { word: string; tone: 'neutral' | 'warning' | 'danger' } {
  if (item.kind === 'CLUSTER_UNREACHABLE') return { word: 'Unreachable', tone: 'danger' };
  if (item.severity === 'critical') return { word: 'Critical', tone: 'danger' };
  if (item.severity === 'warning') return { word: 'Warning', tone: 'warning' };
  return { word: 'Notice', tone: 'neutral' };
}

/**
 * Every finding the Dashboard counts, in one list: the server's findings (health, reachability, alerts, stalled
 * subscriptions), then a warning for each cluster the server did not count that the panel does (figures that are not
 * current, or a server that does not yet list stalled subscriptions). So the list, the panel's headings and the cards'
 * badges agree on which clusters need attention.
 */
export function attentionRows(overview: EstateOverview, now: number): AttentionRowData[] {
  const items: AttentionRowData[] = overview.attention.items;
  const listed = new Set(items.map((i) => i.clusterId).filter(Boolean));
  const basis = basisOf(overview);
  const added: AttentionRowData[] = clustersOf(overview)
    // A cluster the server counts is the server's to list; the console adds only figures that are not current.
    .filter((c) => !listed.has(c.id) && !c.needsAttention && needsAttention(c, basis))
    .map((c) => ({
      kind: 'CLUSTER_DEGRADED',
      severity: 'warning',
      clusterId: c.id,
      clusterName: c.name,
      subject: c.name,
      words: causeLine(c, now, basis.stalled.get(c.id)),
      since: null,
      sinceKind: null,
      target: { view: 'cluster', id: c.id },
    }));
  return added.length === 0 ? items : [...items, ...added];
}

/** "3 clusters need attention: 1 critical, 1 unreachable, 1 warning. 1 held operation." */
export function verdictSentence(items: AttentionRowData[], truncated: number): string {
  const worst = new Map<string, 'unreachable' | 'critical' | 'warning'>();
  let held = 0;
  const rank = { unreachable: 3, critical: 2, warning: 1 } as const;
  for (const item of items) {
    if (item.kind === 'APPROVAL') {
      held += 1;
      continue;
    }
    if (!item.clusterId || item.severity === 'info') continue;
    const level = item.kind === 'CLUSTER_UNREACHABLE' ? 'unreachable' : item.severity;
    const known = worst.get(item.clusterId);
    if (!known || rank[level] > rank[known]) worst.set(item.clusterId, level);
  }
  const counts = { unreachable: 0, critical: 0, warning: 0 };
  for (const level of worst.values()) counts[level] += 1;
  const parts = (['critical', 'unreachable', 'warning'] as const)
    .filter((level) => counts[level] > 0)
    .map((level) => `${counts[level]} ${level}`);
  const atLeast = truncated > 0 ? 'At least ' : '';
  const sentences: string[] = [];
  if (worst.size > 0) {
    sentences.push(
      `${atLeast}${worst.size} ${worst.size === 1 ? 'cluster needs' : 'clusters need'} attention: ${parts.join(', ')}.`,
    );
  }
  if (held > 0) sentences.push(`${held} held ${held === 1 ? 'operation' : 'operations'}.`);
  if (sentences.length === 0)
    sentences.push(`${items.length} ${items.length === 1 ? 'finding needs' : 'findings need'} attention.`);
  return sentences.join(' ');
}
