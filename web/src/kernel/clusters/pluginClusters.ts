import { queryOptions, useQuery } from '@tanstack/react-query';

import { requestAll } from '../api/paging.ts';
import type { ApiError } from '../api/request.ts';
import type { components } from '../api/schema.d.ts';

export type PluginClusterSummary = components['schemas']['PluginClusterSummary'];
export type ClusterSummary = components['schemas']['ClusterSummary'];

/** The clusters whose kind a plugin adds. Their ids share one space with the brokers' and their lists do not. */
export const pluginClustersKey = ['plugin-clusters'] as const;

export const pluginClustersOptions = queryOptions<PluginClusterSummary[], ApiError>({
  queryKey: pluginClustersKey,
  queryFn: () => requestAll<PluginClusterSummary>('/plugin-clusters'),
  staleTime: 5_000,
});

export const brokerClustersOptions = queryOptions<ClusterSummary[], ApiError>({
  queryKey: ['clusters'],
  queryFn: () => requestAll<ClusterSummary>('/clusters'),
});

/** Whose cluster it is: one of a message broker, or one whose kind a plugin adds, which has pages of its own. */
export type ClusterPlace = 'broker' | 'plugin';

/**
 * Which of the two a cluster is. Undefined for no cluster, and until a list that names it has arrived. When the plugins'
 * list cannot be read the cluster is taken for a broker's, whose own read then says what is wrong.
 */
export function useClusterPlace(clusterId: string | undefined): ClusterPlace | undefined {
  const plugins = useQuery({ ...pluginClustersOptions, enabled: Boolean(clusterId) });
  const listed = useQuery({
    ...brokerClustersOptions,
    enabled: false,
    select: (list) => list.some((cluster) => cluster.id === clusterId),
  }).data;
  if (!clusterId) return undefined;
  if (plugins.data?.some((cluster) => cluster.id === clusterId)) return 'plugin';
  return listed || plugins.data || plugins.isError ? 'broker' : undefined;
}
