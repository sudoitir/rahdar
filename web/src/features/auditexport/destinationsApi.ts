import { useMutation, useMutationState, useQuery, useQueryClient } from '@tanstack/react-query';

import { useGateStatus } from '../../kernel/approvals/api.ts';
import { heldOperationsKey, request, type ApiError } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import type { PagedView } from '../../kernel/api/paging.ts';
import type { Operation, OperationPage } from '../../kernel/operations/api.ts';

type Schemas = components['schemas'];

export type Destination = Schemas['AuditDestinationView'];
export type Kind = Destination['kind'];
export type DestinationRequest = Schemas['AuditDestinationRequest'];
export type ResendPreview = Schemas['AuditDestinationResendView'];
export type TestResult = Schemas['AuditDestinationTestView'];

/** Connecting the tools that receive the audit trail. */
export const FORWARD = 'audit:forward';

/** As many as an installation may have. */
export const MOST = 20;

export const destinationPath = (id: string) => `/admin/audit-destinations/${encodeURIComponent(id)}`;

const REFRESH_MS = 10_000;
/** What the types of the operations on destinations begin with. */
const TYPES = 'audit-destination.';

const keys = {
  all: ['audit-destinations'] as const,
  one: (id: string) => ['audit-destinations', id] as const,
  resend: (id: string, from?: string) => ['audit-destination-resend', id, from] as const,
  test: ['audit-destination-test'] as const,
  /** Under the held operations, so a request that is made or decided refreshes it. */
  pending: [...heldOperationsKey, 'audit-destinations'] as const,
};

export function useDestinations(enabled = true) {
  return useQuery<Destination[], ApiError>({
    queryKey: keys.all,
    queryFn: () => request<PagedView<Destination>>('/audit-destinations?size=100').then(({ data }) => data),
    enabled,
    refetchInterval: REFRESH_MS,
  });
}

export function useDestination(id: string, enabled = true) {
  return useQuery<Destination, ApiError>({
    queryKey: keys.one(id),
    queryFn: () => request(`/audit-destinations/${encodeURIComponent(id)}`),
    enabled,
    retry: (count, error) => error.status !== 404 && error.status !== 400 && count < 2,
    refetchInterval: REFRESH_MS,
  });
}

/** The changes of destinations that wait for a second person, of those this user may read. */
export function usePendingChanges(enabled = true) {
  return useQuery<Operation[], ApiError>({
    queryKey: keys.pending,
    queryFn: async () =>
      (await request<OperationPage>('/operations?state=HELD&scope=ALL&size=500')).data.filter(({ type }) =>
        type.startsWith(TYPES),
      ),
    enabled,
  });
}

function useChange<T, V>(send: (value: V) => Promise<T>) {
  const qc = useQueryClient();
  return useMutation<T, ApiError, V>({
    mutationFn: send,
    // Adding one turns the chain on.
    onSettled: () =>
      Promise.all([keys.all, ['audit-chain'], heldOperationsKey].map((queryKey) => qc.invalidateQueries({ queryKey }))),
  });
}

export const useAddDestination = () =>
  useChange<Destination, DestinationRequest>((body) =>
    request('/audit-destinations', { method: 'POST', body: JSON.stringify(body) }),
  );

export const useChangeDestination = (id: string) =>
  useChange<Destination, DestinationRequest>((body) =>
    request(`/audit-destinations/${encodeURIComponent(id)}`, { method: 'PUT', body: JSON.stringify(body) }),
  );

export const useDeleteDestination = (id: string) =>
  useChange<void, void>(() => request(`/audit-destinations/${encodeURIComponent(id)}`, { method: 'DELETE' }));

export const useSkipEntry = (id: string) =>
  useChange<Destination, number>((entry) =>
    request(`/audit-destinations/${encodeURIComponent(id)}/skip`, { method: 'POST', body: JSON.stringify({ entry }) }),
  );

/** What sending again from this time on would send. Read afresh for each question, because more arrives meanwhile. */
export function useResendPreview(id: string, from: string | undefined) {
  return useQuery<ResendPreview, ApiError>({
    queryKey: keys.resend(id, from),
    queryFn: () => request(`/audit-destinations/${encodeURIComponent(id)}/resend?from=${encodeURIComponent(from!)}`),
    enabled: from !== undefined,
    retry: (count, error) => error.status >= 500 && count < 2,
    staleTime: 0,
    gcTime: 0,
  });
}

export const useResend = (id: string) =>
  useChange<Destination, string>((from) =>
    request(`/audit-destinations/${encodeURIComponent(id)}/resend`, { method: 'POST', body: JSON.stringify({ from }) }),
  );

/** Sends one test record. How it went is kept for a while, so the page that opens next can show it. */
export function useSendTest() {
  const qc = useQueryClient();
  return useMutation<TestResult, ApiError, string>({
    mutationKey: keys.test,
    // It is refused when the destination was changed at that moment, so what is shown is old.
    onError: () => qc.invalidateQueries({ queryKey: keys.all }),
    mutationFn: (id) => request(`/audit-destinations/${encodeURIComponent(id)}/test`, { method: 'POST' }),
  });
}

/** The newest test of this destination, wherever in the console it was started. */
export function useLastTest(id: string) {
  return useMutationState({
    filters: { mutationKey: keys.test },
    select: ({ state }) => ({
      of: state.variables as string | undefined,
      at: state.submittedAt,
      pending: state.status === 'pending',
      result: state.data as TestResult | undefined,
      error: state.error as ApiError | null,
    }),
  })
    .filter(({ of }) => of === id)
    .at(-1);
}

/** Whether a change of a destination waits for a second person now: it does under any approval policy. */
export function useNeedsSecond(): boolean {
  const gate = useGateStatus();
  return Boolean(gate.data?.enforcing && !gate.data.breakGlass);
}
