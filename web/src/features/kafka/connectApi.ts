import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';

import type { PagedView } from '../../kernel/api/paging.ts';
import { ApiError, clusterKey, request } from '../../kernel/api/request.ts';
import type { components } from '../../kernel/api/schema.d.ts';

type Schemas = components['schemas'];

const root = (clusterId: string) => `/clusters/${clusterId}/kafka/connect`;
const seg = encodeURIComponent;

export const connectKeys = {
  all: (c: string) => clusterKey(c, 'kafka', 'connect'),
  list: (c: string, f: ConnectorFilter) => clusterKey(c, 'kafka', 'connect', 'connectors', f),
  one: (c: string, name: string) => clusterKey(c, 'kafka', 'connect', 'connector', name),
  plugins: (c: string) => clusterKey(c, 'kafka', 'connect', 'plugins'),
};

export const CONNECTOR_STATES = [
  'RUNNING',
  'PAUSED',
  'FAILED',
  'UNASSIGNED',
  'STOPPED',
  'RESTARTING',
  'UNKNOWN',
] as const;

export type ConnectorRow = Schemas['ConnectorRow'];
export type ConnectorList = Schemas['ConnectorList'];
export type ConnectorTask = Schemas['TaskView'];
export type ConnectorSetting = Schemas['ConnectConfigEntry'];
export type ConnectorDetail = Schemas['ConnectorDetail'];
export type ConnectorActionResult = Schemas['ConnectorActionResult'];
export type ConnectPlugin = Schemas['ConnectPluginView'];
export type SettingChange = Schemas['ConnectorChangeRow'];
export type ConnectorPreview = Schemas['ConnectorPreviewView'];

export interface ConnectorFilter {
  state?: string;
  q?: string;
}

/** What an operator asks of a connector. Every one is previewed, then applied with the preview's etag. */
export type ConnectorOp =
  | { kind: 'create'; name: string; config: Record<string, string> }
  | { kind: 'config'; name: string; set: Record<string, string>; remove: string[] }
  | {
      kind: 'control';
      name: string;
      action: 'pause' | 'resume' | 'restart' | 'delete';
      includeTasks?: boolean;
      onlyFailed?: boolean;
    };

function target(clusterId: string, op: ConnectorOp): { path: string; body: Record<string, unknown> } {
  const base = root(clusterId);
  if (op.kind === 'create') return { path: `${base}/connectors`, body: { name: op.name, config: op.config } };
  if (op.kind === 'config') {
    return { path: `${base}/connectors/${seg(op.name)}/config`, body: { set: op.set, remove: op.remove } };
  }
  const { name, action, includeTasks, onlyFailed } = op;
  return { path: `${base}/connectors/${seg(name)}`, body: { action, includeTasks, onlyFailed } };
}

export function useConnectors(clusterId: string, filter: ConnectorFilter): UseQueryResult<ConnectorList, ApiError> {
  return useQuery({
    queryKey: connectKeys.list(clusterId, filter),
    queryFn: () => {
      const sp = new URLSearchParams();
      if (filter.state) sp.set('state', filter.state);
      if (filter.q) sp.set('q', filter.q);
      const query = sp.toString();
      return request<ConnectorList>(`${root(clusterId)}/connectors${query ? `?${query}` : ''}`);
    },
    refetchInterval: 15_000,
  });
}

export function useConnector(clusterId: string, name: string): UseQueryResult<ConnectorDetail, ApiError> {
  return useQuery({
    queryKey: connectKeys.one(clusterId, name),
    queryFn: () => request<ConnectorDetail>(`${root(clusterId)}/connectors/${seg(name)}`),
    refetchInterval: 15_000,
  });
}

export function useConnectPlugins(
  clusterId: string,
  enabled: boolean,
): UseQueryResult<PagedView<Schemas['ConnectPluginView']>, ApiError> {
  return useQuery({
    queryKey: connectKeys.plugins(clusterId),
    queryFn: () => request<PagedView<Schemas['ConnectPluginView']>>(`${root(clusterId)}/plugins`),
    enabled,
  });
}

export function usePreviewConnector(clusterId: string) {
  return useMutation<ConnectorPreview, ApiError, ConnectorOp>({
    mutationFn: (op) => {
      const { path, body } = target(clusterId, op);
      return request(`${path}:preview`, { method: 'POST', body: JSON.stringify(body) });
    },
  });
}

export function useApplyConnector(clusterId: string) {
  const qc = useQueryClient();
  return useMutation<Schemas['ConnectorActionResult'], ApiError, { op: ConnectorOp; etag: string }>({
    mutationFn: ({ op, etag }) => {
      const { path, body } = target(clusterId, op);
      return request(`${path}:apply`, { method: 'POST', body: JSON.stringify({ ...body, etag }) });
    },
    onSuccess: () => qc.invalidateQueries({ queryKey: connectKeys.all(clusterId) }),
  });
}

/** Whether a setting key is one a person would keep secret: the same names the server masks by, so the field is a password input. */
export const SECRET_KEY =
  /password|passwd|pwd|authorization|secret|token|credential|jaas|api\.key|access\.key|private\.key|secret\.key/i;

/** The action as the title of its review and the label of its hold: "Create connector x", "Pause connector x". */
export function opTitle(op: ConnectorOp): string {
  if (op.kind === 'create') return `Create connector ${op.name}`;
  if (op.kind === 'config') return `Change the settings of ${op.name}`;
  if (op.action === 'restart' && op.onlyFailed) return `Restart the failed tasks of ${op.name}`;
  return `${op.action[0].toUpperCase()}${op.action.slice(1)} connector ${op.name}`;
}
