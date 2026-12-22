import { useInfiniteQuery, useQuery } from '@tanstack/react-query';

import { request, type ApiError } from '../api/request.ts';
import type { components } from '../api/schema.d.ts';

type Schemas = components['schemas'];

export type Operation = Schemas['OperationView'];
export type OperationDetail = Schemas['OperationDetailView'];
export type OperationStep = Schemas['OperationStepView'];
export type OperationPage = Schemas['OperationPageView'];
export type OperationState = Operation['state'];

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
export function useOperation(id: string) {
  return useQuery<OperationDetail, ApiError>({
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
