import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';
import { requestAll } from '../../kernel/api/paging.ts';
import { ApiError, BASE, clusterKey, request } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

export type SqlBoundView = Schemas['BoundView'];
export type SqlCapturePreviewView = Schemas['CapturePreviewView'];
export type SqlIndexSubscriptionRequest = Schemas['IndexSubscriptionRequest'];
export type SqlIndexSubscriptionView = Schemas['IndexSubscriptionView'];
export type SqlNodeOutcomeView = Schemas['SqlNodeOutcomeView'];
export type SqlNoticeView = Schemas['NoticeView'];
export type SqlPlanView = Schemas['QueryPlanView'];
export type SqlResultView = Schemas['ResultView'];
export type SqlRowView = Schemas['RowView'];
export type SqlTailStatusView = Schemas['TailStatusView'];
export type SqlVerifyView = Schemas['VerifyView'];

/*
 * ---- until schema.d.ts is regenerated (ADR-0272, design 1) -------------------------------------------------------
 * The estate-wide search API as design.md section 1 declares it. When the backend's OpenAPI document is in
 * `kernel/api/schema.d.ts`, replace this block with aliases of `Schemas[...]` and delete it; nothing below it changes.
 */
export interface SearchRange {
  from: number;
  to: number;
}
export interface SearchEdit {
  from: number;
  to: number;
  insert: string;
}
export interface SearchFix {
  label: string;
  edits: SearchEdit[];
}
export interface SearchMark {
  severity: 'error' | 'warning' | 'info';
  code: string;
  message: string;
  range: SearchRange;
  fixes: SearchFix[];
}
export type SearchSystem = 'kafka' | 'artemis' | 'activemq' | 'rabbitmq';
export interface SearchClusterRef {
  id: string;
  name: string;
  system: SearchSystem;
  environment: string | null;
}
/** A null count is unknown, never zero. */
export interface SearchEstimate {
  messages: number | null;
  unavailableReason: string | null;
}
export interface SearchClauses {
  select: SearchRange;
  from: SearchRange;
  where: SearchRange | null;
  groupBy: SearchRange | null;
  orderBy: SearchRange | null;
  limit: SearchRange | null;
}
export interface SearchClusterPlan {
  cluster: SearchClusterRef;
  source: 'BROKER' | 'INDEX' | 'MIXED';
  targets: {
    subscription: string;
    source: 'BROKER' | 'INDEX';
    estimate: SearchEstimate;
    refused: { code: string; message: string; fix: string | null } | null;
  }[];
  pushed: string[];
  scanned: string[];
  timeBound: 'SEEK' | 'SELECTOR' | 'SCAN' | 'NONE';
  estimate: SearchEstimate;
  notices: { code: string; message: string }[];
}
export interface SearchPlan {
  queryHash: string;
  statement: 'MESSAGES' | 'COUNT';
  verdict: 'OK' | 'OVER_BUDGET' | 'INVALID';
  marks: SearchMark[];
  scope: {
    kind: 'ALL' | 'LIST' | 'CUSTOM';
    clause: SearchRange | null;
    searched: SearchClusterRef[];
    notReadable: SearchClusterRef[];
    leftOut: number;
    hiddenNamed: number;
  };
  time: {
    kind: 'NONE' | 'RELATIVE' | 'ABSOLUTE' | 'CUSTOM';
    clause: SearchRange | null;
    from: string | null;
    to: string | null;
    relative: string | null;
  };
  clusters: SearchClusterPlan[];
  estimate: SearchEstimate & { clusters: number; targets: number };
  budget: {
    maxTargets: number;
    scanCap: number;
    maxRows: number;
    costCeiling: number;
    timeoutMs: number;
    clustersAtOnce: number;
  };
  fixes: SearchFix[];
  tail: { allowed: boolean; reason: string | null; fix: SearchFix | null };
  clauses: SearchClauses | null;
}
export interface SearchRequest {
  query?: string;
  savedId?: string;
  mode: 'RUN' | 'TAIL';
  /** Cluster ids: retry these clusters of the parent search. */
  only?: string[];
  parentId?: string;
  /** Continuation cursor from `done.more`. */
  after?: string;
}
export interface SearchStarted {
  queryId: string;
  ticket: string;
  expiresAt: string;
  plan: SearchPlan;
}
export type SearchClusterState =
  'QUEUED' | 'RUNNING' | 'COMPLETE' | 'PARTIAL' | 'FAILED' | 'NOT_SEARCHED' | 'NOT_SUPPORTED';
export interface SearchClusterEvent {
  clusterId: string;
  state: SearchClusterState;
  reason: 'PERMISSION' | 'BUDGET' | 'BUSY' | 'REVOKED' | null;
  source: 'BROKER' | 'INDEX' | 'MIXED';
  examined: number;
  matched: number;
  cause: { code: string; message: string; next: string } | null;
  retryable: boolean;
  notices: { code: string; message: string }[];
}
export interface SearchRowsEvent {
  rows: SearchRow[];
}
/** Today's row view plus the cluster it came from and the system's own columns. */
export type SearchRow = SqlRowView & {
  clusterId: string;
  clusterName: string;
  system: SearchSystem;
  ext?: {
    kafka?: {
      partition: number;
      offset: number;
      key: string | null;
      timestampType: 'CreateTime' | 'LogAppendTime' | null;
    };
    rabbitmq?: { exchange: string | null; routingKey: string | null };
  };
};
export interface SearchProgressEvent {
  examined: number;
  matched: number;
  elapsedMs: number;
  clustersDone: number;
  clustersTotal: number;
}
export interface SearchHistogramEvent {
  from: number;
  to: number;
  bucketMs: number;
  series: { clusterId: string; counts: number[] }[];
  other: number[];
}
export interface SearchGroupsEvent {
  columns: string[];
  groups: { key: (string | number | null)[]; count: number }[];
  countedOver: number;
  capped: boolean;
}
export interface SearchTailEvent {
  held: number;
  gap: SearchEstimate;
}
export interface SearchDoneEvent {
  status: 'COMPLETE' | 'PARTIAL' | 'STOPPED';
  bound: 'SCAN_CAP' | 'ROW_CAP' | 'TIMEOUT' | 'USER' | 'LIFETIME' | null;
  matchedAtLeast: number;
  more: { cursor: string } | null;
}
export interface SearchCatalogue {
  columns: { name: string; type: string; systems: SearchSystem[]; pushdown: string; description: string }[];
  functions: { name: string; signature: string; description: string }[];
  keywords: string[];
  wildcards: { system: SearchSystem; rule: string; example: string }[];
  examples: { title: string; query: string; systems: SearchSystem[] }[];
}
export interface SearchFieldsRequest {
  from: string;
  clusterIds: string[] | null;
  kind: 'HEADER' | 'PROPERTY' | 'JSON_PATH' | 'VALUE';
  field: string | null;
  prefix: string;
}
export interface SearchFields {
  items: { label: string; detail: string; masked: boolean }[];
  sampled: number;
  clusters: number;
}
export interface SavedSearch {
  id: string;
  name: string;
  query: string;
  visibility: 'PRIVATE' | 'SHARED';
  owner: { id: string; name: string };
  mine: boolean;
  updatedAt: string;
  hiddenClusters: number;
}
export interface SavedSearchRequest {
  name: string;
  query: string;
  visibility: 'PRIVATE' | 'SHARED';
}
export interface SearchHistoryEntry {
  id: string;
  ranAt: string;
  query: string;
  clusters: number;
  rows: number;
  outcome: 'COMPLETE' | 'PARTIAL' | 'STOPPED' | 'FAILED' | 'REFUSED';
  durationMs: number;
}
export interface SearchHistoryPage {
  items: SearchHistoryEntry[];
  next: string | null;
}
export interface SearchVerifyRequest {
  clusterId: string;
  nodeId: string;
  subscription: string;
  messageId: string;
}
/* ---- end of the block to replace ------------------------------------------------------------------------------- */

export const keys = {
  search: ['sql'] as const,
  searchPlan: (query: string) => ['sql', 'plan', query] as const,
  searchCatalogue: ['sql', 'catalogue'] as const,
  searchFields: (body: SearchFieldsRequest) => ['sql', 'fields', body] as const,
  searchSaved: ['sql', 'saved'] as const,
  searchHistory: ['sql', 'history'] as const,
  sqlIndex: (id: string) => clusterKey(id, 'sql', 'index'),
  sqlPlan: (id: string, sql: string) => clusterKey(id, 'sql', 'plan', sql),
};

/**
 * Plan a query without running it. Contacts no broker, so it is safe to call
 * while the operator types — the caller debounces the text it passes in.
 *
 * <p>A rejected query is a 400 carrying the offending token, which is the whole
 * point of calling this: it is how the editor reports a syntax error inline. It
 * is never retried, because the same text will be rejected the same way.
 */
export function useSqlPlan(clusterId: string, sql: string): UseQueryResult<SqlPlanView, ApiError> {
  return useQuery({
    queryKey: keys.sqlPlan(clusterId, sql),
    queryFn: () =>
      request<SqlPlanView>(`/clusters/${clusterId}/sql/plan`, {
        method: 'POST',
        body: JSON.stringify({ sql }),
      }),
    enabled: sql.trim().length > 0,
    retry: false,
    staleTime: 30_000,
    placeholderData: (prev) => prev,
  });
}

/**
 * Ask the broker whether one indexed row is still on its subscription.
 *
 * <p>A mutation rather than a query, because it costs a broker read and answers
 * about a moment rather than about a resource: caching the verdict would be
 * caching a claim that expires the instant it is made.
 */
export function useVerifyOnBroker(clusterId: string) {
  return useMutation<SqlVerifyView, ApiError, SqlRowView>({
    mutationFn: (row) =>
      request<SqlVerifyView>(`/clusters/${clusterId}/sql/verify`, {
        method: 'POST',
        body: JSON.stringify({
          nodeId: row.nodeId,
          subscription: row.subscription,
          // A captured row's own messageId belongs to the diverted copy, which never
          // existed on the source subscription. The id to ask the broker about is the source
          // one the divert copied across (ADR-0062 D2).
          messageId: row.origin === 'CAPTURED' ? row.sourceMessageId : row.messageId,
          timestamp: row.timestamp,
        }),
      }),
  });
}

export function useIndexSubscriptions(clusterId: string): UseQueryResult<SqlIndexSubscriptionView[], ApiError> {
  return useQuery({
    queryKey: keys.sqlIndex(clusterId),
    queryFn: () => requestAll<SqlIndexSubscriptionView>(`/clusters/${clusterId}/sql/index`),
  });
}

export function useCreateIndexSubscription(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<SqlIndexSubscriptionView, ApiError, SqlIndexSubscriptionRequest>({
    mutationFn: (body) =>
      request(`/clusters/${clusterId}/sql/index`, {
        method: 'POST',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.sqlIndex(clusterId) }),
  });
}

/** The dry run of creating a subscription: what it would cover and create. Saves nothing, contacts no broker. */
export function usePreviewIndexSubscription(clusterId: string) {
  return useMutation<SqlCapturePreviewView, ApiError, SqlIndexSubscriptionRequest>({
    mutationFn: (body) =>
      request(`/clusters/${clusterId}/sql/index?dryRun=true`, {
        method: 'POST',
        body: JSON.stringify(body),
      }),
  });
}

export function useUpdateIndexSubscription(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<SqlIndexSubscriptionView, ApiError, { id: string; body: SqlIndexSubscriptionRequest }>({
    mutationFn: ({ id, body }) =>
      request(`/clusters/${clusterId}/sql/index/${id}`, {
        method: 'PATCH',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.sqlIndex(clusterId) }),
  });
}

/** Deletes the subscription and everything it captured; resolves with how much was destroyed. */
export function useDeleteIndexSubscription(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<{ messagesDestroyed: number }, ApiError, string>({
    mutationFn: (id) => request(`/clusters/${clusterId}/sql/index/${id}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.sqlIndex(clusterId) }),
  });
}

/**
 * Plan a query across the estate without running it. Contacts no broker, so it is safe while the operator types; the
 * caller debounces the text (300 ms) and a newer answer cancels the older through the query's abort signal. An invalid
 * query is a 200 with marks, so the editor lints from the answer. The text travels in the body, never in the URL.
 */
export function useSearchPlan(query: string): UseQueryResult<SearchPlan, ApiError> {
  return useQuery({
    queryKey: keys.searchPlan(query),
    queryFn: ({ signal }) =>
      request<SearchPlan>('/sql/plan', { method: 'POST', body: JSON.stringify({ query }), signal }),
    enabled: query.trim().length > 0,
    retry: false,
    staleTime: 30_000,
    placeholderData: (prev) => prev,
  });
}

/**
 * Start a search or a tail: answers 202 with the single-use ticket the stream is opened with. A refusal is a problem
 * (`sql-syntax`, `query-too-expensive`, `masked-field-predicate`, `sql-tail-too-wide`, `sql-busy`) the caller shows.
 */
export function useStartSearch() {
  return useMutation<SearchStarted, ApiError, SearchRequest>({
    mutationFn: (body) => request<SearchStarted>('/sql/query', { method: 'POST', body: JSON.stringify(body) }),
  });
}

/** Where the event stream of a started search is read; the ticket is bound to the user and lives one minute. */
export function searchStreamUrl(ticket: string): string {
  return `${BASE}/sql/stream?ticket=${encodeURIComponent(ticket)}`;
}

/** Stop a search; its stream ends with `done` and status STOPPED, and the rows read so far are kept. */
export function useStopSearch() {
  return useMutation<void, ApiError, string>({
    mutationFn: (queryId) => request<void>(`/sql/queries/${encodeURIComponent(queryId)}/stop`, { method: 'POST' }),
  });
}

/** Ask the broker whether one row is still on its subscription. A mutation: it costs a read and answers about a moment. */
export function useVerifyMessage() {
  return useMutation<SqlVerifyView, ApiError, SearchVerifyRequest>({
    mutationFn: (body) => request<SqlVerifyView>('/sql/verify', { method: 'POST', body: JSON.stringify(body) }),
  });
}

/** The grammar's columns, functions, keywords and examples, for completion and the help. Stable for a session. */
export function useSearchCatalogue(): UseQueryResult<SearchCatalogue, ApiError> {
  return useQuery({
    queryKey: keys.searchCatalogue,
    queryFn: () => request<SearchCatalogue>('/sql/catalogue'),
    staleTime: Infinity,
  });
}

/**
 * Sampled header, property, JSON path and value names for completion. A POST because the prefix and field can be
 * message content; the answer is masked per the caller's access, so it is never cached across a refetch interval.
 */
export function useSearchFields(body: SearchFieldsRequest, enabled = true): UseQueryResult<SearchFields, ApiError> {
  return useQuery({
    queryKey: keys.searchFields(body),
    queryFn: ({ signal }) =>
      request<SearchFields>('/sql/fields', { method: 'POST', body: JSON.stringify(body), signal }),
    enabled,
    retry: false,
    staleTime: 0,
    gcTime: 0,
  });
}

export function useSavedSearches(): UseQueryResult<SavedSearch[], ApiError> {
  return useQuery({ queryKey: keys.searchSaved, queryFn: () => request<SavedSearch[]>('/sql/saved') });
}

export function useSaveSearch() {
  const qc = useQueryClient();
  return useMutation<SavedSearch, ApiError, SavedSearchRequest & { id?: string }>({
    mutationFn: ({ id, ...body }) =>
      request<SavedSearch>(id ? `/sql/saved/${encodeURIComponent(id)}` : '/sql/saved', {
        method: id ? 'PUT' : 'POST',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.searchSaved }),
  });
}

export function useDeleteSavedSearch() {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (id) => request<void>(`/sql/saved/${encodeURIComponent(id)}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.searchSaved }),
  });
}

/** The caller's own history, newest first, 50 at a time; `before` is the previous page's `next`. */
export function useSearchHistory(before?: string): UseQueryResult<SearchHistoryPage, ApiError> {
  return useQuery({
    queryKey: [...keys.searchHistory, before ?? null],
    queryFn: () => {
      const params = new URLSearchParams({ limit: '50' });
      if (before) params.set('before', before);
      return request<SearchHistoryPage>(`/sql/history?${params}`);
    },
  });
}

/** Delete one history entry, or all of them when no id is given. */
export function useDeleteSearchHistory() {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string | undefined>({
    mutationFn: (id) =>
      request<void>(id ? `/sql/history/${encodeURIComponent(id)}` : '/sql/history', { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.searchHistory }),
  });
}

/*
 * The cluster-scoped plan, verify and tail hooks above and in `sql/useSqlTail.ts` belong to the removed cluster
 * routes; the page of task C.8 and C.11 replaces their callers and deletes them.
 *
 * Running a query is not here: it is a stream, in `sql/useSqlTail.ts`. Execution
 * and the live tail share one path so that progress, per-node outcomes and
 * cancellation have one implementation, and abandoning a query actually stops the
 * broker reads.
 */
