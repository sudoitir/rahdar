import type { DiagramEdge, DiagramNode } from '../diagram.ts';
import type { GateVerdict } from '../permissionGate.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import type { Measure } from '../graph/measureWords.ts';

/** Fixtures for the design-system page: plain data, so no part is shown with an API call behind it. */

export interface Queue {
  name: string;
  address: string;
  state: string;
  depth: number;
  updated: string;
}

export const QUEUES: Queue[] = [
  { name: 'ORDERS', address: 'orders.eu-west', state: 'Running', depth: 12400, updated: '2026-12-06T09:12:00Z' },
  { name: 'SHIPMENTS', address: 'shipments.eu-west', state: 'Running', depth: 0, updated: '2026-12-06T09:11:00Z' },
  { name: 'ORDERS.DLQ', address: 'orders.dlq', state: 'Degraded', depth: 431, updated: '2026-12-06T09:10:00Z' },
  { name: 'PAYMENTS', address: 'payments.eu-west', state: 'Paused', depth: 87, updated: '2026-12-06T08:55:00Z' },
];

export const BLOCKED: Extract<GateVerdict, { kind: 'blocked' }> = {
  kind: 'blocked',
  reason: 'This connection cannot change settings: the management role is read-only.',
};

export const CAPABILITY_SNIPPET = '<role name="operators" manage="true"/>';

type Outcome = components['schemas']['LifecycleOutcomeView'];

const base = { cap: 100000, overCap: false, identityBasis: 'INCARNATION' as const };

export const PREVIEW: Outcome = {
  ...base,
  dryRun: true,
  partial: false,
  totalAffected: 12400,
  nodes: [
    { nodeId: 'n1', nodeName: 'broker-1', status: 'WOULD_APPLY', affected: 7200 },
    { nodeId: 'n2', nodeName: 'broker-2', status: 'WOULD_APPLY', affected: 5200 },
  ],
};

export const APPLIED: Outcome = {
  ...PREVIEW,
  dryRun: false,
  nodes: PREVIEW.nodes.map((n) => ({ ...n, status: 'APPLIED' })),
};

export const PARTIAL: Outcome = {
  ...base,
  dryRun: false,
  partial: true,
  totalAffected: 7200,
  nodes: [
    { nodeId: 'n1', nodeName: 'broker-1', status: 'APPLIED', affected: 7200 },
    { nodeId: 'n2', nodeName: 'broker-2', status: 'FAILED', affected: 0, error: 'The node stopped answering.' },
  ],
};

export const FAILED: Outcome = {
  ...base,
  dryRun: false,
  partial: false,
  totalAffected: 0,
  nodes: [
    { nodeId: 'n1', nodeName: 'broker-1', status: 'FAILED', affected: 0, error: 'Connection refused.' },
    { nodeId: 'n2', nodeName: 'broker-2', status: 'SKIPPED_NOT_LIVE', affected: 0 },
  ],
};

export const DIAGRAM_NODES: DiagramNode[] = [
  { id: 'q', kind: 'Queue', label: 'orders' },
  { id: 'a', kind: 'Call a service', label: 'reserve', detail: 'inventory POST /reserve' },
  { id: 'b', kind: 'Call a service', label: 'charge', detail: 'payments POST /charge' },
  { id: 'u', kind: 'Undo', label: 'release' },
];

export const DIAGRAM_EDGES: DiagramEdge[] = [
  { id: 'q-a', source: 'q', target: 'a' },
  { id: 'a-b', source: 'a', target: 'b' },
  { id: 'a-u', source: 'a', target: 'u', label: 'undo 1', dashed: true },
];

type TopologyNode = components['schemas']['TopologyNode'];

/** A figure of a node, with the fields a real read always has. */
export function graphMeasure(over: Partial<Measure> & Pick<Measure, 'key' | 'label'>): Measure {
  return { value: null, limit: null, limitKind: 'ceiling', unit: 'count', atLeast: false, reason: null, ...over };
}

/** A node of the topology, with the fields a real read always has. */
export function graphNode(over: Partial<TopologyNode> & Pick<TopologyNode, 'id' | 'name'>): TopologyNode {
  return {
    kind: 'broker',
    role: 'Broker',
    groupIds: [],
    mark: null,
    tone: 'ok',
    state: 'Serving',
    reason: null,
    measures: [graphMeasure({ key: 'disk', label: 'Disk used', value: 0.42, unit: 'ratio' })],
    facts: [],
    links: [],
    actions: [],
    endpointIds: [],
    ...over,
  };
}
