import { useQuery, type UseQueryResult } from '@tanstack/react-query';

import type { PagedView } from '../../kernel/api/paging.ts';
import { request, type ApiError } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

export type EstateSubscription = Schemas['EstateSubscriptionView'];

export interface EstateParams {
  q?: string;
  cluster?: string;
  sort?: string;
  page?: number;
  size?: number;
}

/** The subscriptions of every cluster the caller may read, one page of the estate-wide list. */
export function useEstateSubscriptions(params: EstateParams): UseQueryResult<PagedView<EstateSubscription>, ApiError> {
  const search = new URLSearchParams();
  if (params.q) search.set('q', params.q);
  if (params.cluster) search.set('cluster', params.cluster);
  if (params.sort) search.set('sort', params.sort);
  if (params.page && params.page > 1) search.set('page', String(params.page));
  if (params.size) search.set('size', String(params.size));
  const query = search.size > 0 ? `?${search}` : '';
  return useQuery({
    queryKey: ['estate', 'subscriptions', params],
    queryFn: () => request<PagedView<EstateSubscription>>(`/subscriptions${query}`),
    refetchInterval: 5_000,
    placeholderData: (prev) => prev,
  });
}

export type EstateOverview = Schemas['Overview'];
export type EstateClusterRow = Schemas['ClusterRow'];
export type EstateMeasure = Schemas['Measure'];
export type EstateRate = Schemas['Rate'];
export type EstateAttentionItem = Schemas['AttentionItem'];
export type EstateTopBacklog = Schemas['TopBacklog'];
export type EstateStalled = Schemas['StalledSubscription'];
export type EstateRecentChange = Schemas['RecentChange'];
export type EstateFindResult = Schemas['FindResult'];
export type EstateFindItem = Schemas['FindItem'];

/** How often the overview is read: the server builds each cluster's digest once per 15 s, so asking faster adds nothing. */
export const OVERVIEW_REFRESH_MS = 15_000;

export const keys = {
  overview: ['estate', 'overview'] as const,
  find: (q: string) => ['estate', 'find', q] as const,
};

/** The Dashboard's one read: every cluster the viewer may see, the attention list, the top lists and recent changes. */
export function useEstateOverview(): UseQueryResult<EstateOverview, ApiError> {
  return useQuery({
    queryKey: keys.overview,
    queryFn: () => request<EstateOverview>('/estate/overview'),
    refetchInterval: OVERVIEW_REFRESH_MS,
    refetchIntervalInBackground: false,
    placeholderData: (prev) => prev,
  });
}

/** Destinations and subscriptions matching a name across every cluster the viewer may read; two characters at least. */
export function useEstateFind(q: string, enabled: boolean): UseQueryResult<EstateFindResult, ApiError> {
  return useQuery({
    queryKey: keys.find(q),
    queryFn: () => request<EstateFindResult>(`/estate/find?q=${encodeURIComponent(q)}&limit=8`),
    enabled: enabled && q.length >= 2,
    placeholderData: (prev) => prev,
  });
}
