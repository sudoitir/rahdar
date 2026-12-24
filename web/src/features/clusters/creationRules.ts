import { useQuery } from '@tanstack/react-query';

import { request } from '../../kernel/api/request.ts';
import type { ApiError } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { matchesPattern } from '../../kernel/auth/pattern.ts';
import { formatNumber } from '../../ui/number.ts';
import { keys } from './api.ts';

export type CreationRules = components['schemas']['CreationRules'];

const LOWER_CASE = /^[a-z0-9._-]+$/;

/** What the rules say of names, for beside the field; null when any name is allowed. */
export function nameRule(rules: CreationRules | undefined): string | null {
  if (!rules) return null;
  const said = [
    rules.namePatterns.length > 0 ? `Matches ${rules.namePatterns.join(' or ')}` : null,
    rules.lowerCase ? 'lower case only' : null,
  ].filter((part) => part !== null);
  if (said.length === 0) return null;
  const text = said.join(', ');
  return `${text.charAt(0).toUpperCase()}${text.slice(1)}.`;
}

/** Why a new name breaks the rules, or null when it is empty or allowed. */
export function nameRuleProblem(rules: CreationRules | undefined, name: string): string | null {
  const trimmed = name.trim();
  if (!rules || trimmed === '') return null;
  if (rules.lowerCase && !LOWER_CASE.test(trimmed)) return 'Use only a to z, 0 to 9, dot, dash and underscore.';
  if (rules.namePatterns.length > 0 && !rules.namePatterns.some((p) => matchesPattern(p, trimmed))) {
    return `A new name must match ${rules.namePatterns.join(' or ')}.`;
  }
  return null;
}

export function partitionsRuleProblem(rules: CreationRules | undefined, partitions: number): string | null {
  const most = rules?.maxPartitions;
  return most != null && partitions > most ? `At most ${formatNumber(most)} partitions are allowed.` : null;
}

export function replicationRuleProblem(rules: CreationRules | undefined, factor: number): string | null {
  const fewest = rules?.minReplicationFactor;
  return fewest != null && factor < fewest ? `At least ${formatNumber(fewest)} replicas are required.` : null;
}

/** A whole number of days, hours, minutes or seconds, the largest unit that says it exactly. */
function longestInWords(ms: number): string {
  const units = [
    ['day', 86_400_000],
    ['hour', 3_600_000],
    ['minute', 60_000],
    ['second', 1_000],
  ] as const;
  const unit = units.find(([, size]) => ms % size === 0);
  if (!unit) return `${formatNumber(ms)} ms`;
  const count = ms / unit[1];
  return `${formatNumber(count)} ${unit[0]}${count === 1 ? '' : 's'}`;
}

/** Why a topic's retention breaks the rules; one that is only compacted keeps records by key, not by time. */
export function retentionRuleProblem(
  rules: CreationRules | undefined,
  retentionMs: string | number,
  cleanupPolicy: string,
): string | null {
  const longest = rules?.maxRetentionMs;
  if (longest == null || cleanupPolicy === 'compact') return null;
  const text = String(retentionMs).trim();
  const given = Number(text);
  return text !== '' && given >= 0 && given <= longest
    ? null
    : `Enter at most ${longest} (${longestInWords(longest)}).`;
}

/**
 * The naming rules and limits an administrator set for new resources on this cluster. Unknown while they load or when
 * they cannot be read, which restricts nothing: the server checks them either way.
 */
export function useCreationRules(clusterId: string, enabled = true): CreationRules | undefined {
  return useQuery<CreationRules, ApiError>({
    queryKey: keys.creationRules(clusterId),
    queryFn: () => request<CreationRules>(`/clusters/${clusterId}/creation-rules`),
    enabled,
  }).data;
}
