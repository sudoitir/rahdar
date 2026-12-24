import { http, HttpResponse } from 'msw';

import { ledger } from '../../test/features.ts';
import type { Finding, LogTransferRunView, TransferRunView } from './api.ts';
import { paged } from '../../kernel/api/paging.ts';

/** Test fixtures for the transfer screens. Placeholder names only. */

const SYSTEM = { id: 'artemis', name: 'Artemis' };

const KINDS = [
  { id: 'artemis.queue', resourceClass: 'SUBSCRIPTION', label: 'Queue', verbs: ['move-messages', 'retry-messages'] },
  { id: 'artemis.address', resourceClass: 'DESTINATION', label: 'Address', verbs: [] },
];

export const AVAILABLE = { status: 'AVAILABLE', reason: 'ok', brokerXmlSnippet: null };

export function endpoint(id: string, name: string, over: Record<string, unknown> = {}) {
  return {
    id,
    name,
    artemisNodeId: id,
    jolokiaUrl: `http://${name}:8161/console/jolokia`,
    coreUrl: `tcp://${name}:61616`,
    haRole: 'PRIMARY',
    state: 'LIVE',
    active: true,
    replicaSync: null,
    version: '2.57.0',
    versionSupport: 'SUPPORTED',
    lastError: null,
    lastSeenAt: null,
    urlSource: null,
    urlProblem: null,
    coreUrlManual: false,
    manageable: true,
    ...over,
  };
}

/** Two live primaries, plus a backup that must be listed and unchoosable. */
export function topology(clusterId: string) {
  return {
    clusterId,
    nodes: [
      { artemisNodeId: 'n1', splitBrain: 'NONE', replicationBehind: false, endpoints: [endpoint('n1', 'node-a')] },
      { artemisNodeId: 'n2', splitBrain: 'NONE', replicationBehind: false, endpoints: [endpoint('n2', 'node-b')] },
      {
        artemisNodeId: 'n3',
        splitBrain: 'NONE',
        replicationBehind: false,
        endpoints: [endpoint('n3', 'node-b-backup', { haRole: 'BACKUP', active: false, state: 'BACKUP' })],
      },
    ],
  };
}

export function clusterHandlers(
  topologyOf: (clusterId: string) => ReturnType<typeof topology> = topology,
  features: Parameters<typeof ledger>[0] = {},
) {
  const detail = (id: string, name: string) => ({
    id,
    name,
    description: null,
    topology: topologyOf(id),
    system: SYSTEM,
    kinds: KINDS,
    features: ledger(features),
    health: { level: 'OK', reasons: [] },
    environmentId: null,
  });
  return [
    http.get('*/api/v1/clusters/c1', () => HttpResponse.json(detail('c1', 'primary'))),
    http.get('*/api/v1/clusters/c2', () => HttpResponse.json(detail('c2', 'dr-site'))),
    http.get('*/api/v1/clusters', () =>
      HttpResponse.json(
        paged([
          {
            id: 'c1',
            name: 'primary',
            nodeCount: 2,
            updatedAt: '2026-09-21T10:00:00Z',
            environmentId: null,
            features: {},
          },
          {
            id: 'c2',
            name: 'dr-site',
            nodeCount: 2,
            updatedAt: '2026-09-21T10:00:00Z',
            environmentId: null,
            features: {},
          },
        ]),
      ),
    ),
    http.get('*/api/v1/clusters/:id/subscriptions', () => HttpResponse.json({ items: [], total: 0 })),
  ];
}

export function meHandler(permissions: string[] = ['*']) {
  return http.get('*/api/v1/auth/me', () =>
    HttpResponse.json({
      id: 'u1',
      username: 'admin',
      mustChangePassword: false,
      grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }],
    }),
  );
}

export const END = (clusterId: string, nodeId: string, nodeName: string, subscription: string) => ({
  clusterId,
  nodeId,
  nodeName,
  subscription: `artemis.queue/${subscription}`,
  destination: `artemis.address/${subscription}`,
});

export function run(over: Partial<TransferRunView> = {}): TransferRunView {
  return {
    id: 'r1',
    engine: 'RELAY',
    mode: 'MOVE',
    state: 'PREVIEWED',
    source: END('c1', 'n1', 'node-a', 'orders'),
    target: END('c2', 'n1', 'node-a', 'orders'),
    sameNode: false,
    selection: { kind: 'ALL', ids: null, filter: null },
    t0: '2026-09-21T10:00:00Z',
    planHash: 'h1',
    username: 'admin',
    createdAt: '2026-09-21T10:00:00Z',
    expiresAt: '2026-09-21T10:10:00Z',
    startedAt: null,
    updatedAt: null,
    finishedAt: null,
    estimate: 1200,
    estimateBytes: 84_000_000,
    staged: 0,
    held: 0,
    delivered: 0,
    notTransferred: 0,
    expired: 0,
    returned: 0,
    bytes: 0,
    messagesPerSecond: null,
    stagingQueue: null,
    findings: [],
    notes: [],
    cap: 10_000,
    overCap: false,
    overrideCap: false,
    resumable: false,
    returnable: false,
    auditEventId: 7,
    targetAuditEventId: 8,
    lastError: null,
    errorSnippet: null,
    notTransferredUnknown: null,
    ...over,
  };
}

/** A copy of a log's records from one topic to another cluster's topic, running with nothing in doubt. */
export function logRun(over: Partial<LogTransferRunView> = {}): LogTransferRunView {
  return {
    id: 'r1',
    engine: 'LOG',
    purpose: 'COPY',
    state: 'RUNNING',
    source: { clusterId: 'c1', clusterName: 'primary', topic: 'kafka.topic/orders' },
    target: { clusterId: 'c2', clusterName: 'dr-site', topic: 'kafka.topic/orders-copy' },
    targets: [{ topic: 'kafka.topic/orders-copy', count: 1000, resolution: 'HEADER' }],
    unresolved: 0,
    headersOnly: 0,
    estimate: 1000,
    estimateBytes: 4096,
    partitionRule: 'KEEP',
    partitionRuleWords: 'Keeps partitions: both topics have 2.',
    spans: [
      { partition: 0, from: 0, until: 500 },
      { partition: 1, from: 0, until: 500 },
    ],
    planHash: 'hash-1',
    createdAt: '2026-12-05T10:00:00Z',
    expiresAt: '2026-12-05T10:30:00Z',
    findings: [],
    progress: [
      { partition: 0, next: 300, until: 500, copied: 300, missing: 0, targetEndBefore: 10, targetEndAfter: 310 },
      { partition: 1, next: 120, until: 500, copied: 120, missing: 0, targetEndBefore: 0, targetEndAfter: null },
    ],
    copied: 420,
    missing: 0,
    inDoubt: 0,
    resumable: false,
    returnable: false,
    returnableReason: 'A copy on a log cannot be returned: the target keeps its records.',
    auditEventId: null,
    targetAuditEventId: null,
    lastError: null,
    stale: false,
    startedAt: '2026-12-05T10:01:00Z',
    finishedAt: null,
    username: 'admin',
    ...over,
  };
}

export const finding = (kind: Finding['kind'], code: string, words: string, snippet?: string): Finding => ({
  kind,
  code,
  words,
  snippet: snippet ?? null,
});

export const problem = (status: number, type: string, title: string, detail: string) =>
  HttpResponse.json({ type: `https://rahdar.dev/problems/${type}`, title, status, detail }, { status });

export function previewHandler(body: TransferRunView, bodies: unknown[] = []) {
  return http.post('*/api/v1/clusters/c1/transfers/preview', async ({ request }) => {
    bodies.push(await request.json());
    return HttpResponse.json(body, { status: 201 });
  });
}
