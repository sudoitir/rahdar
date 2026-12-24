import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';

import type { PagedView } from '../../kernel/api/paging.ts';
import { request, type ApiError } from '../../kernel/api/request.ts';
import { problemSlug } from '../../kernel/approvals/api.ts';
import { resourcePath } from '../../kernel/api/resourceId.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { rangeSpec, type MetricRange } from '../../kernel/time/ranges.ts';
import type { CatalogSearch } from './search.ts';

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
export type EstateFlowRate = Schemas['FlowRate'];
export type EstateAttentionItem = Schemas['AttentionItem'];
export type EstateTopBacklog = Schemas['TopBacklog'];
export type EstateStalled = Schemas['StalledSubscription'];
export type EstateRecentChange = Schemas['RecentChange'];
export type EstateFindResult = Schemas['FindResult'];
export type EstateFindItem = Schemas['FindItem'];
export type EstateTotals = Schemas['Totals'];
export type EstateSeries = Schemas['EstateSeries'];
export type EstateMetricSeries = Schemas['EstateMetricSeries'];
export type EstateClusterSeries = Schemas['ClusterSeries'];
export type EstateSeriesPoint = Schemas['SeriesPoint'];
export type EstateLeftOut = Schemas['LeftOut'];

export type OutlookView = Schemas['OutlookView'];
export type OutlookItem = Schemas['OutlookItem'];

/** What the clusters lose or run out of. It changes with the hourly reads. */
export function useOutlook(): UseQueryResult<OutlookView, ApiError> {
  return useQuery({
    queryKey: ['estate', 'outlook'],
    queryFn: () => request<OutlookView>('/estate/outlook'),
    staleTime: 5 * 60_000,
    refetchInterval: 5 * 60_000,
  });
}

/** How often the overview is read: the server builds each cluster's digest once per 15 s, so asking faster adds nothing. */
export const OVERVIEW_REFRESH_MS = 15_000;

export const keys = {
  overview: ['estate', 'overview'] as const,
  find: (q: string) => ['estate', 'find', q] as const,
  series: (range: MetricRange) => ['estate', 'series', range] as const,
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

/** How often a range's history is read again: no faster than the overview, and no faster than one bucket. */
export function seriesRefreshMs(range: MetricRange): number {
  return Math.max(OVERVIEW_REFRESH_MS, rangeSpec(range).stepMs);
}

/**
 * The Dashboard's history: the estate's messages added, acknowledged and backlog over `range`. The server answers from
 * one cached read per bucket, so this polls once per bucket at most. The previous range's chart stays under the
 * new one while it loads, so choosing another range never blanks the panel.
 */
export function useEstateSeries(range: MetricRange): UseQueryResult<EstateSeries, ApiError> {
  return useQuery({
    queryKey: keys.series(range),
    queryFn: () => request<EstateSeries>(`/estate/series?range=${range}`),
    refetchInterval: seriesRefreshMs(range),
    refetchIntervalInBackground: false,
    placeholderData: (prev) => prev,
  });
}

/** The names of the environments the shown clusters belong to, by id. */
export function environmentNames(overview: EstateOverview): Map<string, string> {
  return new Map(overview.environments.map((e) => [e.id, e.name]));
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

export type CatalogItem = Schemas['CatalogItem'];
export type CatalogPageView = Schemas['CatalogPage'];
export type Description = Schemas['DescriptionView'];
export type DescriptionRequest = Schemas['DescriptionRequest'];

/** Every destination and subscription the caller may read, with what each is for and whose it is; one page of it. */
export function useCatalog(
  { q, cluster, type, tag, owner, sort, page }: CatalogSearch,
  size: number,
): UseQueryResult<CatalogPageView, ApiError> {
  const search = new URLSearchParams({ size: String(size) });
  if (q) search.set('q', q);
  if (cluster) search.set('cluster', cluster);
  if (type) search.set('type', type);
  if (tag) search.set('tag', tag);
  if (owner === 'none') search.set('unowned', 'true');
  else if (owner) search.set('team', owner);
  if (sort) search.set('sort', sort);
  if (page && page > 1) search.set('page', String(page));
  return useQuery({
    queryKey: ['estate', 'catalog', search.toString()],
    queryFn: () => request<CatalogPageView>(`/estate/catalog?${search}`),
    // Sooner while something is missing, which the next listing may bring.
    refetchInterval: (q) => (q.state.data?.items.gaps?.length ? 60_000 : 300_000),
    placeholderData: (prev) => prev,
  });
}

/** Replaces what is said of a resource; saying nothing removes it. */
export function useDescribe(item: CatalogItem) {
  const qc = useQueryClient();
  return useMutation<Description, ApiError, DescriptionRequest>({
    mutationFn: (body) =>
      request(`/clusters/${item.cluster.id}${resourcePath(item.id)}/description`, {
        method: 'PUT',
        body: JSON.stringify(body),
      }),
    // Shown at once, so that opening it again starts from what was saved.
    onSuccess: (description) => {
      qc.setQueriesData<CatalogPageView>({ queryKey: ['estate', 'catalog'] }, (page) =>
        page
          ? {
              ...page,
              items: {
                ...page.items,
                data: page.items.data.map((i) =>
                  i.id === item.id && i.cluster.id === item.cluster.id ? { ...i, description } : i,
                ),
              },
            }
          : page,
      );
      void qc.invalidateQueries({ queryKey: ['estate', 'catalog'] });
    },
    // Awaited only for a conflict: that is told once the page holds what it was refused for.
    onError: (error) => {
      const read = qc.invalidateQueries({ queryKey: ['estate', 'catalog'] });
      return problemSlug(error) === 'stale-preview' ? read : undefined;
    },
  });
}
