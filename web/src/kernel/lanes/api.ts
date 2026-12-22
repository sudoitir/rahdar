import { useQuery } from '@tanstack/react-query';

import type { PagedView } from '../api/paging.ts';
import { clusterKey, request } from '../api/request.ts';
import type { components } from '../api/schema.d.ts';
import { rangeSpec } from '../time/ranges.ts';
import { useServerNow } from '../time/time.ts';
import type { SubscriptionHealth } from './readings.ts';

type Schemas = components['schemas'];
export type FiringAlert = Schemas['AlertFiringView'];

const REFRESH_MS = 15_000;
const PARAMS = { size: 200 };

/** What every subscription of a cluster takes in, holds and gives out. */
export const useLaneHealth = (clusterId: string) =>
  useQuery({
    queryKey: clusterKey(clusterId, 'consumer-health', PARAMS),
    queryFn: () => request<PagedView<SubscriptionHealth>>(`/clusters/${clusterId}/consumer-health?size=200`),
    refetchInterval: REFRESH_MS,
  });

/** The alerts firing in every cluster, by name. */
export const useFiringNames = (enabled: boolean) =>
  useQuery({
    enabled,
    queryKey: ['alerts', 'firing', 'names'],
    queryFn: () => request<PagedView<FiringAlert>>('/alerts/firing?page=1&size=50'),
    refetchInterval: REFRESH_MS,
  });

/** The alerts firing in one cluster, by name. */
export const useClusterFiring = (clusterId: string, enabled = true) =>
  useQuery({
    enabled,
    queryKey: clusterKey(clusterId, 'alerts', 'firing', 'names'),
    queryFn: () => request<PagedView<FiringAlert>>(`/clusters/${clusterId}/alerts/firing`),
    refetchInterval: REFRESH_MS,
  });

export type NodePair = Schemas['TopologyView']['nodes'][number];

/** The nodes of a cluster in their pairs: which stands by for which. */
export const useNodePairs = (clusterId: string) =>
  useQuery({
    queryKey: clusterKey(clusterId, 'topology'),
    queryFn: () => request<Schemas['TopologyView']>(`/clusters/${clusterId}/topology`),
    refetchInterval: REFRESH_MS,
  });

export type HourMetric = 'openbroker.enqueued' | 'openbroker.acknowledged' | 'openbroker.backlog';

/** Metrics over the last hour, a minute at a time; null for a minute nobody sampled. */
export interface Hour {
  /** The end of each minute. */
  times: number[];
  values: Partial<Record<HourMetric, (number | null)[]>>;
}

/** The last hour's grid, minute by minute, and what a history has on it. */
function useHourGrid() {
  const { windowMs, stepMs } = rangeSpec('1h');
  const end = Math.floor(useServerNow(stepMs) / stepMs) * stepMs;
  const from = end - windowMs;
  const starts = Array.from({ length: windowMs / stepMs }, (_, i) => from + i * stepMs);
  const on = (points: readonly { ts: string; value: number }[] | undefined) => {
    const at = new Map((points ?? []).map((p) => [Math.floor(Date.parse(p.ts) / stepMs) * stepMs, p.value]));
    return starts.map((ms) => at.get(ms) ?? null);
  };
  return { from, end, times: starts.map((ms) => ms + stepMs), on };
}

const seriesOf = (clusterId: string, metrics: readonly string[], from: number, end: number, resource?: string) => {
  const search = new URLSearchParams(metrics.map((m) => ['metric', m]));
  if (resource) search.set('resource', resource);
  search.set('from', new Date(from).toISOString());
  search.set('to', new Date(end).toISOString());
  return request<Schemas['MetricSeriesResponse']>(`/clusters/${clusterId}/metrics?${search}`);
};

/** A cluster's last hour. An account that reads only part of the cluster is refused, so it is asked for only when it helps. */
export function useClusterHour(clusterId: string, metrics: readonly HourMetric[], enabled: boolean) {
  const { from, end, times, on } = useHourGrid();
  return useQuery({
    queryKey: clusterKey(clusterId, 'cluster-hour', { metrics, end }),
    queryFn: () => seriesOf(clusterId, metrics, from, end),
    enabled,
    retry: false,
    // The minute that ends does not blank the chart; another cluster's hour never stands in for this one's.
    placeholderData: (prev, query) => (query?.queryKey[1] === clusterId ? prev : undefined),
    select: (data): Hour => ({
      times,
      values: Object.fromEntries(metrics.map((m) => [m, on(data.series.find((s) => s.metric === m)?.points)])),
    }),
  });
}

/**
 * What waited in one subscription over the last hour, minute by minute: the end of each minute and the amount, null for
 * a minute nobody sampled. Undefined until it is read, and where the system or the account gives no history.
 */
export function useSubscriptionHour(
  clusterId: string,
  subscriptionId: string,
): { times: number[]; values: (number | null)[] } | undefined {
  const { from, end, times, on } = useHourGrid();
  const { data } = useQuery({
    queryKey: clusterKey(clusterId, 'subscription-hour', { resource: subscriptionId, end }),
    queryFn: () => seriesOf(clusterId, ['openbroker.backlog'], from, end, subscriptionId),
    retry: false,
  });
  const points = data?.series.find((s) => s.metric === 'openbroker.backlog')?.points;
  if (!points || points.length === 0) return undefined;
  return { times, values: on(points) };
}
