import { useInfiniteQuery, useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';

import { type CursorPage, MAX_PAGE_SIZE } from '../../kernel/api/paging.ts';
import { ApiError, clusterKey, request } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

const base = (clusterId: string) => `/clusters/${clusterId}/kafka`;
const seg = encodeURIComponent;

/** How many rows a list adds each time more are asked for. */
const PAGE_SIZE = '100';

export const keys = {
  all: (c: string) => clusterKey(c, 'kafka'),
  groups: (c: string, filter: GroupFilter) => clusterKey(c, 'kafka', 'groups', filter),
  group: (c: string, g: string) => clusterKey(c, 'kafka', 'group', g),
  config: (c: string, t: string) => clusterKey(c, 'kafka', 'config', t),
  brokerConfig: (c: string, b: string) => clusterKey(c, 'kafka', 'broker-config', b),
  acls: (c: string, f: AclFilter) => clusterKey(c, 'kafka', 'acls', f),
  transactions: (c: string) => clusterKey(c, 'kafka', 'transactions'),
};

// ── Groups ───────────────────────────────────────────────────────────────────

export interface GroupFilter {
  type?: string;
  state?: string;
  q?: string;
}

export type GroupSummary = Schemas['GroupRow'];
export type GroupPartition = Schemas['PartitionLag'];
export type GroupTopic = Schemas['GroupTopic'];
export type GroupMember = Schemas['GroupMember'];
export type GroupDetail = Schemas['GroupDetail'];

/** The groups of the cluster a page at a time by opaque cursor; `fetchNextPage` reads the next. */
export function useGroups(clusterId: string, filter: GroupFilter) {
  return useInfiniteQuery({
    queryKey: keys.groups(clusterId, filter),
    queryFn: ({ pageParam }) => {
      const sp = new URLSearchParams({ size: PAGE_SIZE });
      if (filter.type) sp.set('type', filter.type);
      if (filter.state) sp.set('state', filter.state);
      if (filter.q) sp.set('q', filter.q);
      if (pageParam) sp.set('cursor', pageParam);
      return request<CursorPage<GroupSummary>>(`${base(clusterId)}/groups?${sp}`);
    },
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next ?? undefined,
    refetchInterval: 15_000,
  });
}

export function useGroup(clusterId: string, group: string, everyMs = 15_000): UseQueryResult<GroupDetail, ApiError> {
  return useQuery({
    queryKey: keys.group(clusterId, group),
    queryFn: () => request<GroupDetail>(`${base(clusterId)}/groups/${seg(group)}`),
    refetchInterval: everyMs,
  });
}

export type ResetRequest = Omit<Schemas['OffsetRequest'], 'etag'>;
export type ResetTarget = ResetRequest['to'];
export type ResetPartition = Schemas['OffsetRow'];
export type ResetOutcome = Schemas['OffsetResult'];
export type ResetPreview = Schemas['OffsetPreview'];

/** How often a reset that members block is asked for again, so the page sees them leave. */
const BLOCKED_EVERY_MS = 5_000;

/**
 * What a reset would move now, or nothing while `body` is null. Once it can be confirmed it is not read again by
 * itself: numbers that changed under a hold would confirm what the operator never saw. A change the read missed is
 * refused as stale.
 */
export function useOffsetPlan(
  clusterId: string,
  group: string,
  body: ResetRequest | null,
): UseQueryResult<ResetPreview, ApiError> {
  return useQuery({
    queryKey: [...keys.group(clusterId, group), 'plan', body],
    queryFn: () =>
      request<ResetPreview>(`${base(clusterId)}/groups/${seg(group)}/offsets:preview`, {
        method: 'POST',
        body: JSON.stringify(body),
      }),
    enabled: body !== null,
    gcTime: 0,
    retry: false,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    refetchInterval: (query) => (query.state.data?.blocked ? BLOCKED_EVERY_MS : false),
  });
}

export function useResetOffsets(clusterId: string, group: string) {
  const qc = useQueryClient();
  return useMutation<Schemas['OffsetResult'], ApiError, ResetRequest & { etag: string }>({
    mutationFn: (body) =>
      request(`${base(clusterId)}/groups/${seg(group)}/offsets:reset`, { method: 'POST', body: JSON.stringify(body) }),
    // Not what a reset would move: nobody asks for that again once it ran.
    onSuccess: () =>
      qc.invalidateQueries({
        queryKey: keys.all(clusterId),
        predicate: (query) => !query.queryKey.includes('plan'),
      }),
  });
}

// ── Topic configuration ──────────────────────────────────────────────────────

export type ConfigEntry = Schemas['ConfigEntry'];
export type TopicConfig = Schemas['TopicConfig'];
export type ConfigChange = Omit<Schemas['ConfigChangeRequest'], 'etag'>;
export type ConfigPreview = Schemas['ConfigPreview'];

export function useTopicConfig(clusterId: string, topic: string): UseQueryResult<TopicConfig, ApiError> {
  return useQuery({
    queryKey: keys.config(clusterId, topic),
    queryFn: () => request<TopicConfig>(`${base(clusterId)}/topics/${seg(topic)}/config`),
  });
}

export function usePreviewTopicConfig(clusterId: string, topic: string) {
  return useMutation<ConfigPreview, ApiError, ConfigChange>({
    mutationFn: (body) =>
      request(`${base(clusterId)}/topics/${seg(topic)}/config:preview`, { method: 'POST', body: JSON.stringify(body) }),
  });
}

export function useApplyTopicConfig(clusterId: string, topic: string) {
  const qc = useQueryClient();
  return useMutation<ConfigPreview, ApiError, ConfigChange & { etag: string }>({
    mutationFn: (body) =>
      request(`${base(clusterId)}/topics/${seg(topic)}/config:apply`, { method: 'POST', body: JSON.stringify(body) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.config(clusterId, topic) }),
  });
}

// ── Broker configuration ─────────────────────────────────────────────────────

export type BrokerConfig = Schemas['BrokerConfig'];
export type BrokerConfigEntry = Schemas['BrokerConfigEntry'];

/** A broker's settings by its number, or `default` for the cluster-wide default. */
export function useBrokerConfig(clusterId: string, broker: string): UseQueryResult<BrokerConfig, ApiError> {
  return useQuery({
    queryKey: keys.brokerConfig(clusterId, broker),
    queryFn: () => request<BrokerConfig>(`${base(clusterId)}/brokers/${seg(broker)}/config`),
  });
}

export function usePreviewBrokerConfig(clusterId: string, broker: string) {
  return useMutation<ConfigPreview, ApiError, ConfigChange>({
    mutationFn: (body) =>
      request(`${base(clusterId)}/brokers/${seg(broker)}/config:preview`, {
        method: 'POST',
        body: JSON.stringify(body),
      }),
  });
}

export function useApplyBrokerConfig(clusterId: string, broker: string) {
  const qc = useQueryClient();
  return useMutation<ConfigPreview, ApiError, ConfigChange & { etag: string }>({
    mutationFn: (body) =>
      request(`${base(clusterId)}/brokers/${seg(broker)}/config:apply`, {
        method: 'POST',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.brokerConfig(clusterId, broker) }),
  });
}

// ── ACLs ─────────────────────────────────────────────────────────────────────

export type Acl = Schemas['Acl'];
export type AclPreview = Schemas['AclPreview'];
export type AclChange = Omit<Schemas['AclChangeRequest'], 'etag'>;

export interface AclFilter {
  principal?: string;
  resource?: string;
}

export function useAcls(clusterId: string, filter: AclFilter) {
  return useInfiniteQuery({
    queryKey: keys.acls(clusterId, filter),
    queryFn: ({ pageParam }) => {
      const sp = new URLSearchParams({ size: PAGE_SIZE });
      if (filter.principal) sp.set('principal', filter.principal);
      if (filter.resource) sp.set('resource', filter.resource);
      if (pageParam) sp.set('cursor', pageParam);
      return request<CursorPage<Acl>>(`${base(clusterId)}/acls?${sp}`);
    },
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next ?? undefined,
  });
}

export function usePreviewAcls(clusterId: string) {
  return useMutation<AclPreview, ApiError, AclChange>({
    mutationFn: (body) => request(`${base(clusterId)}/acls:preview`, { method: 'POST', body: JSON.stringify(body) }),
  });
}

export type AclResult = Schemas['AclResult'];
export type AclBindingResult = Schemas['AclBindingResult'];

export function useApplyAcls(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<Schemas['AclResult'], ApiError, AclChange & { etag: string }>({
    mutationFn: (body) => request(`${base(clusterId)}/acls:apply`, { method: 'POST', body: JSON.stringify(body) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: [...keys.all(clusterId), 'acls'] }),
  });
}

// ── Transactions ─────────────────────────────────────────────────────────────

export type Transaction = Schemas['TransactionRow'];
export type AbortPreview = Schemas['AbortPreview'];

export function useTransactions(clusterId: string): UseQueryResult<CursorPage<Transaction>, ApiError> {
  return useQuery({
    queryKey: keys.transactions(clusterId),
    queryFn: () => request<CursorPage<Transaction>>(`${base(clusterId)}/transactions?size=${MAX_PAGE_SIZE}`),
    refetchInterval: 15_000,
  });
}

export function usePreviewAbort(clusterId: string, id: string) {
  return useMutation<AbortPreview, ApiError, void>({
    mutationFn: () => request(`${base(clusterId)}/transactions/${seg(id)}:abort-preview`, { method: 'POST' }),
  });
}

export function useAbortTransaction(clusterId: string, id: string) {
  const qc = useQueryClient();
  return useMutation<Schemas['AbortResult'], ApiError, { etag: string }>({
    mutationFn: (body) =>
      request(`${base(clusterId)}/transactions/${seg(id)}:abort`, { method: 'POST', body: JSON.stringify(body) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.transactions(clusterId) }),
  });
}

// ── Hanging transactions ─────────────────────────────────────────────────────

export type HangingTransaction = Schemas['HangingTransaction'];
export type HangingPage = CursorPage<HangingTransaction>;
export type HangingAbortPreview = Schemas['HangingAbortPreview'];
export type HangingTarget = Pick<HangingTransaction, 'topic' | 'partition' | 'producerId'>;

/**
 * Looks for the transactions the coordinator does not know: it reads every partition in scope, so it is a button
 * and never a query that runs on mount. Whole cluster, or one topic; `cursor` reads the page after one.
 */
export function useFindHanging(clusterId: string) {
  return useMutation<HangingPage, ApiError, { topic?: string; cursor?: string }>({
    mutationFn: ({ topic, cursor }) => {
      const sp = new URLSearchParams({ size: PAGE_SIZE });
      if (topic) sp.set('topic', topic);
      if (cursor) sp.set('cursor', cursor);
      return request(`${base(clusterId)}/hanging-transactions:find?${sp}`, { method: 'POST' });
    },
  });
}

export function usePreviewHangingAbort(clusterId: string) {
  return useMutation<HangingAbortPreview, ApiError, HangingTarget>({
    mutationFn: (target) =>
      request(`${base(clusterId)}/hanging-transactions:abort-preview`, {
        method: 'POST',
        body: JSON.stringify(target),
      }),
  });
}

export function useAbortHanging(clusterId: string) {
  return useMutation<Schemas['HangingAbortResult'], ApiError, HangingTarget & { etag: string }>({
    mutationFn: (body) =>
      request(`${base(clusterId)}/hanging-transactions:abort`, { method: 'POST', body: JSON.stringify(body) }),
  });
}

// ── Topic and group lifecycle ────────────────────────────────────────────────

export const TOPIC_SETTINGS = [
  'cleanup.policy',
  'retention.ms',
  'retention.bytes',
  'max.message.bytes',
  'min.insync.replicas',
] as const;

export interface TopicPreview {
  name: string;
  etag: string;
  fingerprint: string;
  note: string;
  groups: string[];
  estimate: number | null;
  accuracy: string;
  partitions: number | null;
  replicationFactor: number | null;
  currentPartitions: number | null;
  cap: number;
  overCap: boolean;
  /** Why `groups` may leave some out. Absent when the account sees every group. */
  gaps?: Schemas['ListGap'][];
}

export interface ClusterOutcome {
  scope: string;
  status: string;
}

export interface TopicCreateBody {
  name: string;
  partitions: number;
  replicationFactor: number;
  settings: Record<string, string>;
  etag?: string;
}

export function usePreviewCreateTopic(clusterId: string) {
  return useMutation<TopicPreview, ApiError, TopicCreateBody>({
    mutationFn: (body) =>
      request(`${base(clusterId)}/topics:create-preview`, { method: 'POST', body: JSON.stringify(body) }),
  });
}

export function useCreateTopic(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<ClusterOutcome, ApiError, TopicCreateBody>({
    mutationFn: (body) => request(`${base(clusterId)}/topics:create`, { method: 'POST', body: JSON.stringify(body) }),
    // The topic list is the cluster's destinations, not a kafka key. Leave it cached and the new topic
    // stays missing until the next poll.
    onSuccess: () => void qc.invalidateQueries({ queryKey: clusterKey(clusterId) }),
  });
}

export function usePreviewDeleteTopic(clusterId: string) {
  return useMutation<TopicPreview, ApiError, string>({
    mutationFn: (topic) => request(`${base(clusterId)}/topics/${seg(topic)}:delete-preview`, { method: 'POST' }),
  });
}

export function useDeleteTopic(clusterId: string) {
  return useMutation<ClusterOutcome, ApiError, { topic: string; etag: string; fingerprint: string; override: boolean }>(
    {
      mutationFn: ({ topic, ...body }) =>
        request(`${base(clusterId)}/topics/${seg(topic)}:delete`, { method: 'POST', body: JSON.stringify(body) }),
    },
  );
}

export function usePreviewIncreasePartitions(clusterId: string) {
  return useMutation<TopicPreview, ApiError, { topic: string; partitions: number }>({
    mutationFn: ({ topic, partitions }) =>
      request(`${base(clusterId)}/topics/${seg(topic)}:partitions-preview`, {
        method: 'POST',
        body: JSON.stringify({ partitions }),
      }),
  });
}

export function useIncreasePartitions(clusterId: string) {
  return useMutation<ClusterOutcome, ApiError, { topic: string; partitions: number; etag: string }>({
    mutationFn: ({ topic, ...body }) =>
      request(`${base(clusterId)}/topics/${seg(topic)}:partitions`, { method: 'POST', body: JSON.stringify(body) }),
  });
}

export function usePreviewDeleteGroup(clusterId: string) {
  return useMutation<TopicPreview, ApiError, string>({
    mutationFn: (group) => request(`${base(clusterId)}/groups/${seg(group)}:delete-preview`, { method: 'POST' }),
  });
}

export function useDeleteGroup(clusterId: string) {
  return useMutation<ClusterOutcome, ApiError, { group: string; etag: string }>({
    mutationFn: ({ group, etag }) =>
      request(`${base(clusterId)}/groups/${seg(group)}:delete`, { method: 'POST', body: JSON.stringify({ etag }) }),
  });
}
