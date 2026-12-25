import { useQuery } from '@tanstack/react-query';

import { requestAll } from '../api/paging.ts';
import { clusterKey, request } from '../api/request.ts';
import type { components } from '../api/schema.d.ts';
import { useClusterPlace } from '../clusters/pluginClusters.ts';

type ClusterDetail = components['schemas']['ClusterDetail'];
type ClusterSummary = components['schemas']['ClusterSummary'];
type ClusterFeatures = components['schemas']['ClusterFeaturesView'];

/** The key the clusters list is kept under, which the header's switcher keeps fresh. */
const CLUSTER_LIST_KEY = ['clusters'] as const;

/**
 * One cluster as the clusters list has it, read from the list already in the cache and never fetched for itself: what
 * the shell still knows of a cluster whose own read failed (its name, and which features it has).
 */
export function useClusterSummary(clusterId: string | undefined): ClusterSummary | undefined {
  return useQuery({
    queryKey: CLUSTER_LIST_KEY,
    queryFn: () => requestAll<ClusterSummary>('/clusters'),
    enabled: false,
    select: (list: ClusterSummary[]) => list.find((cluster) => cluster.id === clusterId),
  }).data;
}

/** The ledger the list's feature states make: enough to list a cluster's views when its own read failed. */
export function ledgerOfSummary(summary: ClusterSummary): ClusterFeatures {
  return {
    revision: 0,
    stale: true,
    pending: false,
    redacted: true,
    entries: Object.entries(summary.features).map(([id, state]) => ({
      id,
      state,
      label: id,
      group: '',
      access: 'READ' as const,
      reason: '',
      nodes: [],
    })),
  };
}

/**
 * What the cluster says about its broker system: the system itself, the kinds it offers, each with the verbs
 * it supports, and what the cluster can do, feature by feature (ADR-0258). It reads the cluster the clusters feature already keeps fresh, under the same key, so it adds
 * no request of its own. `undefined` until the cluster has loaded, and for no cluster.
 */
export function useClusterKinds(
  clusterId: string | undefined,
): Pick<ClusterDetail, 'system' | 'kinds' | 'features'> | undefined {
  return useClusterKindsQuery(clusterId).data;
}

/**
 * The same read with its status, for a screen that must tell a cluster still loading from one that failed to. A cluster
 * whose kind a plugin adds is no broker, so it is not asked for one, nor is any cluster before it is known whose it is.
 */
export function useClusterKindsQuery(clusterId: string | undefined) {
  const place = useClusterPlace(clusterId);
  return useQuery({
    queryKey: clusterKey(clusterId ?? ''),
    queryFn: () => request<ClusterDetail>(`/clusters/${clusterId}`),
    enabled: Boolean(clusterId) && place === 'broker',
    select: ({ system, kinds, features }) => ({ system, kinds, features }),
  });
}

/** The id of the system the cluster runs (`artemis`), which decides whether a system-only view is offered. */
export function useClusterSystem(clusterId: string | undefined): string | undefined {
  return useClusterKinds(clusterId)?.system?.id;
}
