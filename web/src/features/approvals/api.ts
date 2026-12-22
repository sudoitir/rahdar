import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import type { CursorPage, PagedView } from '../../kernel/api/paging.ts';
import { MAX_PAGE_SIZE } from '../../kernel/api/paging.ts';
import { heldOperationsKey, request, type ApiError } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { BUILT_IN_PROVIDER, heldKeys, useGateStatus } from '../../kernel/approvals/api.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import type { OperationPage, OperationPlan } from '../../kernel/operations/api.ts';
import { useClusters, useEnvironments } from '../clusters/index.ts';

type Schemas = components['schemas'];

export type Policy = Schemas['ApprovalPolicyView'];
export type PendingChange = Schemas['PendingPolicyChangeView'];
/** What a policy says, without who wrote it and when. */
export type Draft = Required<Schemas['ApprovalPolicyRequest']>;
export type Trait = Draft['traits'][number];

/** A change of the policies, as it is previewed and as it is asked for. */
export type PolicyChange =
  | { kind: 'create'; policy: Draft }
  | { kind: 'update'; policyId: string; baseVersion: number; policy: Draft }
  | { kind: 'delete'; policyId: string; baseVersion: number };

/** Reading and changing the policies, for the whole installation. */
export const MANAGE = 'approval:manage';

/** The policies are read again this often: somebody else's change shows up when it is approved. */
const REFRESH_MS = 15_000;

export const keys = {
  all: ['approval-policies'] as const,
  list: ['approval-policies', 'list'] as const,
  versions: (id: string) => ['approval-policies', 'versions', id] as const,
  /** Not under `all`: a dialog must not ask again what a change would do while that change is being made. */
  preview: (change: PolicyChange | null) => ['approval-policy-preview', change] as const,
  openRequests: ['approval-policies', 'open-requests'] as const,
  /** Under the held operations, so a request that is made or decided refreshes it. */
  pending: [...heldOperationsKey, 'policy-changes'] as const,
  types: ['gate', 'operations'] as const,
};

/** Every page of a list read by cursor. */
async function everyPage<T>(path: string): Promise<T[]> {
  const rows: T[] = [];
  let cursor: string | null = null;
  do {
    const params = new URLSearchParams({ size: String(MAX_PAGE_SIZE) });
    if (cursor) params.set('cursor', cursor);
    const page: CursorPage<T> = await request<CursorPage<T>>(`${path}?${params}`);
    rows.push(...page.data);
    cursor = page.data.length > 0 ? page.next : null;
  } while (cursor);
  return rows;
}

/** The policies in force, by name. */
export function usePolicies(enabled = true) {
  return useQuery<Policy[], ApiError>({
    queryKey: keys.list,
    queryFn: () => everyPage<Policy>('/approval-policies'),
    enabled,
    refetchInterval: REFRESH_MS,
  });
}

/** A policy's versions, newest first, a page at a time; also those of one that was deleted. */
export function usePolicyVersions(id: string, enabled = true) {
  return useInfiniteQuery({
    queryKey: keys.versions(id),
    queryFn: ({ pageParam }) => {
      const params = new URLSearchParams({ size: '50' });
      if (pageParam) params.set('cursor', pageParam);
      return request<CursorPage<Policy>>(`/approval-policies/${encodeURIComponent(id)}/versions?${params}`);
    },
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next ?? undefined,
    enabled,
    retry: (count, error) => (error as ApiError).status !== 404 && count < 2,
    refetchInterval: REFRESH_MS,
  });
}

/** The changes of policies that wait for a second person, newest first. */
export function usePendingChanges(enabled = true) {
  return useQuery<PendingChange[], ApiError>({
    queryKey: keys.pending,
    queryFn: () => request<PagedView<PendingChange>>('/approval-policies/pending').then((page) => page.data),
    enabled,
  });
}

/** Every operation type the gate knows here, a plugin's included. */
export function useGatedTypes() {
  return useQuery<string[], ApiError>({
    queryKey: keys.types,
    queryFn: () =>
      request<Schemas['GatedOperationListView']>('/gate/operations').then(({ items }) =>
        items.flatMap((item) => (item.type ? [item.type] : [])),
      ),
    staleTime: 60_000,
  });
}

function inputOf(change: PolicyChange): Record<string, unknown> {
  if (change.kind === 'create') return { policy: change.policy };
  const { policyId, baseVersion } = change;
  return change.kind === 'delete' ? { policyId, baseVersion } : { policyId, baseVersion, policy: change.policy };
}

/**
 * What asking for a change would do now: run, wait for a second person, or be refused and why. It is refused the same
 * way the change itself would be, so this is also how the console knows what is missing before anybody tries.
 */
export function usePolicyPreview(change: PolicyChange | null) {
  return useQuery<OperationPlan, ApiError>({
    queryKey: keys.preview(change),
    queryFn: () =>
      request<OperationPlan>(`/operations/types/approval-policy.${change?.kind}/preview`, {
        method: 'POST',
        body: JSON.stringify({ input: change ? inputOf(change) : {} }),
      }),
    enabled: change !== null,
    retry: false,
    gcTime: 0,
  });
}

function send(change: PolicyChange): Promise<Policy | undefined> {
  if (change.kind === 'create') {
    return request('/approval-policies', { method: 'POST', body: JSON.stringify(change.policy) });
  }
  const path = `/approval-policies/${encodeURIComponent(change.policyId)}`;
  if (change.kind === 'delete') return request(`${path}?baseVersion=${change.baseVersion}`, { method: 'DELETE' });
  return request(path, {
    method: 'PUT',
    body: JSON.stringify({ baseVersion: change.baseVersion, policy: change.policy }),
  });
}

/** Asks for a change. Once there is a policy it is held for a second person, thrown like any held operation. */
export function useChangePolicy() {
  const qc = useQueryClient();
  return useMutation<Policy | undefined, ApiError, PolicyChange>({
    mutationFn: send,
    // Not awaited: what the caller does next must not wait for the lists, or find its dialog gone with the policy.
    onSettled: () => {
      for (const queryKey of [keys.all, heldKeys.all, heldKeys.gate]) void qc.invalidateQueries({ queryKey });
    },
  });
}

/** How many requests are open, which deleting the last policy cancels. */
export function useOpenRequests(enabled: boolean) {
  const { can } = useCan();
  const query = useQuery<{ count: number; more: boolean }, ApiError>({
    queryKey: keys.openRequests,
    queryFn: () =>
      request<OperationPage>(`/operations?scope=ALL&state=HELD&state=APPROVED&size=${MAX_PAGE_SIZE}`).then((page) => ({
        count: page.data.length,
        more: page.hasNext,
      })),
    enabled,
    gcTime: 0,
  });
  // The list leaves out what the reader may not see, so for them the number is a floor.
  const seesAll = can('user:admin') && can('cluster:read');
  return { ...query, atLeast: query.data !== undefined && (query.data.more || !seesAll) };
}

/** Who decides which changes need a second person. */
export function useDecider() {
  const gate = useGateStatus();
  const status = gate.data;
  const plugin =
    status?.armed && status.providerId && status.providerId !== BUILT_IN_PROVIDER ? status.providerId : undefined;
  return { gate, status, plugin };
}

export interface Places {
  environments: { id: string; name: string }[];
  clusters: { id: string; name: string; environmentId?: string | null }[];
  /** What a policy's ids stand for. One that is gone, or that the reader may not see, says so. */
  environmentName: (id: string) => string;
  clusterName: (id: string) => string;
  loading: boolean;
}

/** The environments and clusters a policy can name. */
export function usePlaces(): Places {
  const environments = useEnvironments();
  const clusters = useClusters();
  const named = (list: { id: string; name: string }[] | undefined, id: string, unknown: string) =>
    list?.find((place) => place.id === id)?.name ?? `${unknown} ${id.slice(-6)}`;
  return {
    environments: environments.data ?? [],
    clusters: clusters.data ?? [],
    environmentName: (id) => named(environments.data, id, 'Unknown environment'),
    clusterName: (id) => named(clusters.data, id, 'Unknown cluster'),
    loading: environments.isLoading || clusters.isLoading,
  };
}
