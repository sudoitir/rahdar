import { useQuery, type UseQueryResult } from '@tanstack/react-query';

import { type ApiError, clusterKey, request } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

export type UnusedView = Schemas['UnusedView'];
export type UnusedItem = Schemas['UnusedItemView'];

/** Worked out at most once an hour by the server, so there is nothing to poll for. */
export function useUnused(clusterId: string): UseQueryResult<UnusedView, ApiError> {
  return useQuery({
    queryKey: clusterKey(clusterId, 'unused'),
    queryFn: () => request<UnusedView>(`/clusters/${clusterId}/unused`),
    staleTime: 10 * 60_000,
  });
}
