import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query';

import { ApiError, clusterKey, request } from '../../kernel/api/request.ts';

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

export interface ConnectorRow {
  name: string;
  type: string;
  plugin: string;
  state: string;
  worker: string | null;
  tasksTotal: number;
  tasksRunning: number;
  tasksFailed: number;
  /** What failed, in the worker's words; null when nothing did. */
  error: string | null;
}

export interface ConnectorList {
  /** False when the Connect cluster did not answer: the rows are then absent, not empty. */
  reachable: boolean;
  reason: string | null;
  lastSeenAt: string | null;
  items: ConnectorRow[];
  truncated: boolean;
  shown: number;
}

export interface ConnectorTask {
  id: number;
  state: string;
  worker: string | null;
  trace: string | null;
}

export interface ConnectorSetting {
  key: string;
  /** Null for a masked value: the value is never sent. */
  value: string | null;
  masked: boolean;
  reference: boolean;
}

export interface ConnectorDetail extends ConnectorRow {
  trace: string | null;
  traceTruncated: boolean;
  tasks: ConnectorTask[];
  config: ConnectorSetting[];
  topics: string[];
  topicsNote: string | null;
}

export interface ConnectPlugin {
  class: string;
  type: string;
  version: string | null;
}

export interface ConnectorFilter {
  state?: string;
  q?: string;
}

export interface SettingChange {
  key: string;
  before: string | null;
  after: string | null;
  /** A secret: `before` and `after` read set, changed or unchanged, never the value. */
  masked: boolean;
  change: 'ADDED' | 'REMOVED' | 'CHANGED' | 'UNCHANGED';
}

export interface ConnectorPreview {
  action: string;
  connector: string;
  changes: SettingChange[];
  errors: { key: string; message: string }[];
  valid: boolean;
  /** The tasks the action touches; their shape is the server's, so it is not read here. */
  tasks?: unknown;
  topics: string[];
  words: string;
  destructive: boolean;
  etag: string;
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

export function useConnectPlugins(clusterId: string, enabled: boolean): UseQueryResult<ConnectPlugin[], ApiError> {
  return useQuery({
    queryKey: connectKeys.plugins(clusterId),
    queryFn: () => request<ConnectPlugin[]>(`${root(clusterId)}/plugins`),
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
  return useMutation<unknown, ApiError, { op: ConnectorOp; etag: string }>({
    mutationFn: ({ op, etag }) => {
      const { path, body } = target(clusterId, op);
      return request(`${path}:apply`, { method: 'POST', body: JSON.stringify({ ...body, etag }) });
    },
    onSuccess: () => qc.invalidateQueries({ queryKey: connectKeys.all(clusterId) }),
  });
}

/** Whether a setting key is one a person would keep secret: the same names the server masks by, so the field is a password input. */
export const SECRET_KEY = /password|passwd|secret|token|credential|jaas|api\.key|access\.key|private\.key|secret\.key/i;

/** The action as the title of its review and the label of its hold: "Create connector x", "Pause connector x". */
export function opTitle(op: ConnectorOp): string {
  if (op.kind === 'create') return `Create connector ${op.name}`;
  if (op.kind === 'config') return `Change the settings of ${op.name}`;
  if (op.action === 'restart' && op.onlyFailed) return `Restart the failed tasks of ${op.name}`;
  return `${op.action[0].toUpperCase()}${op.action.slice(1)} connector ${op.name}`;
}
