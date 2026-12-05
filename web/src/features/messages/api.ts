import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';
import { requestAll } from '../../kernel/api/paging.ts';
import { ApiError, clusterKey, request } from '../../kernel/api/request.ts';
import { resourcePath } from '../../kernel/api/resourceId.ts';
import { useRoleIds } from '../clusters/index.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

export type AffectedView = Schemas['AffectedView'];
export type InDoubtView = Schemas['InDoubtView'];
export type DeadLetterSubscription = Schemas['DeadLetterSubscription'];
export type DeadLetterView = Schemas['DeadLetterView'];
export type DeadLetterDestination = Schemas['DeadLetterDestination'];
export type DeadLetterMapping = Schemas['DeadLetterMapping'];
export type DeadLetterMappingRequest = Schemas['DeadLetterMappingRequest'];
export type DeadLetterSuggestion = Schemas['DeadLetterSuggestion'];
export type DryRunView = Schemas['DryRunView'];
export type MessageActionRequest = Schemas['MessageActionRequest'];
export type MessageDetailView = Schemas['MessageDetailView'];
export type MessagePageView = Schemas['MessagePageView'];
export type MessageSummaryView = Schemas['MessageSummaryView'];
export type PartialView = Schemas['PartialView'];
export type ScanView = Schemas['ScanView'];
export type HeaderView = Schemas['HeaderView'];
export type ProduceRequest = Schemas['ProduceRequest'];
export type ProduceSide = Schemas['ProduceSide'];
export type ProduceHeader = Schemas['ProduceHeader'];
export type ProducePreviewView = Schemas['ProducePreviewView'];
export type ProducedView = Schemas['ProducedView'];
export type SchemaBinding = Schemas['SchemaBinding'];
export type SendMessageRequest = Schemas['SendMessageRequest'];

export type MessageActionKind = 'move' | 'retry' | 'delete' | 'expire';

export const keys = {
  message: (
    id: string,
    subscriptionName: string,
    messageId: string,
    node?: string,
    filter?: string,
    partition?: number,
  ) => clusterKey(id, 'subscriptions', subscriptionName, 'messages', messageId, { node, filter, partition }),
  messages: (id: string, subscriptionName: string, params: MessageBrowseParams = {}) =>
    clusterKey(id, 'subscriptions', subscriptionName, 'messages', params),
  topic: (id: string, topic: string) => clusterKey(id, topic),
};

export interface MessageBrowseParams {
  node?: string;
  filter?: string;
  page?: number;
  size?: number;
  /** A focused partition. Absent reads every partition of a log. A stream is always 0. */
  partition?: number;
  from?: string;
  value?: string;
  /** Merged-page continuation, {@code partition:offset} pairs. Not one offset for every partition. */
  at?: string;
}

function messageSearch(params: MessageBrowseParams): string {
  const sp = new URLSearchParams();
  if (params.node) sp.set('node', params.node);
  if (params.filter) sp.set('filter', params.filter);
  if (params.page && params.page > 1) sp.set('page', String(params.page));
  if (params.size) sp.set('size', String(params.size));
  if (params.partition !== undefined) sp.set('partition', String(params.partition));
  if (params.from) sp.set('from', params.from);
  if (params.value) sp.set('value', params.value);
  if (params.at) sp.set('at', params.at);
  const s = sp.toString();
  return s ? `?${s}` : '';
}

export function useMessages(
  clusterId: string,
  subscriptionName: string,
  params: MessageBrowseParams = {},
  /** False when the subscription's kind cannot be browsed: nothing is asked of the system. */
  allowed = true,
): UseQueryResult<MessagePageView, ApiError> {
  const ids = useRoleIds(clusterId);
  return useQuery({
    queryKey: keys.messages(clusterId, subscriptionName, params),
    queryFn: () =>
      request<MessagePageView>(
        `${messagesBase(clusterId, ids.subscription(subscriptionName))}${messageSearch(params)}`,
      ),
    // A subscription is not a document: messages arrive and are consumed while the
    // screen is open, and a browse that never refreshes shows an arrangement of
    // the subscription that stopped being true the moment it was drawn. One bounded
    // page read per interval, pausable with every other poll (ADR-0052).
    enabled: ids.loaded && allowed,
    refetchInterval: 10_000,
    placeholderData: (prev) => prev,
  });
}

export function useMessageDetail(
  clusterId: string,
  subscriptionName: string,
  messageId: string | null,
  node?: string,
  filter?: string,
  /** The partition a record of a log is read from, whose offset is the record's id. */
  partition?: number,
  /**
   * The resource's canonical id, when the caller already has it. A bare name is rebuilt as the
   * cluster's subscription kind, which is the wrong resource for a topic.
   */
  resourceId?: string,
): UseQueryResult<MessageDetailView, ApiError> {
  const ids = useRoleIds(clusterId);
  const addressed = resourceId || subscriptionName;
  return useQuery({
    queryKey: keys.message(clusterId, addressed, messageId ?? 'none', node, filter, partition),
    queryFn: () => {
      const sp = new URLSearchParams();
      if (node) sp.set('node', node);
      if (filter) sp.set('filter', filter);
      if (partition !== undefined) sp.set('partition', String(partition));
      const qs = sp.toString();
      const query = qs ? `?${qs}` : '';
      const id = resourceId || ids.subscription(subscriptionName);
      return request<MessageDetailView>(
        `${messagesBase(clusterId, id)}/${encodeURIComponent(messageId ?? '')}${query}`,
      );
    },
    enabled: messageId !== null && (Boolean(resourceId) || ids.loaded),
  });
}

/** Extra `type` on `ApiError` for the 422 bulk-cap problem so the UI can show the count/cap. */
export interface BulkCapProblem {
  affectedCount: number;
  cap: number;
}

function resourceBase(clusterId: string, subscription: string) {
  return `/clusters/${clusterId}${resourcePath(subscription)}`;
}

export function messagesBase(clusterId: string, subscription: string) {
  return `${resourceBase(clusterId, subscription)}/messages`;
}

function mutationQuery(node?: string, dryRun?: boolean, override?: boolean): string {
  const sp = new URLSearchParams();
  if (node) sp.set('node', node);
  if (dryRun) sp.set('dryRun', 'true');
  if (override) sp.set('override', 'true');
  const s = sp.toString();
  return s ? `?${s}` : '';
}

export interface SendVars {
  body: SendMessageRequest;
  node?: string;
  dryRun?: boolean;
}

export function useSendMessage(clusterId: string, subscriptionName: string) {
  const ids = useRoleIds(clusterId);
  const qc = useQueryClient();
  // An InDoubtView (HTTP 202) is a send the broker never confirmed: it may be on the queue, so it refreshes too.
  return useMutation<AffectedView | DryRunView | InDoubtView, ApiError, SendVars>({
    mutationFn: ({ body, node, dryRun }) =>
      request(`${messagesBase(clusterId, ids.subscription(subscriptionName))}${mutationQuery(node, dryRun)}`, {
        method: 'POST',
        body: JSON.stringify(body),
      }),
    onSuccess: (result) => {
      // DryRunView carries `cap`; AffectedView does not. Only a real run changes state.
      if ('cap' in result) return;
      void qc.invalidateQueries({ queryKey: keys.messages(clusterId, subscriptionName) });
      void qc.invalidateQueries({ queryKey: keys.topic(clusterId, 'subscriptions') });
    },
  });
}

export interface ActionVars {
  action: MessageActionKind;
  body: MessageActionRequest;
  node?: string;
  dryRun?: boolean;
  override?: boolean;
}

export function useMessageAction(clusterId: string, subscriptionName: string) {
  const ids = useRoleIds(clusterId);
  const qc = useQueryClient();
  return useMutation<AffectedView | DryRunView | PartialView, ApiError, ActionVars>({
    mutationFn: ({ action, body, node, dryRun, override }) =>
      request(
        `${resourceBase(clusterId, ids.subscription(subscriptionName))}/messages:${action}${mutationQuery(node, dryRun, override)}`,
        {
          method: 'POST',
          body: JSON.stringify(body),
        },
      ),
    onSuccess: (result) => {
      // DryRunView carries `cap`; AffectedView does not. Only a real run changes state.
      if ('cap' in result) return;
      void qc.invalidateQueries({ queryKey: keys.messages(clusterId, subscriptionName) });
      void qc.invalidateQueries({ queryKey: keys.topic(clusterId, 'subscriptions') });
    },
  });
}

export interface PurgeVars {
  node?: string;
  dryRun?: boolean;
  override?: boolean;
}

export function usePurgeSubscription(clusterId: string, subscriptionName: string) {
  const ids = useRoleIds(clusterId);
  const qc = useQueryClient();
  return useMutation<AffectedView | DryRunView, ApiError, PurgeVars>({
    mutationFn: ({ node, dryRun, override }) =>
      request(
        `${resourceBase(clusterId, ids.subscription(subscriptionName))}:purge${mutationQuery(node, dryRun, override)}`,
        {
          method: 'POST',
        },
      ),
    onSuccess: (result) => {
      // DryRunView carries `cap`; AffectedView does not. Only a real run changes state.
      if ('cap' in result) return;
      void qc.invalidateQueries({ queryKey: keys.messages(clusterId, subscriptionName) });
      void qc.invalidateQueries({ queryKey: keys.topic(clusterId, 'subscriptions') });
    },
  });
}

export function useDeadLetters(clusterId: string): UseQueryResult<DeadLetterView, ApiError> {
  return useQuery({
    queryKey: ['clusters', clusterId, 'dead-letters'],
    queryFn: () => request<DeadLetterView>(`/clusters/${clusterId}/dead-letters`),
    refetchInterval: 10_000,
  });
}

const deadLettersBase = (clusterId: string) => `/clusters/${clusterId}/dead-letters`;

/** The operator's own mappings of a dead-letter topic to the topics whose records land on it. */
export function useDeadLetterMappings(
  clusterId: string,
  enabled = true,
): UseQueryResult<DeadLetterMapping[], ApiError> {
  return useQuery({
    queryKey: ['clusters', clusterId, 'dead-letters', 'mappings'],
    queryFn: () => requestAll<DeadLetterMapping>(`${deadLettersBase(clusterId)}/mappings`),
    enabled,
  });
}

/** Topics whose names look like a dead-letter topic. Never listed in the view until the operator confirms one. */
export function useDeadLetterSuggestions(
  clusterId: string,
  enabled = true,
): UseQueryResult<DeadLetterSuggestion[], ApiError> {
  return useQuery({
    queryKey: ['clusters', clusterId, 'dead-letters', 'suggestions'],
    queryFn: () => requestAll<DeadLetterSuggestion>(`${deadLettersBase(clusterId)}/mappings/suggestions`),
    enabled,
  });
}

/** Maps a dead-letter topic to its origins; upserts on the dead-letter topic. Needs `dead-letter:manage`. */
export function useMapDeadLetter(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<DeadLetterMapping, ApiError, DeadLetterMappingRequest>({
    mutationFn: (body) =>
      request<DeadLetterMapping>(`${deadLettersBase(clusterId)}/mappings`, {
        method: 'PUT',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['clusters', clusterId, 'dead-letters'] }),
  });
}

/** Removes a mapping. The topic and its records are untouched. */
export function useUnmapDeadLetter(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (mappingId) =>
      request<void>(`${deadLettersBase(clusterId)}/mappings/${mappingId}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['clusters', clusterId, 'dead-letters'] }),
  });
}

/** Preview one record: how it would be encoded, where it would land and what it would be checked against. Writes nothing. */
export function useProducePreview(clusterId: string, topicId: string | undefined) {
  return useMutation<ProducePreviewView, ApiError, ProduceRequest>({
    mutationFn: (body) =>
      request(`${messagesBase(clusterId, topicId ?? '')}/produce/preview`, {
        method: 'POST',
        body: JSON.stringify(body),
      }),
  });
}

/**
 * Produce the previewed record. A 202 whose body says `inDoubt` is a send the broker never confirmed; a record held
 * for approval is thrown as an `OperationHeldError`, so it is never read as done.
 */
export function useProduce(clusterId: string, topicId: string | undefined, subscriptionName: string) {
  const qc = useQueryClient();
  return useMutation<ProducedView | InDoubtView, ApiError, ProduceRequest>({
    mutationFn: (body) =>
      request(`${messagesBase(clusterId, topicId ?? '')}/produce`, {
        method: 'POST',
        body: JSON.stringify(body),
      }),
    // In doubt too: the record may be on the topic.
    onSuccess: () => void qc.invalidateQueries({ queryKey: keys.messages(clusterId, subscriptionName) }),
  });
}

/** The serdes bound to topics' keys and values, which decide whether a side can be produced against the registry. */
export function useTopicBindings(clusterId: string): UseQueryResult<Schemas['SchemaBindingPage'], ApiError> {
  return useQuery({
    queryKey: clusterKey(clusterId, 'kafka', 'schemas', 'bindings'),
    queryFn: () => request<Schemas['SchemaBindingPage']>(`/clusters/${clusterId}/kafka/schemas/bindings`),
    retry: false,
  });
}
