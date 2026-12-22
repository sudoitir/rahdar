import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { request, type ApiError } from '../api/request.ts';
import type { components } from '../api/schema.d.ts';

type Schemas = components['schemas'];

export type Operation = Schemas['OperationView'];
export type OperationDetail = Schemas['OperationDetailView'];
export type OperationStep = Schemas['OperationStepView'];
export type OperationPage = Schemas['OperationPageView'];
export type OperationState = Operation['state'];
export type OperationPlan = Schemas['OperationPlanView'];
export type OperationWayBack = NonNullable<OperationDetail['wayBack']>;

/** An operation asked for by its type: what it is, and what it takes. */
export interface OperationRequest {
  type: string;
  input: Record<string, unknown>;
}

/** Whose operations a list shows: the caller's own, or also everyone's they may read. */
export type OperationScope = 'MINE' | 'ALL';

/** What a list is narrowed to, as the URL names it. */
export type OperationShow = 'wrong' | 'running' | 'held';

const STATES: Readonly<Record<OperationShow, readonly OperationState[]>> = {
  wrong: ['PARTIAL', 'FAILED', 'REFUSED', 'OUTCOME_UNKNOWN'],
  running: ['RUNNING'],
  held: ['HELD', 'APPROVED'],
};

export const operationKeys = {
  all: ['operations'] as const,
  list: (scope: OperationScope, show?: OperationShow) => ['operations', 'list', scope, show ?? null] as const,
  detail: (id: string) => ['operations', 'detail', id] as const,
};

/** Whether nothing more will happen to it. */
export const isOver = (state: OperationState) => !(state === 'HELD' || state === 'APPROVED' || state === 'RUNNING');

/** The operations, newest first, a page at a time. */
export function useOperations(scope: OperationScope, show?: OperationShow) {
  return useInfiniteQuery({
    queryKey: operationKeys.list(scope, show),
    queryFn: ({ pageParam }) => {
      const params = new URLSearchParams({ scope, size: '50' });
      if (show) for (const state of STATES[show]) params.append('state', state);
      if (pageParam) params.set('cursor', pageParam);
      return request<OperationPage>(`/operations?${params}`);
    },
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next ?? undefined,
    refetchInterval: 10_000,
  });
}

/** One operation, followed closely while it runs. One the caller may not read answers 404, like one that never was. */
export function useOperation(id: string, enabled = true) {
  return useQuery<OperationDetail, ApiError>({
    enabled,
    queryKey: operationKeys.detail(id),
    queryFn: () => request<OperationDetail>(`/operations/${encodeURIComponent(id)}`),
    retry: (count, error) => error.status !== 404 && error.status !== 403 && count < 2,
    refetchInterval: ({ state }) => {
      const now = state.data?.operation.state;
      if (now === undefined || isOver(now)) return false;
      return now === 'RUNNING' ? 2_000 : 10_000;
    },
  });
}

const byType = (type: string, step: 'preview' | 'run') => `/operations/types/${encodeURIComponent(type)}/${step}`;

/** What an operation would do now, without doing it. Read again whenever it is asked, never from the cache. */
export function usePreviewOperation() {
  return useMutation<OperationPlan, ApiError, OperationRequest>({
    mutationFn: ({ type, input }) =>
      request(byType(type, 'preview'), { method: 'POST', body: JSON.stringify({ input }) }),
  });
}

/** Runs what a preview showed; it is refused when that no longer holds. Whatever it changed is read again. */
export function useRunOperation() {
  const qc = useQueryClient();
  return useMutation<OperationDetail, ApiError, OperationRequest & { etag: string }>({
    mutationFn: ({ type, input, etag }) =>
      request(byType(type, 'run'), { method: 'POST', body: JSON.stringify({ input, etag }) }),
    onSuccess: (done) => qc.setQueryData(operationKeys.detail(done.operation.id), done),
    onSettled: () => qc.invalidateQueries({ refetchType: 'active' }),
  });
}
