import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { MAX_PAGE_SIZE, type PagedView } from '../../kernel/api/paging.ts';
import { heldOperationsKey, request, type ApiError } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import type { OperationPlan } from '../../kernel/operations/api.ts';

type Schemas = components['schemas'];

export type Hold = Schemas['LegalHoldView'];
export type HoldRecords = Schemas['LegalHoldRecords'];
export type HoldPage = Schemas['LegalHoldPage'];
export type HoldPreview = Schemas['LegalHoldPreviewView'];
export type ReleasePreview = Schemas['ReleasePreviewView'];
export type AuditRetention = Schemas['AuditRetentionView'];
export type PendingRelease = Schemas['PendingReleaseView'];

/** Reading, placing and releasing legal holds, for the whole installation. */
export const HOLD = 'audit:hold';

export const holdPath = (id: string) => `/admin/legal-holds/${encodeURIComponent(id)}`;

const REFRESH_MS = 15_000;

const keys = {
  all: ['legal-holds'] as const,
  active: ['legal-holds', 'active'] as const,
  released: ['legal-holds', 'released'] as const,
  one: (id: string) => ['legal-holds', 'one', id] as const,
  retention: ['legal-holds', 'retention'] as const,
  /** Not under `all`: what a hold covers does not depend on the other holds. */
  covers: (records: HoldRecords | null) => ['legal-hold-covers', records] as const,
  /** Not under `all`: a hold that was just released has none. */
  allFrees: ['legal-hold-frees'] as const,
  frees: (id: string) => ['legal-hold-frees', id] as const,
  plan: (id: string) => ['legal-hold-plan', id] as const,
  /** Under the held operations, so a request that is made or decided refreshes it. */
  pending: [...heldOperationsKey, 'legal-hold-releases'] as const,
};

const page = (active: boolean, cursor: string | undefined, size: number) => {
  const params = new URLSearchParams({ active: String(active), size: String(size) });
  if (cursor) params.set('cursor', cursor);
  return request<HoldPage>(`/legal-holds?${params}`);
};

/** Every active hold, newest first, with how many there may be. There are never many: the server limits them. */
export function useActiveHolds(enabled = true) {
  return useQuery<HoldPage, ApiError>({
    queryKey: keys.active,
    queryFn: async () => {
      let last = await page(true, undefined, MAX_PAGE_SIZE);
      const data = [...last.data];
      while (last.next && last.data.length > 0) {
        last = await page(true, last.next, MAX_PAGE_SIZE);
        data.push(...last.data);
      }
      return { ...last, data };
    },
    enabled,
    refetchInterval: REFRESH_MS,
  });
}

export function useReleasedHolds(enabled = true) {
  return useInfiniteQuery({
    queryKey: keys.released,
    queryFn: ({ pageParam }) => page(false, pageParam, 50),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next ?? undefined,
    enabled,
  });
}

export function useHold(id: string, enabled = true) {
  return useQuery<Hold, ApiError>({
    queryKey: keys.one(id),
    queryFn: () => request(`/legal-holds/${encodeURIComponent(id)}`),
    enabled,
    retry: (count, error) => error.status !== 404 && error.status !== 400 && count < 2,
    refetchInterval: REFRESH_MS,
  });
}

/** How long audit records are kept, and when old ones are deleted next. */
export function useAuditRetention(enabled = true) {
  return useQuery<AuditRetention, ApiError>({
    queryKey: keys.retention,
    queryFn: () => request('/legal-holds/retention'),
    enabled,
  });
}

/** The releases that wait for a second person. */
export function usePendingReleases(enabled = true) {
  return useQuery<PendingRelease[], ApiError>({
    queryKey: keys.pending,
    queryFn: () => request<PagedView<PendingRelease>>('/legal-holds/pending').then(({ data }) => data),
    enabled,
  });
}

/** The server may still be at the count that was given up; it ends within this, nearly always. */
const COUNT_AGAIN_MS = 5_000;

/** How many records a hold would cover now, by month. A refusal because another count runs is tried once more. */
export function useCovers(records: HoldRecords | null) {
  return useQuery<HoldPreview, ApiError>({
    queryKey: keys.covers(records),
    queryFn: ({ signal }) => request('/legal-holds/preview', { method: 'POST', body: JSON.stringify(records), signal }),
    enabled: records !== null,
    retry: (count, error) => error.status === 429 && count < 1,
    retryDelay: COUNT_AGAIN_MS,
    staleTime: 60_000,
  });
}

/**
 * What becomes of the records of a hold when it is released: which are deleted, and which stay. Never from memory: each
 * place that asks counts anew, because other holds and the retention decide it too.
 */
export function useFrees(id: string, enabled = true) {
  return useQuery<ReleasePreview, ApiError>({
    queryKey: keys.frees(id),
    queryFn: () => request(`/legal-holds/${encodeURIComponent(id)}/release-preview`),
    enabled,
    retry: false,
    staleTime: 0,
    gcTime: 0,
    refetchOnWindowFocus: false,
  });
}

/** Whether releasing it now runs at once, waits for a second person or is refused. The reason does not decide that. */
export function useReleasePlan(id: string, enabled: boolean) {
  return useQuery<OperationPlan, ApiError>({
    queryKey: keys.plan(id),
    queryFn: () =>
      request('/operations/types/legal-hold.release/preview', {
        method: 'POST',
        body: JSON.stringify({ input: { holdId: id, reason: 'Preview' } }),
      }),
    enabled,
    retry: false,
    staleTime: 0,
    gcTime: 0,
    refetchOnWindowFocus: false,
  });
}

function useRefresh() {
  const qc = useQueryClient();
  return (released = false) => {
    for (const queryKey of [keys.all, heldOperationsKey]) void qc.invalidateQueries({ queryKey });
    // The page of a released hold is still there for a moment, and has nothing left to count.
    void qc.invalidateQueries({ queryKey: keys.allFrees, refetchType: released ? 'none' : 'active' });
  };
}

export function usePlaceHold() {
  const refresh = useRefresh();
  return useMutation<Schemas['PlacedLegalHoldView'], ApiError, Schemas['LegalHoldRequest']>({
    mutationFn: (body) => request('/legal-holds', { method: 'POST', body: JSON.stringify(body) }),
    onSettled: () => refresh(),
  });
}

/** Releases a hold, or asks for it: a held release is thrown like any held operation. */
export function useReleaseHold(id: string) {
  const refresh = useRefresh();
  return useMutation<Hold, ApiError, string>({
    mutationFn: (reason) =>
      request(`/legal-holds/${encodeURIComponent(id)}/release`, { method: 'POST', body: JSON.stringify({ reason }) }),
    onSettled: (released) => refresh(released !== undefined),
  });
}
