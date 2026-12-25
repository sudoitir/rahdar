import { useQuery, type UseQueryResult } from '@tanstack/react-query';

import { request, type ApiError } from '../../../kernel/api/request.ts';
import type { components } from '../../../kernel/api/schema.d.ts';
import { hasStart, type DependencySearch } from './search.ts';

type Schemas = components['schemas'];

export type DependencyView = Schemas['DependencyView'];
export type DependencyThing = Schemas['DependencyThing'];
export type DependencyLink = Schemas['DependencyLink'];
export type ApplicationMatches = Schemas['ApplicationMatches'];
type CatalogPageView = Schemas['CatalogPage'];

/** What the clusters' connections and routes tell changes with their reads, minutes apart. */
const REFRESH_MS = 60_000;

/** The fewest characters a name is searched by. */
export const MIN_QUERY = 2;

export function dependencyQuery(s: DependencySearch): string {
  const params = new URLSearchParams({ direction: s.way === 'needs' ? 'BEFORE' : 'AFTER' });
  if (s.type && s.type !== 'CLUSTER') params.set('type', s.type);
  if (s.cluster) params.set('clusterId', s.cluster);
  if (s.name && s.type !== 'CLUSTER') params.set('name', s.name);
  if (s.by && s.type === 'APPLICATION') params.set('namedBy', s.by);
  return params.toString();
}

/** What depends on the start, or what it depends on. */
export function useDependencies(search: DependencySearch): UseQueryResult<DependencyView, ApiError> {
  const query = dependencyQuery(search);
  return useQuery({
    queryKey: ['dependencies', query],
    queryFn: () => request<DependencyView>(`/dependencies?${query}`),
    enabled: hasStart(search),
    refetchInterval: REFRESH_MS,
    refetchIntervalInBackground: false,
  });
}

export function useApplicationMatches(q: string): UseQueryResult<ApplicationMatches, ApiError> {
  return useQuery({
    queryKey: ['dependencies', 'applications', q],
    queryFn: () => request<ApplicationMatches>(`/dependencies/applications?q=${encodeURIComponent(q)}`),
    enabled: q.length >= MIN_QUERY,
  });
}

/** The destinations and subscriptions of every cluster the viewer may read, with the ids that tell them apart. */
export function useResourceMatches(q: string): UseQueryResult<CatalogPageView, ApiError> {
  return useQuery({
    queryKey: ['dependencies', 'resources', q],
    queryFn: () => request<CatalogPageView>(`/estate/catalog?size=20&q=${encodeURIComponent(q)}`),
    enabled: q.length >= MIN_QUERY,
  });
}
