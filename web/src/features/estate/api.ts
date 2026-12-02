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
