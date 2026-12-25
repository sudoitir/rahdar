import type { components } from '../../kernel/api/schema.d.ts';
import { Refusal } from './refusal.ts';

/** What the server would answer about one Kafka Connect connector, with a password inside one of its settings. */
type S = components['schemas'];

export const CONNECTOR = 'orders-to-warehouse';
const URL_SHOWN = 'jdbc:postgresql://warehouse.example.com:5432/orders?user=loader&password=[redacted]&ssl=true';

const plain = (key: string, value: string): S['ConnectConfigEntry'] => ({
  key,
  value,
  masked: false,
  reference: false,
});
const hidden = (key: string, value: string | null): S['ConnectConfigEntry'] => ({
  key,
  value,
  masked: true,
  reference: false,
});

const RUNNING = [0, 1].map((id) => ({ id, state: 'running', worker: `connect-${id + 1}:8083`, trace: null }));

const DETAIL: S['ConnectorDetail'] = {
  name: CONNECTOR,
  type: 'sink',
  plugin: 'io.example.jdbc.JdbcSinkConnector',
  state: 'running',
  worker: 'connect-1:8083',
  tasksTotal: 2,
  tasksRunning: 2,
  tasksFailed: 0,
  error: null,
  trace: null,
  traceTruncated: false,
  tasks: RUNNING,
  config: [
    hidden('connection.password', null),
    hidden('connection.url', URL_SHOWN),
    plain('connector.class', 'io.example.jdbc.JdbcSinkConnector'),
    plain('name', CONNECTOR),
    plain('tasks.max', '2'),
    plain('topics', 'orders'),
  ],
  topics: ['orders'],
  topicsNote: null,
  etag: '5f1c0a9be7d24368a1b0c9d8e7f60512',
};

const PREVIEW: S['ConnectorPreviewView'] = {
  action: 'update',
  connector: CONNECTOR,
  changes: [
    { key: 'connection.url', before: URL_SHOWN, after: 'a new value, not shown', masked: true, change: 'changed' },
    { key: 'tasks.max', before: '2', after: '4', masked: false, change: 'changed' },
  ],
  errors: [],
  valid: true,
  tasks: RUNNING,
  topics: [],
  words: ["Restarts the connector's 2 tasks with the new settings.", 'Changes 2 settings.'],
  destructive: true,
  etag: DETAIL.etag,
};

export function connectorsAnswer(method: string, url: URL): unknown {
  const path = url.pathname.split('/kafka/connect/')[1];
  if (method === 'GET') {
    if (path === 'plugins') return { data: [{ class: DETAIL.plugin, type: 'sink', version: '10.8.0' }] };
    if (path === `connectors/${CONNECTOR}`) return DETAIL;
    if (path === 'connectors') {
      const row = { ...DETAIL, tasks: undefined, config: undefined, topics: undefined, etag: undefined };
      return { reachable: true, reason: null, lastSeenAt: null, data: [row], truncated: false, shown: 1 };
    }
    return undefined;
  }
  if (path === `connectors/${CONNECTOR}/config:preview`) return PREVIEW;
  if (path === 'connectors:preview') {
    return new Refusal(422, {
      type: 'about:blank',
      title: 'The connector settings are not valid',
      status: 422,
      detail: 'The value of connection.url is hidden or missing. Send the whole value.',
    });
  }
  return undefined;
}
