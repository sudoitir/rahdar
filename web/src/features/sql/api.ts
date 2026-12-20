import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';
import { type PagedView, requestAll } from '../../kernel/api/paging.ts';
import { ApiError, BASE, clusterKey, request } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

export type SqlCapturePreviewView = Schemas['CapturePreviewView'];
export type SqlIndexSubscriptionRequest = Schemas['IndexSubscriptionRequest'];
export type SqlIndexSubscriptionView = Schemas['IndexSubscriptionView'];

/**
 * The server always sends a field the OpenAPI document does not mark required (springdoc leaves a plain getter's
 * field optional), so a response type is its schema with every field present. `null` stays where the schema says it.
 */
type Settled<T> = T extends readonly (infer U)[]
  ? Settled<U>[]
  : T extends object
    ? { [K in keyof T]-?: Settled<T[K]> }
    : T;
/** A schema type with the fields the document describes as a closed set of words narrowed to that set. */
type With<T, N> = Omit<T, keyof N> & N;

export type SearchRange = Settled<Schemas['RangeView']>;
export type SearchEdit = Settled<Schemas['EditView']>;
export type SearchFix = Settled<Schemas['FixView']>;
export type SearchMark = With<
  Settled<Schemas['MarkView']>,
  { severity: 'error' | 'warning' | 'info'; range: SearchRange | null }
>;
export type SearchSystem = 'kafka' | 'artemis' | 'activemq' | 'rabbitmq';
export type SearchClusterRef = With<Settled<Schemas['ClusterRefView']>, { system: SearchSystem }>;
/** A null count is unknown, never zero. */
export type SearchEstimate = Settled<Schemas['EstimateView']>;
export type SearchClauses = Settled<Schemas['ClausesView']>;
export type SearchSource = 'BROKER' | 'INDEX' | 'MIXED';
export type SearchClusterPlan = With<
  Settled<Schemas['ClusterPlanView']>,
  {
    cluster: SearchClusterRef;
    source: SearchSource;
    targets: With<Settled<Schemas['PlannedTargetView']>, { source: 'BROKER' | 'INDEX' }>[];
    timeBound: 'SEEK' | 'SELECTOR' | 'SCAN' | 'NONE';
  }
>;
export type SearchPlan = With<
  Settled<Schemas['SearchPlanView']>,
  {
    statement: 'MESSAGES' | 'COUNT';
    verdict: 'OK' | 'OVER_BUDGET' | 'INVALID';
    marks: SearchMark[];
    scope: With<
      Settled<Schemas['ScopeView']>,
      { kind: 'ALL' | 'LIST' | 'CUSTOM'; searched: SearchClusterRef[]; notReadable: SearchClusterRef[] }
    >;
    time: With<Settled<Schemas['SearchTimeView']>, { kind: 'NONE' | 'RELATIVE' | 'ABSOLUTE' | 'CUSTOM' }>;
    clusters: SearchClusterPlan[];
  }
>;
/** A search to start: the text or a saved search's id, never both. */
export type SearchRequest = With<Schemas['QueryRequest'], { mode: 'RUN' | 'TAIL' }>;
export type SearchStarted = With<Settled<Schemas['QueryAcceptedView']>, { plan: SearchPlan }>;
export type SearchClusterState =
  'QUEUED' | 'RUNNING' | 'COMPLETE' | 'PARTIAL' | 'FAILED' | 'NOT_SEARCHED' | 'NOT_SUPPORTED';
export type SearchClusterEvent = With<
  Settled<Schemas['ClusterEventView']>,
  {
    state: SearchClusterState;
    reason: 'PERMISSION' | 'UNREADABLE' | 'UNMATCHED' | 'NO_COLUMN' | 'BUDGET' | 'BUSY' | 'REVOKED' | null;
    source: SearchSource | null;
  }
>;
/** A row as the stream sends it: the message, the cluster it came from and the system's own columns. */
export type SearchRow = With<
  Schemas['RowView'],
  {
    clusterId: string;
    clusterName: string;
    system: SearchSystem;
    nodeId: string;
    nodeName: string;
    subscription: string;
    destination: string;
  }
>;
export type SearchRowsEvent = { rows: SearchRow[] };
export type SearchProgressEvent = Settled<Schemas['ProgressView']>;
export type SearchHistogramEvent = Settled<Schemas['HistogramView']>;
export type SearchGroupsEvent = Settled<Schemas['GroupsView']>;
export type SearchTailEvent = Settled<Schemas['TailEventView']>;
export type SearchDoneEvent = With<
  Settled<Schemas['DoneView']>,
  { status: 'COMPLETE' | 'PARTIAL' | 'STOPPED'; bound: 'SCAN_CAP' | 'ROW_CAP' | 'TIMEOUT' | 'USER' | 'LIFETIME' | null }
>;
export type SearchCatalogue = With<
  Settled<Schemas['SearchCatalogueView']>,
  {
    columns: With<Settled<Schemas['CatalogueColumnView']>, { systems: SearchSystem[] }>[];
    wildcards: With<Settled<Schemas['WildcardView']>, { system: SearchSystem }>[];
    examples: With<Settled<Schemas['ExampleView']>, { systems: SearchSystem[] }>[];
  }
>;
export type SearchFieldsRequest = With<
  Schemas['FieldsRequest'],
  { from: string; kind: 'HEADER' | 'PROPERTY' | 'JSON_PATH' | 'VALUE'; prefix: string }
>;
export type SearchFields = Settled<Schemas['FieldsView']>;
export type SavedSearch = With<Settled<Schemas['SavedQueryView']>, { visibility: 'PRIVATE' | 'SHARED' }>;
export type SavedSearchRequest = With<
  Schemas['SavedQueryRequest'],
  { name: string; query: string; visibility: 'PRIVATE' | 'SHARED' }
>;
export type SearchHistoryEntry = With<
  Settled<Schemas['HistoryItemView']>,
  { outcome: 'COMPLETE' | 'PARTIAL' | 'STOPPED' | 'FAILED' | 'REFUSED' }
>;
export type SearchHistoryPage = With<Settled<Schemas['HistoryView']>, { items: SearchHistoryEntry[] }>;
export type SearchVerifyRequest = Schemas['VerifyRequest'];
export type SearchVerifyView = Schemas['VerifyView'];

export const keys = {
  search: ['sql'] as const,
  searchPlan: (query: string) => ['sql', 'plan', query] as const,
  searchCatalogue: ['sql', 'catalogue'] as const,
  searchFields: (body: SearchFieldsRequest) => ['sql', 'fields', body] as const,
  searchSaved: ['sql', 'saved'] as const,
  searchHistory: ['sql', 'history'] as const,
  sqlIndex: (id: string) => clusterKey(id, 'sql', 'index'),
};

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
  return useMutation<SearchVerifyView, ApiError, SearchVerifyRequest>({
    mutationFn: (body) => request<SearchVerifyView>('/sql/verify', { method: 'POST', body: JSON.stringify(body) }),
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
  return useQuery({
    queryKey: keys.searchSaved,
    queryFn: async () => (await request<PagedView<SavedSearch>>('/sql/saved')).data,
  });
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
