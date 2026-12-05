import type { EstateAttentionItem } from './api.ts';

/**
 * A finding as the panel reads it. `sinceKind` says whether `since` is an exact start (an alert's) or only when this
 * server first saw the state; the panel words them differently. The overview carries it once the API does, and until
 * then it is absent and a health finding reads "Since unknown".
 */
export type AttentionRowData = EstateAttentionItem & { sinceKind?: 'EXACT' | 'FIRST_SEEN' | null };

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

