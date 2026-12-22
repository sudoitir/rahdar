import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';
import { ApiError, request } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

export type StoreView = Schemas['StoreView'];
export type StoresResponse = Schemas['StoresResponse'];
export type TableView = Schemas['TableView'];
export type HealthResponse = Schemas['HealthResponse'];
export type PreviewResponse = Schemas['PreviewResponse'];
export type UpdatePolicyRequest = Schemas['UpdatePolicyRequest'];
export type DatabaseView = Schemas['DatabaseView'];
export type Job = Schemas['JobStatusView'];
export type JobRun = Schemas['JobRunView'];
type JobPage = Schemas['PagedViewJobStatusView'];

const STORES_KEY = ['data', 'stores'] as const;
const HEALTH_KEY = ['data', 'health'] as const;

export function useStores(): UseQueryResult<StoresResponse, ApiError> {
  return useQuery({ queryKey: STORES_KEY, queryFn: () => request<StoresResponse>('/data/stores') });
}

export function useStorageHealth(): UseQueryResult<HealthResponse, ApiError> {
  return useQuery({ queryKey: HEALTH_KEY, queryFn: () => request<HealthResponse>('/data/health') });
}

export function useUpdatePolicy() {
  const qc = useQueryClient();
  return useMutation<void, ApiError, { id: string; body: UpdatePolicyRequest }>({
    mutationFn: ({ id, body }) =>
      request(`/data/stores/${encodeURIComponent(id)}`, { method: 'PUT', body: JSON.stringify(body) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: STORES_KEY }),
  });
}

export function usePreview() {
  return useMutation<PreviewResponse, ApiError, { id: string; retention: string }>({
    mutationFn: ({ id, retention }) =>
      request<PreviewResponse>(`/data/stores/${encodeURIComponent(id)}/preview`, {
        method: 'POST',
        body: JSON.stringify({ retention }),
      }),
  });
}

const JOBS_KEY = ['data', 'jobs'] as const;
const REFRESH_MS = 5_000;

/** Every background job's status, as the instance that answers knows it; polled, so a run started here shows its end. */
export function useJobs(): UseQueryResult<Job[], ApiError> {
  return useQuery({
    queryKey: JOBS_KEY,
    queryFn: async () => (await request<JobPage>('/system/jobs?size=500')).data,
    refetchInterval: REFRESH_MS,
  });
}

/** The last runs of one job on any instance, newest first. */
export function useJobRuns(id: string): UseQueryResult<JobRun[], ApiError> {
  return useQuery({
    queryKey: [...JOBS_KEY, id],
    queryFn: async () =>
      (await request<Schemas['JobRunsResponse']>(`/system/jobs/${encodeURIComponent(id)}/runs`)).runs,
    refetchInterval: REFRESH_MS,
  });
}

export function useRunJob() {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (id) => request(`/system/jobs/${encodeURIComponent(id)}/run`, { method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: JOBS_KEY }),
  });
}
