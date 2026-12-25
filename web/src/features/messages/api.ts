import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';
import { type PagedView, requestAll } from '../../kernel/api/paging.ts';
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
export type DeadLetterNaming = Schemas['DeadLetterNaming'];
export type DeadLetterRule = Schemas['DeadLetterRule'];
export type DeadLetterRulePreview = Schemas['DeadLetterRulePreview'];
export type DeadLetterRuleMatch = Schemas['DeadLetterRuleMatch'];
export type DeadLetterExclusion = Schemas['DeadLetterExclusion'];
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
    listedOn?: ListedOn,
  ) =>
    clusterKey(id, 'subscriptions', subscriptionName, 'messages', messageId, { node, filter, partition, ...listedOn }),
  messages: (id: string, subscriptionName: string, params: MessageBrowseParams = {}) =>
    clusterKey(id, 'subscriptions', subscriptionName, 'messages', params),
  topic: (id: string, topic: string) => clusterKey(id, topic),
};

/** The page of a queue a message was listed on, which is where it is looked for when the broker cannot find it by its id. */
export interface ListedOn {
  page: number;
  size: number;
}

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
  listedOn?: ListedOn,
): UseQueryResult<MessageDetailView, ApiError> {
  const ids = useRoleIds(clusterId);
  const addressed = resourceId || subscriptionName;
  return useQuery({
    queryKey: keys.message(clusterId, addressed, messageId ?? 'none', node, filter, partition, listedOn),
    queryFn: () => {
      const sp = new URLSearchParams();
      if (node) sp.set('node', node);
      if (filter) sp.set('filter', filter);
      if (partition !== undefined) sp.set('partition', String(partition));
      if (listedOn) {
        sp.set('page', String(listedOn.page));
        sp.set('size', String(listedOn.size));
      }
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

/**
 * Send one message. The target is the subscription named `subscriptionName`, or the resource `targetId` when one is
 * given (a destination, such as a topic of a system whose topics take messages directly).
 */
export function useSendMessage(clusterId: string, subscriptionName: string, targetId?: string) {
  const ids = useRoleIds(clusterId);
  const qc = useQueryClient();
  // An InDoubtView (HTTP 202) is a send the broker never confirmed: it may be on the queue, so it refreshes too.
  return useMutation<AffectedView | DryRunView | InDoubtView, ApiError, SendVars>({
    mutationFn: ({ body, node, dryRun }) =>
      request(
        `${messagesBase(clusterId, targetId ?? ids.subscription(subscriptionName))}${mutationQuery(node, dryRun)}`,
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
  return useMutation<AffectedView | DryRunView | PartialView | InDoubtView, ApiError, ActionVars>({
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
  return useMutation<AffectedView | DryRunView | InDoubtView, ApiError, PurgeVars>({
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

/** The naming rules of a cluster: the built-ins in their fixed order, then its own. */
export function useDeadLetterRules(clusterId: string, enabled = true): UseQueryResult<DeadLetterRule[], ApiError> {
  return useQuery({
    queryKey: ['clusters', clusterId, 'dead-letters', 'rules'],
    queryFn: () => requestAll<DeadLetterRule>(`${deadLettersBase(clusterId)}/rules`),
    enabled,
  });
}

/** Adds a rule of the cluster's own; it starts switched on. Needs `dead-letter:manage`. */
export function useAddDeadLetterRule(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<DeadLetterRule, ApiError, string>({
    mutationFn: (pattern) =>
      request<DeadLetterRule>(`${deadLettersBase(clusterId)}/rules`, {
        method: 'POST',
        body: JSON.stringify({ pattern }),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['clusters', clusterId, 'dead-letters'] }),
  });
}

/** Switches a rule on or off. The answer is the server's state, which is what the screen shows. */
export function useSwitchDeadLetterRule(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<DeadLetterRule, ApiError, { ruleId: string; enabled: boolean }>({
    mutationFn: ({ ruleId, enabled }) =>
      request<DeadLetterRule>(`${deadLettersBase(clusterId)}/rules/${encodeURIComponent(ruleId)}`, {
        method: 'PUT',
        body: JSON.stringify({ enabled }),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['clusters', clusterId, 'dead-letters'] }),
  });
}

/** Removes a rule of the cluster's own; a built-in can only be switched off. */
export function useRemoveDeadLetterRule(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (ruleId) =>
      request<void>(`${deadLettersBase(clusterId)}/rules/${encodeURIComponent(ruleId)}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['clusters', clusterId, 'dead-letters'] }),
  });
}

/** The topics a pattern would match now, at most 20 and the total. Writes nothing. */
export function useDeadLetterRulePreview(
  clusterId: string,
  pattern: string,
  enabled = true,
): UseQueryResult<DeadLetterRulePreview, ApiError> {
  return useQuery({
    queryKey: ['clusters', clusterId, 'dead-letters', 'rules', 'preview', pattern],
    queryFn: () =>
      request<DeadLetterRulePreview>(
        `${deadLettersBase(clusterId)}/rules/preview?pattern=${encodeURIComponent(pattern)}`,
      ),
    enabled,
    retry: false,
  });
}

/** The topics an operator excluded from the dead letters. */
export function useDeadLetterExclusions(
  clusterId: string,
  enabled = true,
): UseQueryResult<DeadLetterExclusion[], ApiError> {
  return useQuery({
    queryKey: ['clusters', clusterId, 'dead-letters', 'exclusions'],
    queryFn: () => requestAll<DeadLetterExclusion>(`${deadLettersBase(clusterId)}/exclusions`),
    enabled,
  });
}

/** Hides a topic from the dead letters and stops the header check reading it. Idempotent. */
export function useExcludeDeadLetter(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<DeadLetterExclusion, ApiError, string>({
    mutationFn: (topic) =>
      request<DeadLetterExclusion>(`${deadLettersBase(clusterId)}/exclusions`, {
        method: 'PUT',
        body: JSON.stringify({ topic }),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['clusters', clusterId, 'dead-letters'] }),
  });
}

/** Lists an excluded topic again. */
export function useIncludeDeadLetter(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (topic) =>
      request<void>(`${deadLettersBase(clusterId)}/exclusions?topic=${encodeURIComponent(topic)}`, {
        method: 'DELETE',
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['clusters', clusterId, 'dead-letters'] }),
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
export function useTopicBindings(clusterId: string): UseQueryResult<PagedView<Schemas['SchemaBinding']>, ApiError> {
  return useQuery({
    queryKey: clusterKey(clusterId, 'kafka', 'schemas', 'bindings'),
    queryFn: () => request<PagedView<Schemas['SchemaBinding']>>(`/clusters/${clusterId}/kafka/schemas/bindings`),
    retry: false,
  });
}
