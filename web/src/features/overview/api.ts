import { useQuery, type UseQueryResult } from '@tanstack/react-query';

import type { PagedView } from '../../kernel/api/paging.ts';
import { ApiError, clusterKey, request } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

export type ClusterOverviewView = Schemas['ClusterOverviewView'];
export type OverviewHealth = Schemas['OverviewHealth'];
export type OverviewAttention = Schemas['OverviewAttention'];
export type OverviewAttentionItem = Schemas['OverviewAttentionItem'];
export type OverviewFigure = Schemas['OverviewFigure'];
export type OverviewFigures = Schemas['OverviewFigures'];
export type OverviewActivity = Schemas['OverviewActivity'];
export type OverviewActivityItem = Schemas['OverviewActivityItem'];
export type OverviewNodes = Schemas['OverviewNodes'];
export type OverviewNode = Schemas['OverviewNode'];
export type OverviewSourceStatus = Schemas['OverviewSourceStatus'];
export type Rate = Schemas['Rate'];
export type SubscriptionRow = Schemas['SubscriptionView'];

/** What waits on each node, by subscription. */
export function useNodeBacklogs(clusterId: string) {
  return useQuery({
    queryKey: clusterKey(clusterId, 'subscriptions', { sort: '-depth', size: 200 }),
    queryFn: () => request<PagedView<SubscriptionRow>>(`/clusters/${clusterId}/subscriptions?sort=-depth&size=200`),
    refetchInterval: 15_000,
  });
}

export const keys = {
  overview: (id: string) => clusterKey(id, 'overview'),
};

/** How often the server rebuilds the figures behind the overview (its digest's lifetime). */
export const OVERVIEW_REFRESH_MS = 15_000;

/**
 * One cluster's overview. It refreshes every 15 s and when the window regains focus, which is as often as its figures
 * can change; the feature has no stream topic, because a push would mostly re-read the same cache.
 */
export function useClusterOverview(clusterId: string): UseQueryResult<ClusterOverviewView, ApiError> {
  return useQuery({
    queryKey: keys.overview(clusterId),
    queryFn: () => request<ClusterOverviewView>(`/clusters/${clusterId}/overview`),
    refetchInterval: OVERVIEW_REFRESH_MS,
    refetchOnWindowFocus: true,
    // No placeholder: a refetch of the same cluster keeps its data anyway, and another cluster's Overview must never
    // stand in for this one's while it loads.
  });
}
