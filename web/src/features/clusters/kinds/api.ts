import {
  queryOptions,
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
  type UseQueryResult,
} from '@tanstack/react-query';

import type { PagedView } from '../../../kernel/api/paging.ts';
import { request, type ApiError } from '../../../kernel/api/request.ts';
import type { components } from '../../../kernel/api/schema.d.ts';
import { pluginClustersKey, type PluginClusterSummary } from '../../../kernel/clusters/pluginClusters.ts';

type Schemas = components['schemas'];

export type { PluginClusterSummary };
export type PluginClusterDetail = Schemas['PluginClusterDetail'];
export type PluginClusterCheck = Schemas['PluginClusterCheck'];
export type PluginClusterKind = Schemas['PluginClusterKindView'];
export type PluginClusterField = Schemas['PluginClusterFieldView'];
export type PluginClusterRegistration = Schemas['PluginClusterRegistration'];
export type PluginClusterEdit = Schemas['PluginClusterEdit'];
export type PluginClusterRemoval = Schemas['PluginClusterRemoval'];

const BASE = '/plugin-clusters';
const detailKey = (id: string) => [...pluginClustersKey, id] as const;

/** The kinds of cluster that the running plugins add, for the registration page. */
export function useClusterKindList(): UseQueryResult<PluginClusterKind[], ApiError> {
  return useQuery({
    queryKey: [...pluginClustersKey, 'kinds'],
    queryFn: () => request<PagedView<PluginClusterKind>>(`${BASE}/kinds`).then((page) => page.data),
  });
}

export const pluginClusterOptions = (id: string) =>
  queryOptions<PluginClusterDetail, ApiError>({
    queryKey: detailKey(id),
    queryFn: () => request<PluginClusterDetail>(`${BASE}/${id}`),
    refetchInterval: 5_000,
  });

export const usePluginCluster = (id: string): UseQueryResult<PluginClusterDetail, ApiError> =>
  useQuery(pluginClusterOptions(id));

/** What the server answered is on screen at once: the lists decide which pages a cluster has, so a new one is in them first. */
function keep(qc: QueryClient, detail: PluginClusterDetail) {
  qc.setQueryData(detailKey(detail.summary.id), detail);
  qc.setQueryData<PluginClusterSummary[]>(pluginClustersKey, (list) => [
    ...(list ?? []).filter((cluster) => cluster.id !== detail.summary.id),
    detail.summary,
  ]);
  void qc.invalidateQueries({ queryKey: pluginClustersKey });
}

/** Tries what was entered against the service. Nothing is saved. */
export function useCheckRegistration() {
  return useMutation<PluginClusterCheck, ApiError, PluginClusterRegistration>({
    mutationFn: (body) => request(`${BASE}?dryRun=true`, { method: 'POST', body: JSON.stringify(body) }),
  });
}

export function useRegisterPluginCluster() {
  const qc = useQueryClient();
  return useMutation<PluginClusterDetail, ApiError, PluginClusterRegistration>({
    mutationFn: (body) => request(BASE, { method: 'POST', body: JSON.stringify(body) }),
    onSuccess: (detail) => keep(qc, detail),
  });
}

export function useCheckEdit(id: string) {
  return useMutation<PluginClusterCheck, ApiError, PluginClusterEdit>({
    mutationFn: (body) => request(`${BASE}/${id}?dryRun=true`, { method: 'PATCH', body: JSON.stringify(body) }),
  });
}

export function useEditPluginCluster(id: string) {
  const qc = useQueryClient();
  return useMutation<PluginClusterDetail, ApiError, PluginClusterEdit>({
    mutationFn: (body) => request(`${BASE}/${id}`, { method: 'PATCH', body: JSON.stringify(body) }),
    onSuccess: (detail) => keep(qc, detail),
  });
}

export function useMovePluginCluster(id: string) {
  const qc = useQueryClient();
  return useMutation<unknown, ApiError, string | null>({
    mutationFn: (environmentId) =>
      request(`${BASE}/${id}/environment`, { method: 'PUT', body: JSON.stringify({ environmentId }) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: pluginClustersKey }),
  });
}

/** Looks at the cluster now instead of at its next turn. */
export function useCheckNow(id: string) {
  const qc = useQueryClient();
  return useMutation<unknown, ApiError, void>({
    mutationFn: () => request(`${BASE}/${id}/check`, { method: 'POST' }),
    onSettled: () => qc.invalidateQueries({ queryKey: pluginClustersKey }),
  });
}

/** What removing the cluster takes with it, counted by the server. */
export function useRemovalPreview(id: string, enabled: boolean): UseQueryResult<PluginClusterRemoval, ApiError> {
  return useQuery({
    queryKey: [...detailKey(id), 'removal'],
    queryFn: () => request<PluginClusterRemoval>(`${BASE}/${id}?dryRun=true`, { method: 'DELETE' }),
    enabled,
    staleTime: 0,
  });
}

export function useRemovePluginCluster(id: string) {
  const qc = useQueryClient();
  return useMutation<void, ApiError, void>({
    mutationFn: () => request(`${BASE}/${id}?dryRun=false`, { method: 'DELETE' }),
    onSuccess: () => {
      qc.setQueryData<PluginClusterSummary[]>(pluginClustersKey, (list) => list?.filter((c) => c.id !== id));
      void qc.invalidateQueries({ queryKey: pluginClustersKey, exact: true });
    },
  });
}
