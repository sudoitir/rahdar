import { useMemo } from 'react';
import { queryOptions, useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';
import { requestAll, type PagedView } from '../../kernel/api/paging.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { ApiError, clusterKey, request } from '../../kernel/api/request.ts';
import { destinationId, subscriptionId } from '../../kernel/api/resourceId.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

export type ClusterFeaturesView = Schemas['ClusterFeaturesView'];
export type FeatureEntryView = Schemas['FeatureEntryView'];
export type ClusterDetail = Schemas['ClusterDetail'];
export type ClusterSummary = Schemas['ClusterSummary'];
export type EnvironmentRequest = Schemas['EnvironmentRequest'];
export type EnvironmentView = Schemas['EnvironmentView'];
export type HealthView = Schemas['HealthView'];
export type LogicalNodeView = Schemas['LogicalNodeView'];
export type NodeEndpointView = Schemas['NodeEndpointView'];
export type ProblemDetail = Schemas['ProblemDetail'];
export type ConnectionCheck = Schemas['ConnectionCheck'];
export type CheckNode = Schemas['NodeReach'];
export type AdoptionPreviewView = Schemas['AdoptionPreviewView'];
export type ConnectionView = Schemas['ConnectionView'];
export type ClusterConnectionView = Schemas['ClusterConnectionView'];
export type TopologyView = Schemas['TopologyView'];
export type TopologyGraph = Schemas['TopologyGraphView'];
export type GraphNode = Schemas['TopologyNode'];
export type GraphEdge = Schemas['TopologyEdge'];
export type GraphGroup = Schemas['TopologyGroup'];
export type GraphMeasure = Schemas['TopologyMeasure'];
export type GraphFact = Schemas['TopologyFact'];
export type GraphColumn = Schemas['TopologyColumn'];
export type GraphStripItem = Schemas['TopologyStripItem'];
export type GraphAttention = Schemas['TopologyAttention'];
export type GraphTone = GraphNode['tone'];

// The registration contract of design D2. The types up to `UpdateClusterRequest` are hand-written until the
// generated schema carries them; replace them with `Schemas[...]` then.

/** A broker system Rahdar loads, from `GET /systems`. `connection` says which form the system's connection takes. */
export interface LoadedSystem {
  id: string;
  name: string;
  supportedVersions: string;
  connection: 'jolokia-seeds' | 'bootstrap' | 'management-api';
}

export type SecurityProtocol = 'PLAINTEXT' | 'SSL' | 'SASL_PLAINTEXT' | 'SASL_SSL';
export type SaslMechanism = 'PLAIN' | 'SCRAM-SHA-256' | 'SCRAM-SHA-512' | 'OAUTHBEARER';

export type RegisterClusterRequest = Schemas['RegisterClusterRequest'];
export type UpdateClusterRequest = Schemas['UpdateClusterRequest'];
export type ArtemisConnection = Schemas['ArtemisConnection'];
export type KafkaConnection = Schemas['KafkaConnection'];
export type RabbitMqConnection = Schemas['RabbitMqConnection'];
export type RabbitMqConnectionUpdate = Schemas['RabbitMqConnectionUpdate'];
export type RabbitMqConnectionDetail = Schemas['RabbitMqConnectionDetail'];
export type ActiveMqConnection = Schemas['ActiveMqConnection'];
export type ActiveMqConnectionUpdate = Schemas['ActiveMqConnectionUpdate'];
export type ActiveMqConnectionDetail = Schemas['ActiveMqConnectionDetail'];
export type EndpointReach = Schemas['EndpointReach'];
export type ArtemisConnectionUpdate = Schemas['ArtemisConnectionUpdate'];

/** String enums the backend serialises as bare strings; narrowed here for the UI. */
export type CapabilityStatus = 'AVAILABLE' | 'UNAVAILABLE' | 'UNKNOWN';
export type SplitBrain = 'NONE' | 'SUSPECTED' | 'CRITICAL';
export type HealthLevel = 'OK' | 'DEGRADED' | 'CRITICAL' | 'UNKNOWN';

export const keys = {
  all: ['clusters'] as const,
  detail: (id: string) => clusterKey(id),
  environments: ['environments'] as const,
  health: (id: string) => clusterKey(id, 'health'),
  topology: (id: string) => clusterKey(id, 'topology'),
  topologyGraph: (id: string) => clusterKey(id, 'topology', 'graph'),
};

export function useClusters(): UseQueryResult<ClusterSummary[], ApiError> {
  return useQuery({
    queryKey: keys.all,
    queryFn: () => requestAll<ClusterSummary>('/clusters'),
    refetchInterval: 5_000,
  });
}

/** One cluster's detail: read by the cluster's layout and prefetched when the switcher's cursor reaches the cluster. */
export function clusterOptions(id: string) {
  return queryOptions<ClusterDetail, ApiError>({
    queryKey: keys.detail(id),
    queryFn: () => request<ClusterDetail>(`/clusters/${id}`),
    refetchInterval: 5_000,
  });
}

export function useCluster(id: string | null): UseQueryResult<ClusterDetail, ApiError> {
  return useQuery({
    ...clusterOptions(id ?? ''),
    queryKey: id ? keys.detail(id) : ['clusters', 'none'],
    enabled: id !== null,
  });
}

export function useTopology(id: string): UseQueryResult<TopologyView, ApiError> {
  return useQuery({
    queryKey: keys.topology(id),
    queryFn: () => request<TopologyView>(`/clusters/${id}/topology`),
    refetchInterval: 5_000,
  });
}

/** The neutral topology of a cluster of any system, derived once on the server. */
export function useTopologyGraph(id: string, enabled = true): UseQueryResult<TopologyGraph, ApiError> {
  return useQuery({
    queryKey: keys.topologyGraph(id),
    queryFn: () => request<TopologyGraph>(`/clusters/${id}/topology/graph`),
    enabled,
    // The stream refreshes it when a node or a line changes; Kafka cannot signal a copy moving in or out of sync, so a
    // slow read backs it up, only while the tab is visible (TanStack's default). A tab that returns, or a connection that
    // returns, reads at once.
    refetchInterval: 60_000,
    refetchOnWindowFocus: true,
    refetchOnReconnect: true,
  });
}

export function useHealth(id: string): UseQueryResult<HealthView, ApiError> {
  return useQuery({
    queryKey: keys.health(id),
    queryFn: () => request<HealthView>(`/clusters/${id}/health`),
    refetchInterval: 5_000,
  });
}

/** The broker systems Rahdar loads, for the registration page's choice. */
export function useSystems(): UseQueryResult<LoadedSystem[], ApiError> {
  return useQuery({
    queryKey: ['systems'],
    queryFn: () => request<PagedView<LoadedSystem>>('/systems').then((page) => page.data),
    staleTime: Infinity,
  });
}

export function useCheckConnection() {
  return useMutation<ConnectionCheck, ApiError, RegisterClusterRequest>({
    mutationFn: (body) =>
      request('/clusters?dryRun=true', {
        method: 'POST',
        body: JSON.stringify(body),
      }),
  });
}

/**
 * The problem a connection check or a registration answers when its brokers already belong to a
 * registered cluster (ADR-0167), or null for any other error. It names that cluster when the operator
 * may see it.
 */
export function alreadyRegistered(error: unknown): ProblemDetail | null {
  return error instanceof ApiError && error.type.endsWith('/cluster-already-registered')
    ? (error.problem as ProblemDetail)
    : null;
}

export function useRegisterCluster() {
  const qc = useQueryClient();
  return useMutation<ClusterDetail, ApiError, RegisterClusterRequest>({
    mutationFn: (body) => request('/clusters', { method: 'POST', body: JSON.stringify(body) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.all }),
  });
}

/** A check asked for again this soon answers with the assessment the one before it made. */
const JUST_CHECKED_MS = 15_000;

/** What came of a check: whether the brokers answered it, and the assessment the ledger then held. */
export interface CheckOutcome {
  answered: boolean;
  assessedAt: string | null;
}

/**
 * Has the brokers read again and the cluster assessed at once, after something changed on the broker (ADR-0291). It is
 * given the assessment on screen: a ledger that is still that one, or is stale, was not checked.
 */
export function useCheckFeatures(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<CheckOutcome, ApiError, string | null>({
    mutationFn: async (before) => {
      const ledger = await request<ClusterFeaturesView>(`/clusters/${clusterId}/features/check`, { method: 'POST' });
      const assessedAt = ledger.assessedAt ?? null;
      const moved = assessedAt !== before;
      const recent = assessedAt !== null && Date.now() - Date.parse(assessedAt) < JUST_CHECKED_MS;
      return { answered: !ledger.stale && (moved || recent), assessedAt };
    },
    onSuccess: () => qc.invalidateQueries({ queryKey: clusterKey(clusterId) }),
  });
}

export function useOverrideNodeUrl(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<NodeEndpointView, ApiError, { nodeId: string; jolokiaUrl?: string; coreUrl?: string }>({
    mutationFn: ({ nodeId, jolokiaUrl, coreUrl }) =>
      request(`/clusters/${clusterId}/nodes/${nodeId}`, {
        method: 'PATCH',
        body: JSON.stringify({ jolokiaUrl, coreUrl }),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.detail(clusterId) }),
  });
}

export function useDeleteCluster() {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (id) => request(`/clusters/${id}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.all }),
  });
}

/** Checks an edited connection node by node; nothing is saved. */
export function useCheckConnectionEdit(clusterId: string) {
  return useMutation<ConnectionCheck, ApiError, UpdateClusterRequest>({
    mutationFn: (body) =>
      request(`/clusters/${clusterId}?dryRun=true`, { method: 'PATCH', body: JSON.stringify(body) }),
  });
}

/** Saves an edited connection; Rahdar rediscovers the nodes at once. */
export function useUpdateConnection(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<ClusterConnectionView, ApiError, UpdateClusterRequest>({
    mutationFn: (body) => request(`/clusters/${clusterId}`, { method: 'PATCH', body: JSON.stringify(body) }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.all }),
  });
}

/** Environments name and group clusters; someone without `environment:read` (a team member) gets none, and no refused request. */
export function useEnvironments(): UseQueryResult<EnvironmentView[], ApiError> {
  const { can } = useCan();
  return useQuery({
    queryKey: keys.environments,
    queryFn: () => requestAll<EnvironmentView>('/environments'),
    enabled: can('environment:read'),
  });
}

export function useCreateEnvironment() {
  const qc = useQueryClient();
  return useMutation<EnvironmentView, ApiError, EnvironmentRequest>({
    mutationFn: (body) =>
      request<EnvironmentView>('/environments', {
        method: 'POST',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.environments }),
  });
}

export function useUpdateEnvironment() {
  const qc = useQueryClient();
  return useMutation<EnvironmentView, ApiError, { environmentId: string; body: EnvironmentRequest }>({
    mutationFn: ({ environmentId, body }) =>
      request<EnvironmentView>(`/environments/${environmentId}`, {
        method: 'PUT',
        body: JSON.stringify(body),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.environments }),
  });
}

export function useDeleteEnvironment() {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string>({
    mutationFn: (environmentId) => request<void>(`/environments/${environmentId}`, { method: 'DELETE' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.environments }),
  });
}

export function useAssignClusterEnvironment(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<void, ApiError, string | null>({
    mutationFn: (environmentId) =>
      request<void>(`/clusters/${clusterId}/environment`, {
        method: 'PUT',
        body: JSON.stringify({ environmentId }),
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.all }),
  });
}

/**
 * Builders for the ids of a subscription or a destination named only by its name (a URL param, a picker),
 * with the kind the cluster's system gives each role. They throw until the cluster has loaded.
 */
export function useRoleIds(clusterId: string) {
  const kinds = useCluster(clusterId === '' ? null : clusterId).data?.kinds;
  return useMemo(
    () => ({
      subscription: (name: string) => subscriptionId(kinds, name),
      destination: (name: string) => destinationId(kinds, name),
      loaded: kinds !== undefined,
    }),
    [kinds],
  );
}
