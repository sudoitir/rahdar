import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';

import { heldOperationsKey, request, type ApiError } from '../../kernel/api/request.ts';
import { requestAll } from '../../kernel/api/paging.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import type { Operation, OperationPage, OperationPlan } from '../../kernel/operations/api.ts';

type Schemas = components['schemas'];

export type Chain = Schemas['AuditChainView'];
export type Check = Schemas['AuditChainVerificationView'];
export type Finding = Schemas['AuditChainFindingView'];
export type Head = Schemas['AuditChainHead'];
export type Entry = Schemas['AuditChainEntryView'];

type HandOver = Schemas['AuditHandOverView'];

interface CheckPage {
  data: Check[];
}

/** Turning the chain on and off, reading how it stands, and checking the trail with it. */
export const CHAIN = 'audit:chain';

/** What a plugin hands over: its chain, destinations and holds. */
export const HANDED_OVER = [CHAIN, 'audit:forward', 'audit:hold'];

const STOP = 'audit-chain.stop';
const REFRESH_MS = 10_000;
/** While a check runs, so that somebody can watch it. */
const WATCH_MS = 3_000;
/** The server keeps this many. */
const KEPT = 100;

const keys = {
  all: ['audit-chain'] as const,
  chain: ['audit-chain', 'state'] as const,
  keepers: ['audit-chain', 'keepers'] as const,
  checks: ['audit-chain', 'checks'] as const,
  /** Not under `all`: an entry never changes its time. */
  time: (entry: number) => ['audit-chain-entry-time', entry] as const,
  plan: ['audit-chain-stop-plan'] as const,
  /** Under the held operations, so a request that is made or decided refreshes it. */
  pending: [...heldOperationsKey, 'audit-chain-stop'] as const,
};

export function useChain(enabled = true) {
  return useQuery<Chain, ApiError>({
    queryKey: keys.chain,
    queryFn: () => request('/audit-chain'),
    enabled,
    refetchInterval: REFRESH_MS,
  });
}

/** The plugins that still keep audit records of their own, and can hand them over. */
export function useKeepers(enabled: boolean) {
  return useQuery<HandOver[], ApiError>({
    queryKey: keys.keepers,
    queryFn: async () => (await requestAll<HandOver>('/audit-hand-overs')).filter(({ doneAt }) => !doneAt),
    enabled,
    refetchInterval: REFRESH_MS,
  });
}

/** Every check that is kept, newest first. */
export function useChecks(enabled = true) {
  return useQuery<Check[], ApiError>({
    queryKey: keys.checks,
    queryFn: () => request<CheckPage>(`/audit-chain/verifications?size=${KEPT}`).then(({ data }) => data),
    enabled,
    refetchInterval: ({ state }) => (state.data?.some(({ status }) => status === 'RUNNING') ? WATCH_MS : REFRESH_MS),
  });
}

/**
 * When the records of these entries were written, by entry. For one that is missing it is the time of the entry before
 * it, which is where the hole is. What is not known is left out.
 */
export function useEntryTimes(entries: readonly number[]): ReadonlyMap<number, number> {
  const asked = [...new Set(entries)];
  const answers = useQueries({
    queries: asked.map((entry) => ({
      queryKey: keys.time(entry),
      queryFn: async () =>
        (await request<{ data: Entry[] }>(`/audit-chain/entries?cursor=${entry + 1}&size=1`)).data[0]?.at ?? null,
      staleTime: Infinity,
    })),
  });
  return new Map(
    asked.flatMap((entry, i) => {
      const at = answers[i].data;
      return at ? [[entry, Date.parse(at)] as const] : [];
    }),
  );
}

/** The request to turn the chain off that waits for a second person, if there is one this user may read. */
export function usePendingStop(enabled = true) {
  return useQuery<Operation | null, ApiError>({
    queryKey: keys.pending,
    queryFn: async () =>
      (await request<OperationPage>(`/operations?type=${STOP}&state=HELD&scope=ALL&size=1`)).data[0] ?? null,
    enabled,
  });
}

/** Whether turning it off now happens at once, waits for a second person or is refused. */
export function useStopPlan(startedAt: string | null | undefined, enabled: boolean) {
  return useQuery<OperationPlan, ApiError>({
    queryKey: keys.plan,
    queryFn: () =>
      request(`/operations/types/${STOP}/preview`, { method: 'POST', body: JSON.stringify({ input: { startedAt } }) }),
    enabled,
    retry: false,
    staleTime: 0,
    gcTime: 0,
    refetchOnWindowFocus: false,
  });
}

function useChange<T, V = void>(send: (value: V) => Promise<T>) {
  const qc = useQueryClient();
  return useMutation<T, ApiError, V>({
    mutationFn: send,
    onSettled: () => Promise.all([keys.all, heldOperationsKey].map((queryKey) => qc.invalidateQueries({ queryKey }))),
  });
}

export const useTurnOn = () => useChange<Chain>(() => request('/audit-chain/start', { method: 'POST' }));

/** Turns it off, or asks for it: a held one is thrown like any held operation. */
export const useTurnOff = () => useChange<Chain>(() => request('/audit-chain/stop', { method: 'POST' }));

export const useStartCheck = () =>
  useChange<Check, readonly Head[]>((heads) =>
    request('/audit-chain/verifications', { method: 'POST', body: JSON.stringify({ heads }) }),
  );

export const useCancelCheck = () =>
  useChange<Check, string>((id) =>
    request(`/audit-chain/verifications/${encodeURIComponent(id)}/cancel`, { method: 'POST' }),
  );
