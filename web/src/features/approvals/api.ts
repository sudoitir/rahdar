import {
  keepPreviousData,
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
  type UseQueryResult,
} from '@tanstack/react-query';
import { useDebouncedValue } from '@mantine/hooks';

import type { CursorPage, PagedView } from '../../kernel/api/paging.ts';
import { MAX_PAGE_SIZE } from '../../kernel/api/paging.ts';
import { heldOperationsKey, request, type ApiError } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import {
  BUILT_IN_PROVIDER,
  heldKeys,
  useGateStatus,
  useHeldList,
  type HeldOperationSummary,
} from '../../kernel/approvals/api.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import type { OperationPlan } from '../../kernel/operations/api.ts';
import { useEstateClusters } from '../../kernel/clusters/estateClusters.ts';
import { useEnvironments } from '../clusters/index.ts';

type Schemas = components['schemas'];

export type Policy = Schemas['ApprovalPolicyView'];
export type PendingChange = Schemas['PendingPolicyChangeView'];
/** What a policy says, without who wrote it and when. */
export type Draft = Required<Schemas['ApprovalPolicyRequest']>;
export type Trait = Draft['traits'][number];

/** What approvals did lately, and who can approve. */
export type Activity = Schemas['ApprovalActivityView'];
export type Trials = Schemas['PolicyTrialsView'];
/** What of a policy says which changes it holds. */
export type Rule = Pick<Draft, 'types' | 'traits' | 'environmentIds' | 'clusterIds' | 'minCount'>;

/** A change of the policies, as it is previewed and as it is asked for. */
export type PolicyChange =
  | { kind: 'create'; policy: Draft }
  | { kind: 'update'; policyId: string; baseVersion: number; policy: Draft }
  | { kind: 'delete'; policyId: string; baseVersion: number };

/** Policies as a file, and what importing one does or would do. */
export type PolicyFile = Schemas['ApprovalPolicyFile'];
export type ImportResult = Schemas['ApprovalPolicyImportView'];

/** Reading and changing the policies, for the whole installation. */
export const MANAGE = 'approval:manage';

/** The policies are read again this often: somebody else's change shows up when it is approved. */
const REFRESH_MS = 15_000;
/** What happened in 30 days hardly moves in a minute; a decision made here refreshes it at once. */
const ACTIVITY_MS = 60_000;
/** The most rows that say who can approve each. */
const LISTED = 25;

export const keys = {
  all: ['approval-policies'] as const,
  list: ['approval-policies', 'list'] as const,
  versions: (id: string) => ['approval-policies', 'versions', id] as const,
  /** Not under `all`: a dialog must not ask again what a change would do while that change is being made. */
  preview: (change: PolicyChange | null) => ['approval-policy-preview', change] as const,
  /** Under the held operations, so a request that is made or decided refreshes it. */
  pending: [...heldOperationsKey, 'policy-changes'] as const,
  activity: [...heldOperationsKey, 'activity'] as const,
  trials: (rules: string) => ['approval-policy-trials', rules] as const,
  types: ['gate', 'operations'] as const,
  handOver: ['approval-hand-over'] as const,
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

/** What approvals did in the last 30 days, how many requests wait now and who can approve them. */
export function useActivity(enabled = true) {
  return useQuery<Activity, ApiError>({
    queryKey: keys.activity,
    queryFn: () => request<Activity>('/approval-policies/activity'),
    enabled,
    refetchInterval: ACTIVITY_MS,
  });
}

/**
 * What each rule would have held of the latest changes, once nothing was typed for a moment. Until the next answer the
 * last one stays, so the page asking has to keep the number and the order of its rules.
 */
export function useTrials(rules: readonly Rule[]) {
  const asked = JSON.stringify(
    rules.map(({ types, traits, environmentIds, clusterIds, minCount }) => ({
      types,
      traits,
      environmentIds,
      clusterIds,
      minCount: Number.isFinite(minCount) && minCount > 0 ? Math.trunc(minCount) : 0,
    })),
  );
  const [settled] = useDebouncedValue(asked, 300);
  return useQuery<Trials, ApiError>({
    queryKey: keys.trials(settled),
    queryFn: () => request<Trials>('/approval-policies/trial', { method: 'POST', body: `{"policies":${settled}}` }),
    placeholderData: keepPreviousData,
    staleTime: ACTIVITY_MS,
  });
}

/** What a page needs of reads that belong together: whether all of it is there, and the way to ask again. */
interface Reading {
  loading: boolean;
  /** Why some of it is not there; none once it was read, also when a later refresh fails. */
  error?: unknown;
  retry: () => void;
}

function readingOf(
  queries: readonly (Pick<UseQueryResult, 'data' | 'error' | 'isLoading'> & { refetch: () => unknown })[],
): Reading {
  const failed = queries.filter(({ data, error }) => data === undefined && error);
  return {
    loading: queries.some(({ isLoading }) => isLoading),
    error: failed[0]?.error ?? undefined,
    retry: () => failed.forEach((query) => void query.refetch()),
  };
}

/** What waits, as far as the reader may see it: what they can decide and what they asked for, the next to expire first. */
export function useWaiting(): Reading & { rows: HeldOperationSummary[] } {
  const lists = [useHeldList('DECIDABLE', LISTED, true), useHeldList('MINE', LISTED, true)];
  const rows = lists.flatMap((list) => list.data?.pages.flatMap((page) => page.items) ?? []);
  const open = new Map(rows.filter(({ state }) => state === 'HELD').map((row) => [row.id, row]));
  return {
    ...readingOf(lists),
    rows: [...open.values()].sort((a, b) => Date.parse(a.expiresAt) - Date.parse(b.expiresAt)),
  };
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
  const refresh = useRefreshPolicies();
  return useMutation<Policy | undefined, ApiError, PolicyChange>({
    mutationFn: send,
    // Not awaited: what the caller does next must not wait for the lists, or find its dialog gone with the policy.
    onSettled: refresh,
  });
}

/** Who decides which changes need a second person. */
export function useDecider() {
  const gate = useGateStatus();
  const status = gate.data;
  const plugin =
    status?.armed && status.providerId && status.providerId !== BUILT_IN_PROVIDER ? status.providerId : undefined;
  return { gate, status, plugin };
}

export type HandOver = Schemas['PluginApprovalsView'] & { handedOverAt: string };

/**
 * What waits to take over from the plugin that decides, once it is stopped. Asked only for somebody who may read
 * plugins; anybody else is told nothing about it.
 */
export function useHandOver(plugin: string | undefined): HandOver | undefined {
  const { can } = useCan();
  const removal = useQuery<Schemas['PluginRemovalView'], ApiError>({
    queryKey: [...keys.handOver, plugin],
    queryFn: () => request(`/admin/plugins/${encodeURIComponent(plugin!)}/removal`),
    enabled: plugin !== undefined && can('user:admin'),
    refetchInterval: REFRESH_MS,
  });
  const approvals = removal.data?.approvals;
  return approvals?.handedOverAt ? (approvals as HandOver) : undefined;
}

/** Every policy with its history, as a file. */
export const useExportPolicies = () =>
  useMutation<PolicyFile, ApiError>({ mutationFn: () => request('/approval-policies/export') });

export interface Import {
  file: PolicyFile;
  leaveOutInvalid: boolean;
}

const importing = ({ file, leaveOutInvalid }: Import, dryRun: boolean) =>
  request<ImportResult>(`/approval-policies/import${dryRun ? '?dryRun=true' : ''}`, {
    method: 'POST',
    body: JSON.stringify({ file, leaveOutInvalid }),
  });

/** What importing the file would do to each policy, role and channel. It is asked again when who decides changes. */
export function useImportPreview(file: PolicyFile | undefined, plugin: string | undefined) {
  return useQuery<ImportResult, ApiError>({
    queryKey: ['approval-policy-import', file, plugin ?? null],
    queryFn: () => importing({ file: file!, leaveOutInvalid: false }, true),
    enabled: file !== undefined,
    retry: false,
    gcTime: 0,
  });
}

function useRefreshPolicies() {
  const qc = useQueryClient();
  return () => {
    for (const queryKey of [keys.all, keys.handOver, heldKeys.all, heldKeys.gate]) {
      void qc.invalidateQueries({ queryKey });
    }
  };
}

/** Imports the file. Without a plugin that decides it is held for a second person, like any change of the policies. */
export function useImportPolicies() {
  const refresh = useRefreshPolicies();
  return useMutation<ImportResult, ApiError, Import>({
    mutationFn: (asked) => importing(asked, false),
    onSettled: refresh,
  });
}

/** Forgets what waits to take over from the plugin, and takes back what roles got for it. */
export function useWithdraw() {
  const refresh = useRefreshPolicies();
  return useMutation<void, ApiError>({
    mutationFn: () => request('/approval-policies/hand-over', { method: 'DELETE' }),
    onSettled: refresh,
  });
}

export interface Places extends Partial<Reading> {
  environments: { id: string; name: string }[];
  clusters: { id: string; name: string; environmentId?: string | null }[];
  /** What a policy's ids stand for. One that is gone, or that the reader may not see, says so. */
  environmentName: (id: string) => string;
  clusterName: (id: string) => string;
  loading: boolean;
  /** The reader lacks the permission to read environments. */
  forbidden?: boolean;
}

/** The environments and clusters a policy can name. */
export function usePlaces(): Places {
  const { can, loading } = useCan();
  const environments = useEnvironments();
  const clusters = useEstateClusters();
  const reading = readingOf([environments, clusters]);
  const named = (list: { id: string; name: string }[] | undefined, id: string, unknown: string) =>
    list?.find((place) => place.id === id)?.name ?? `${unknown} ${id.slice(-6)}`;
  return {
    environments: environments.data ?? [],
    clusters: clusters.data ?? [],
    environmentName: (id) => named(environments.data, id, 'Unknown environment'),
    clusterName: (id) => named(clusters.data, id, 'Unknown cluster'),
    ...reading,
    loading: loading || reading.loading,
    forbidden: !loading && !can('environment:read'),
  };
}
