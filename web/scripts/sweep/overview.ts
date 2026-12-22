/**
 * The cluster Overview of the seeded clusters, for the screenshot sweep (the cluster's own address, the first row of Observe).
 *
 * The live routes run against the clusters `scripts/qa-seed.sh` registers: the Artemis cluster (`:cluster`), the Kafka
 * cluster "events" (`:kafka`) and the RabbitMQ cluster "rabbit" (`:rabbit`). Nothing is stubbed: the page is read from the
 * live stack, and each route is captured as a plain page, then loading, error and empty from its `data` call (the
 * overview an endpoint answers when every section is unavailable, never `{}`).
 *
 * The states the stack cannot be put in are fixtures: the `/overview` request is answered with a typed
 * `ClusterOverviewView`, and the rest of the shell is live.
 *
 *   overview-fixture-degraded        degraded, with attention rows, notes and a firing alert
 *   overview-fixture-unreachable     no node answered: figures unavailable, the nodes' empty state
 *   overview-fixture-never-contacted not contacted yet, the connection action
 *   overview-fixture-partial         a source did not answer: its section says so, nothing reads as zero
 *   overview-fixture-withheld        alerts and names withheld, as the read-only account sees it
 *   overview-fixture-long            20 attention rows and "N more", 50 nodes and "N more", long subjects
 *   overview-fixture-classic         an ActiveMQ Classic cluster (the QA stack has no Classic broker)
 */
import type { Page } from '@playwright/test';

import type { components } from '../../src/kernel/api/schema';
import type { DataCall, RouteSpec } from './routes.ts';

type Overview = components['schemas']['ClusterOverviewView'];
type Figure = components['schemas']['OverviewFigure'];
type Source = components['schemas']['OverviewSourceStatus'];
type AttentionItem = components['schemas']['OverviewAttentionItem'];
type OverviewNode = components['schemas']['OverviewNode'];

const OVERVIEW_PATH = /\/api\/v1\/clusters\/[^/]+\/overview$/;
const CLUSTER_ID = '00000000-0000-4000-8000-000000000113';
const AS_OF = '2026-12-19T12:04:31Z';

const figure = (key: string, label: string, over: Partial<Figure> = {}): Figure => ({
  key,
  label,
  value: 0,
  of: null,
  unit: 'COUNT',
  accuracy: 'EXACT',
  atLeast: false,
  tone: 'OK',
  reason: null,
  path: null,
  ...over,
});

const sources = (...ids: string[]): Source[] =>
  ids.map((id) => ({ id, label: id, state: 'OK', reason: null, permission: null }));

const node = (i: number, over: Partial<OverviewNode> = {}): OverviewNode => ({
  id: 'n' + i,
  name: 'broker-' + i,
  role: 'Broker',
  tone: 'OK',
  state: 'Serving',
  version: '2.42.0',
  answered: true,
  ...over,
});

const rate = (): Overview['figures']['rate'] => ({
  state: 'OK',
  reason: null,
  windowSeconds: 3600,
  stepSeconds: 120,
  points: [
    { ts: '2026-12-19T11:20:00Z', value: 100 },
    { ts: '2026-12-19T11:40:00Z', value: 150 },
    { ts: '2026-12-19T12:02:00Z', value: 182.5 },
  ],
});

/** A healthy Artemis cluster of two nodes with nothing to report; a state overrides what it is about. */
function overviewOf(over: Partial<Overview> = {}): Overview {
  return {
    clusterId: CLUSTER_ID,
    system: { id: 'artemis', name: 'Artemis' },
    asOf: AS_OF,
    partial: false,
    partialReasons: [],
    health: {
      verdict: 'HEALTHY',
      level: 'OK',
      reachability: 'REACHABLE',
      nodes: { answered: 2, total: 2 },
      notes: [],
      notesTruncated: 0,
      credentialRejections: [],
      silentNodes: [],
    },
    attention: { state: 'OK', items: [], truncated: 0, sources: sources('system', 'alerts') },
    figures: {
      state: 'OK',
      shared: [
        figure('nodes', 'Nodes answered', { value: 2, of: 2, path: 'topology' }),
        figure('backlog', 'Messages waiting', { value: 12400, unit: 'MESSAGES', path: 'subscriptions' }),
        figure('in-flight', 'In flight', { value: 3, unit: 'MESSAGES', path: 'subscriptions' }),
        figure('consumers', 'Consumers', { value: 42, path: 'subscriptions' }),
        figure('rate', 'Messages added', { value: 182.5, unit: 'PER_SECOND', path: 'metrics' }),
        figure('dead-letters', 'Dead letters', { value: 0, path: 'dead-letters' }),
        figure('firing-alerts', 'Firing alerts', { value: 0, path: 'alerts' }),
      ],
      system: [figure('addresses', 'Addresses', { value: 14, path: 'topology' })],
      rate: rate(),
      arriving: { perSecond: 182.5, state: 'OK', reason: null, atLeast: false },
      leaving: { perSecond: 180, state: 'OK', reason: null, atLeast: false },
    },
    activity: { state: 'OK', items: [], sources: sources('changes', 'alerts', 'events') },
    nodes: {
      clusterWide: false,
      state: 'OK',
      items: [node(1, { name: 'primary', state: 'Serving' }), node(2, { name: 'backup', state: 'Standing by' })],
      truncated: 0,
    },
    ...over,
  };
}

const attention = (i: number, over: Partial<AttentionItem> = {}): AttentionItem => ({
  id: 'a' + i,
  source: 'alerts',
  sourceLabel: 'Alerts',
  severity: i % 3 === 0 ? 'CRITICAL' : 'WARNING',
  subject: 'orders.queue-' + i,
  words: 'Backlog above 10,000 messages for 15 minutes.',
  since: '2026-12-19T11:30:00Z',
  sinceKind: 'EXACT',
  path: 'subscriptions',
  ...over,
});

const UNAVAILABLE_FIGURES = (reason: string): Overview['figures'] => ({
  state: 'UNAVAILABLE',
  shared: [
    figure('nodes', 'Nodes answered', { accuracy: 'UNAVAILABLE', reason, tone: 'UNKNOWN', value: null }),
    figure('backlog', 'Messages waiting', { accuracy: 'UNAVAILABLE', reason, tone: 'UNKNOWN', value: null }),
    figure('in-flight', 'In flight', { accuracy: 'UNAVAILABLE', reason, tone: 'UNKNOWN', value: null }),
    figure('consumers', 'Consumers', { accuracy: 'UNAVAILABLE', reason, tone: 'UNKNOWN', value: null }),
    figure('rate', 'Messages added', { accuracy: 'UNAVAILABLE', reason, tone: 'UNKNOWN', value: null }),
    figure('dead-letters', 'Dead letters', { accuracy: 'UNAVAILABLE', reason, tone: 'UNKNOWN', value: null }),
    figure('firing-alerts', 'Firing alerts', { accuracy: 'UNAVAILABLE', reason, tone: 'UNKNOWN', value: null }),
  ],
  system: [],
  rate: { state: 'UNAVAILABLE', reason, windowSeconds: 3600, stepSeconds: 120, points: [] },
  arriving: { perSecond: null, state: 'UNAVAILABLE', reason, atLeast: false },
  leaving: { perSecond: null, state: 'UNAVAILABLE', reason, atLeast: false },
});

/** What the endpoint answers when nothing could be read: every section unavailable (the empty shape of the live routes). */
const ALL_UNAVAILABLE: Overview = overviewOf({
  partial: true,
  partialReasons: ['No node has answered yet.'],
  health: {
    verdict: 'NOT_CONTACTED',
    level: 'UNKNOWN',
    reachability: 'NEVER_CONTACTED',
    nodes: { answered: 0, total: 0 },
    notes: ['Rahdar has not reached this cluster since it was registered.'],
    notesTruncated: 0,
    action: { key: 'CONNECTION_SETTINGS', label: 'Check the connection settings', path: 'settings/connection' },
    credentialRejections: [],
    silentNodes: [],
  },
  attention: { state: 'UNAVAILABLE', items: [], truncated: 0, sources: [] },
  figures: UNAVAILABLE_FIGURES('No node has answered yet.'),
  activity: { state: 'UNAVAILABLE', items: [], sources: [] },
  nodes: { clusterWide: false, state: 'UNAVAILABLE', reason: 'No node has answered yet.', items: [], truncated: 0 },
});

const overviewCall = (cluster: string): DataCall => ({
  path: `/clusters/:${cluster}/overview`,
  empty: ALL_UNAVAILABLE,
});

/** The Overview is drawn: it has the list of what waits, which a spinner or a skeleton does not have. */
async function drawn(page: Page) {
  await page.getByRole('region', { name: /^(Largest backlogs|Also waiting)$/ }).waitFor({ timeout: 30_000 });
}

const live = (id: string, cluster: string): RouteSpec => ({
  area: 'overview',
  id,
  path: `/clusters/:${cluster}`,
  data: [overviewCall(cluster)],
  forbidden: true,
  ready: drawn,
});

export const OVERVIEW_ROUTES: RouteSpec[] = [
  live('overview-artemis', 'cluster'),
  live('overview-kafka', 'kafka'),
  live('overview-rabbitmq', 'rabbit'),
];

/* ------------------------------------------------------------------ built states, from typed fixtures */

const serve = (body: Overview) => async (page: Page) => {
  await page.route(
    (url) => OVERVIEW_PATH.test(url.pathname),
    (request) =>
      request.request().method() === 'GET'
        ? request.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
        : request.fallback(),
  );
};

const fixture = (id: string, body: Overview): RouteSpec => ({
  area: 'overview',
  id: 'overview-fixture-' + id,
  path: '/clusters/:cluster',
  stub: serve(body),
  ready: drawn,
});

const DEGRADED = overviewOf({
  health: {
    verdict: 'DEGRADED',
    level: 'DEGRADED',
    reachability: 'REACHABLE',
    nodes: { answered: 2, total: 2 },
    notes: ['The backup is not replicating: it is 4,200 messages behind.'],
    notesTruncated: 0,
    since: '2026-12-19T11:52:00Z',
    sinceKind: 'EXACT',
    action: { key: 'TOPOLOGY', label: 'Open Topology', path: 'topology' },
    credentialRejections: [],
    silentNodes: [],
  },
  attention: {
    state: 'OK',
    items: [
      attention(3, { subject: 'orders.created', words: 'Backlog above 10,000 messages for 15 minutes.' }),
      attention(1, {
        source: 'system',
        sourceLabel: 'Setup review',
        severity: 'WARNING',
        subject: 'Journal on a shared disk',
        words: 'The journal and the paging directory share one volume.',
        path: 'setup-review',
      }),
      attention(2, { severity: 'INFO', subject: 'billing.retry', words: 'No consumer for 20 minutes.' }),
    ],
    truncated: 0,
    sources: sources('system', 'alerts'),
  },
  figures: {
    ...overviewOf().figures,
    shared: overviewOf().figures.shared.map((f) =>
      f.key === 'firing-alerts' ? { ...f, value: 2, tone: 'WARN' } : f.key === 'backlog' ? { ...f, tone: 'WARN' } : f,
    ),
  },
  nodes: {
    clusterWide: false,
    state: 'OK',
    items: [
      node(1, { name: 'primary', state: 'Serving' }),
      node(2, {
        name: 'backup',
        state: 'Not replicating',
        tone: 'WARN',
        version: null,
        versionReason: 'The backup does not report its version.',
      }),
    ],
    truncated: 0,
  },
});

const UNREACHABLE = overviewOf({
  partial: true,
  health: {
    verdict: 'UNREACHABLE',
    level: 'CRITICAL',
    reachability: 'UNREACHABLE',
    nodes: { answered: 0, total: 2 },
    notes: ['primary did not answer: connection refused.', 'backup did not answer: connection timed out.'],
    notesTruncated: 0,
    lastSeenAt: '2026-12-19T11:40:00Z',
    action: { key: 'TOPOLOGY', label: 'Open Topology', path: 'topology' },
    credentialRejections: [],
    silentNodes: [],
  },
  attention: {
    state: 'OK',
    items: [
      attention(1, { severity: 'CRITICAL', subject: 'Cluster', words: 'The cluster is unreachable.', path: 'alerts' }),
    ],
    truncated: 0,
    sources: sources('system', 'alerts'),
  },
  figures: {
    ...UNAVAILABLE_FIGURES('No node has answered, so nothing current can be read.'),
    // How many nodes answered is known even when none did: 0 of 2, as the server sends it.
    shared: UNAVAILABLE_FIGURES('No node has answered, so nothing current can be read.').shared.map((f) =>
      f.key === 'nodes' ? { ...f, accuracy: 'EXACT', reason: null, tone: 'DANGER', value: 0, of: 2 } : f,
    ),
  },
  nodes: {
    clusterWide: false,
    state: 'UNAVAILABLE',
    reason: 'No node answered, so their state is not current.',
    items: [
      node(1, { name: 'primary', state: 'Unknown', tone: 'UNKNOWN', answered: false, version: null }),
      node(2, { name: 'backup', state: 'Unknown', tone: 'UNKNOWN', answered: false, version: null }),
    ],
    truncated: 0,
  },
});

const PARTIAL = overviewOf({
  partial: true,
  partialReasons: ['Alerts did not answer within 1.5 s.', 'Broker events did not answer within 1.5 s.'],
  attention: {
    state: 'PARTIAL',
    items: [],
    truncated: 0,
    sources: [
      { id: 'system', label: 'Setup review', state: 'OK', reason: null, permission: null },
      {
        id: 'alerts',
        label: 'Alerts',
        state: 'UNAVAILABLE',
        reason: 'Alerts did not answer within 1.5 s.',
        permission: null,
      },
    ],
  },
  activity: {
    state: 'PARTIAL',
    items: [],
    sources: [
      { id: 'changes', label: 'Changes', state: 'OK', reason: null, permission: null },
      {
        id: 'events',
        label: 'Broker events',
        state: 'UNAVAILABLE',
        reason: 'Broker events did not answer within 1.5 s.',
        permission: null,
      },
    ],
  },
});

const WITHHELD = overviewOf({
  attention: {
    state: 'WITHHELD',
    items: [],
    truncated: 0,
    sources: [
      { id: 'system', label: 'Setup review', state: 'OK', reason: null, permission: null },
      {
        id: 'alerts',
        label: 'Alerts',
        state: 'WITHHELD',
        reason: 'Alerts need alert:read on this cluster.',
        permission: 'alert:read',
      },
    ],
  },
  figures: {
    ...overviewOf().figures,
    shared: overviewOf().figures.shared.map((f) =>
      f.key === 'firing-alerts'
        ? {
            ...f,
            value: null,
            accuracy: 'WITHHELD' as const,
            tone: 'UNKNOWN' as const,
            reason: 'Needs alert:read on this cluster.',
          }
        : f,
    ),
  },
  activity: {
    state: 'WITHHELD',
    items: [],
    sources: [
      {
        id: 'changes',
        label: 'Changes',
        state: 'WITHHELD',
        reason: 'Changes need cluster:read on this cluster.',
        permission: 'cluster:read',
      },
    ],
  },
  nodes: {
    clusterWide: false,
    state: 'WITHHELD',
    reason: 'Node names need cluster:read on this cluster.',
    items: [],
    truncated: 0,
  },
});

const LONG_SUBJECT =
  'orders.' + Array.from({ length: 12 }, (_, i) => 'segment-' + String(i + 1).padStart(2, '0')).join('.') + '.terminal';

const LONG = overviewOf({
  health: {
    verdict: 'DEGRADED',
    level: 'DEGRADED',
    reachability: 'PARTIAL',
    nodes: { answered: 49, total: 50 },
    // The one node that did not answer, then reasons about queues, long enough to wrap: the card holds six of ten.
    notes: [
      'broker-50 has not answered since 11:50, so its queues and consumers are missing from every figure on this page.',
      ...Array.from(
        { length: 5 },
        (_, i) =>
          'orders.queue-' +
          (i + 1) +
          ' has held more than 10,000 messages for 15 minutes while its consumers acknowledge fewer than they receive.',
      ),
    ],
    notesTruncated: 4,
    action: { key: 'TOPOLOGY', label: 'Open Topology', path: 'topology' },
    credentialRejections: [],
    silentNodes: [
      {
        id: '00000000-0000-4000-8000-000000000050',
        name: 'broker-50',
        state: 'NO_ANSWER',
        since: '2026-12-19T11:50:00Z',
        sinceKind: 'EXACT',
        reason: null,
        peers: [],
      },
    ],
  },
  attention: {
    state: 'OK',
    // Most severe first, as the server sorts them: seven critical items, then warnings past the twenty listed.
    items: Array.from({ length: 20 }, (_, i) =>
      attention(i + 1, {
        severity: i < 7 ? 'CRITICAL' : 'WARNING',
        ...(i % 4 === 0 ? { subject: LONG_SUBJECT } : {}),
      }),
    ),
    truncated: 37,
    sources: sources('system', 'alerts'),
  },
  figures: {
    ...overviewOf().figures,
    shared: overviewOf().figures.shared.map((f) => (f.key === 'nodes' ? { ...f, value: 49, of: 50, tone: 'WARN' } : f)),
  },
  // Fifty nodes as the health card counts them, the one that did not answer first, as the server sorts them.
  nodes: {
    clusterWide: false,
    state: 'OK',
    items: Array.from({ length: 50 }, (_, i) =>
      node(
        i + 1,
        i === 0
          ? { name: 'broker-50', state: 'Did not answer', tone: 'DANGER', answered: false, version: null }
          : i === 1
            ? { name: 'broker-with-a-very-long-name-' + LONG_SUBJECT.slice(0, 60) }
            : {},
      ),
    ),
    truncated: 0,
  },
});

const CLASSIC = overviewOf({
  system: { id: 'activemq', name: 'ActiveMQ Classic' },
  // One broker, counted alike by the health card, the figures and the node list.
  health: { ...overviewOf().health, nodes: { answered: 1, total: 1 } },
  figures: {
    ...overviewOf().figures,
    shared: overviewOf()
      .figures.shared.filter((f) => f.key !== 'dead-letters')
      .map((f) => (f.key === 'nodes' ? { ...f, value: 1, of: 1 } : f)),
    system: [
      figure('destinations', 'Destinations', { value: 31, path: 'topology' }),
      figure('store-usage', 'Store usage', { value: 0.42, unit: 'RATIO', path: 'topology' }),
    ],
  },
  nodes: {
    clusterWide: false,
    state: 'OK',
    items: [node(1, { name: 'classic-1', version: '6.1.4', state: 'Running' })],
    truncated: 0,
  },
});

export const OVERVIEW_FIXTURE_ROUTES: RouteSpec[] = [
  { ...fixture('degraded', DEGRADED) },
  fixture('unreachable', UNREACHABLE),
  fixture('never-contacted', ALL_UNAVAILABLE),
  fixture('partial', PARTIAL),
  fixture('withheld', WITHHELD),
  fixture('long', LONG),
  fixture('classic', CLASSIC),
];
