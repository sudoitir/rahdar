/**
 * The Dashboard's states for the screenshot sweep. Each scene answers the overview and the history with a stated
 * body, on the real page, so a state the seed does not reach (a critical cluster, 212 clusters, a failed history) is
 * captured in every width and scheme. The loading, error and empty states of the overview come from the route's
 * `data` calls, as everywhere else.
 */
import type { Page } from '@playwright/test';

import { CLUSTERS } from '../estate.ts';
import type { DataCall, Scene } from './routes.ts';

type Json = Record<string, unknown>;

const id = (n: number) => `00000000-0000-0000-0000-${String(n).padStart(12, '0')}`;
const measure = (value: number | null, accuracy = 'EXACT', reason: string | null = null) => ({
  value,
  accuracy,
  reason,
});
const MINUTE = 60_000;
const NOW = () => Math.floor(Date.now() / MINUTE) * MINUTE;

const SYSTEMS: Record<string, string> = {
  artemis: 'Apache ActiveMQ Artemis',
  kafka: 'Apache Kafka',
  rabbitmq: 'RabbitMQ',
};

function rate(state = 'OK', reason: string | null = null) {
  const end = NOW();
  const points =
    state === 'OK'
      ? Array.from({ length: 12 }, (_, i) => ({
          ts: new Date(end - (12 - i) * 5 * MINUTE).toISOString(),
          value: 40 + ((i * 7) % 19),
        }))
      : [];
  return { state, reason, windowSeconds: 3600, stepSeconds: 300, points };
}

const flow = (perSecond: number | null) => ({
  perSecond,
  state: perSecond === null ? 'NOT_REPORTED' : 'OK',
  reason: perSecond === null ? 'Apache Kafka does not report it.' : null,
  atLeast: false,
});

function cluster(n: number, name: string, system: string, over: Json = {}): Json {
  const kafka = system === 'kafka';
  return {
    id: id(n),
    name,
    environmentId: id(900 + (n % 2)),
    health: 'OK',
    healthCause: null,
    healthNotes: [],
    healthNotesTruncated: 0,
    reachability: 'REACHABLE',
    lastSeenAt: new Date().toISOString(),
    freshness: { asOf: new Date().toISOString(), state: 'LIVE', reason: null },
    nodes: { total: 3, reachable: 3 },
    backlog: kafka ? measure(52_000 + n * 91, 'ESTIMATE', 'Kafka reports lag.') : measure(1_200 + n * 37),
    inFlight: kafka ? measure(null, 'UNAVAILABLE', 'Not reported by Apache Kafka.') : measure(80 + n),
    consumers: 5 + (n % 9),
    subscriptions: 4,
    rate: kafka ? rate('NOT_REPORTED', 'Apache Kafka does not report messages added.') : rate(),
    deadLetters: kafka
      ? { state: 'NOT_APPLICABLE', count: null, reason: 'Kafka has no dead-letter destinations.' }
      : { state: 'OK', count: 0, reason: null },
    firingAlerts: 0,
    needsAttention: (over.health ?? 'OK') !== 'OK' || over.reachability === 'UNREACHABLE',
    arriving: flow(kafka ? null : 42),
    leaving: flow(kafka ? null : 41.5),
    silentNodes: [],
    ...over,
  };
}

interface Estate {
  systems: Record<string, Json[]>;
  attention?: Json[];
  over?: Json;
  total?: number;
}

function overviewOf({ systems, attention = [], over = {}, total }: Estate): Json {
  const all = Object.values(systems).flat();
  const count = (f: (c: Json) => boolean) => all.filter(f).length;
  const health = {
    ok: count((c) => c.health === 'OK' && c.reachability === 'REACHABLE'),
    degraded: count((c) => c.health === 'DEGRADED' && c.reachability !== 'UNREACHABLE'),
    critical: count((c) => c.health === 'CRITICAL'),
    unknown: count((c) => c.health === 'UNKNOWN'),
    unreachable: count((c) => c.reachability === 'UNREACHABLE'),
  };
  const sum = (key: string) => all.reduce((s, c) => s + (((c[key] as Json).value as number | null) ?? 0), 0);
  return {
    asOf: new Date().toISOString(),
    partial: false,
    partialReasons: [],
    totals: {
      clusters: total ?? all.length,
      health,
      nodes: {
        total: all.length * 3,
        reachable: all.length * 3 - health.unreachable * 3,
        accuracy: 'EXACT',
        reason: null,
      },
      backlog: measure(sum('backlog'), 'ESTIMATE', 'Kafka reports lag.'),
      inFlight: measure(sum('inFlight'), 'EXACT', 'Excludes clusters whose system does not report messages in flight.'),
      consumers: measure(all.reduce((s, c) => s + ((c.consumers as number | null) ?? 0), 0)),
      deadLetters: measure(0, 'EXACT', 'Excludes clusters whose system has no dead-letter destinations.'),
      firingAlerts: {
        state: 'OK',
        count: count((c) => ((c.firingAlerts as number) ?? 0) > 0),
        clusters: count((c) => ((c.firingAlerts as number) ?? 0) > 0),
        reason: null,
      },
    },
    systems: Object.entries(systems).map(([key, clusters]) => ({ system: { id: key, name: SYSTEMS[key] }, clusters })),
    clustersTruncated: total ? total - all.length : 0,
    environments: [
      { id: id(900), name: 'production' },
      { id: id(901), name: 'staging' },
    ],
    attention: { items: attention, truncated: 0 },
    topBacklogs: { items: [], truncated: 0 },
    stalled: { items: [], truncated: 0 },
    troubled: { items: [], truncated: 0 },
    recentChanges: { state: 'OK', reason: null, items: [] },
    alertingEnabled: true,
    consumerHealthEnabled: true,
    ...over,
  };
}

const healthyClusters = (n: number, system: string, from = 1) =>
  Array.from({ length: n }, (_, i) => cluster(from + i, `${system}-${String(i + 1).padStart(3, '0')}`, system));

const finding = (
  c: Json,
  kind: string,
  severity: string,
  words: string,
  since: string | null,
  sinceKind: string | null,
) => ({
  kind,
  severity,
  clusterId: c.id,
  clusterName: c.name,
  subject: c.name,
  words,
  since,
  sinceKind,
  target: { view: 'cluster', id: c.id },
});

const minutesAgo = (m: number) => new Date(Date.now() - m * MINUTE).toISOString();

/** Twenty-four clusters of three systems with the findings a bad afternoon leaves. */
function mixed(): Json {
  const down = cluster(1, 'orders-us', 'artemis', {
    health: 'CRITICAL',
    reachability: 'UNREACHABLE',
    healthCause: 'No answer for 12 min',
    healthNotes: ['No answer for 12 min'],
    nodes: { total: 2, reachable: 0 },
    backlog: measure(null, 'UNAVAILABLE', 'The cluster is not answering.'),
    inFlight: measure(null, 'UNAVAILABLE', 'The cluster is not answering.'),
    consumers: null,
    firingAlerts: null,
    rate: rate('UNAVAILABLE', 'The cluster is not answering.'),
    freshness: { asOf: minutesAgo(12), state: 'STALE', reason: null },
  });
  const events = cluster(40, CLUSTERS.kafka, 'kafka', {
    health: 'DEGRADED',
    healthCause: '3 under-replicated partitions',
    healthNotes: ['3 under-replicated partitions', 'Offline partitions: 1'],
    firingAlerts: 2,
  });
  const tasks = cluster(60, CLUSTERS.rabbitmq, 'rabbitmq', {
    health: 'DEGRADED',
    healthCause: 'Memory alarm on node rabbitmq-2',
    healthNotes: ['Memory alarm on node rabbitmq-2'],
    firingAlerts: 1,
  });
  const edge = cluster(61, 'eu-west-rabbitmq', 'rabbitmq', {
    freshness: { asOf: minutesAgo(4), state: 'STALE', reason: null },
  });
  return overviewOf({
    systems: {
      artemis: [down, ...healthyClusters(8, 'artemis', 2)],
      kafka: [events, ...healthyClusters(7, 'kafka', 41)],
      rabbitmq: [tasks, edge, ...healthyClusters(5, 'rabbit', 62)],
    },
    attention: [
      finding(
        down,
        'CLUSTER_UNREACHABLE',
        'critical',
        'No answer for 12 min (last answer 14:20)',
        minutesAgo(12),
        'FIRST_SEEN',
      ),
      finding(
        events,
        'CLUSTER_DEGRADED',
        'warning',
        '3 under-replicated partitions · 1 more cause',
        minutesAgo(35),
        'FIRST_SEEN',
      ),
      finding(tasks, 'CLUSTER_DEGRADED', 'warning', 'Memory alarm on node rabbitmq-2', minutesAgo(8), 'FIRST_SEEN'),
      finding(edge, 'CLUSTER_DEGRADED', 'warning', 'Last read 4 min ago, showing the earlier figures', null, null),
      finding(events, 'ALERT', 'warning', 'Consumer lag above threshold on 2 groups', minutesAgo(50), 'EXACT'),
    ],
  });
}

function series(over: Json = {}): Json {
  const to = NOW();
  const from = to - 60 * MINUTE;
  const pts = (f: (i: number) => number, skip: number[] = [], end = to) =>
    Array.from({ length: 60 }, (_, i) => i)
      .filter((i) => !skip.includes(i))
      .map((i) => ({ ts: new Date(end - (60 - i) * MINUTE).toISOString(), value: f(i) }));
  const metric = (name: string, kind: string, f: (i: number) => number, extra: Json = {}) => ({
    metric: name,
    kind,
    unit: kind === 'RATE' ? 'messages per second' : 'messages',
    accuracy: 'EXACT',
    reason: null,
    total: pts(f, [20, 21, 22]),
    previous: pts((i) => f(i) * 0.9, [], to - 60 * MINUTE),
    coverage: 0.95,
    previousCoverage: 1,
    top: [],
    others: null,
    leftOut: [],
    leftOutTruncated: 0,
    ...extra,
  });
  const top = ['orders-eu', 'payments', CLUSTERS.artemis, 'orders-us', 'notifications'].map((name, i) => ({
    cluster: { id: id(10 + i), name, system: 'artemis' },
    mean: 1_000 - i * 180,
    points: pts((k) => (1_000 - i * 180) * (1 + Math.sin(k / 5) * 0.08), [20, 21, 22]),
  }));
  return {
    range: '1h',
    from: new Date(from).toISOString(),
    to: new Date(to).toISOString(),
    stepSeconds: 60,
    adjusted: false,
    adjustedReason: null,
    clusters: 24,
    metrics: [
      metric('openbroker.enqueued', 'RATE', (i) => 3_000 + Math.sin(i / 6) * 300, {
        top,
        others: { clusters: 4, points: pts(() => 265, [20, 21, 22]) },
        leftOut: [
          {
            cluster: { id: id(40), name: CLUSTERS.kafka, system: 'kafka' },
            cause: 'NOT_REPORTED',
            reason: 'Apache Kafka does not report messages added.',
          },
          {
            cluster: { id: id(1), name: 'orders-us', system: 'artemis' },
            cause: 'NO_SAMPLES',
            reason: 'No samples in this window.',
          },
        ],
      }),
      metric('openbroker.acknowledged', 'RATE', (i) => 2_950 + Math.sin(i / 6) * 280),
      metric('openbroker.backlog', 'GAUGE', (i) => 5_000_000 + i * 2_500, {
        accuracy: 'ESTIMATE',
        reason: 'includes Kafka lag.',
        top,
        others: { clusters: 18, points: pts(() => 457_000, [20, 21, 22]) },
      }),
    ],
    ...over,
  };
}

const kafkaSeries = (): Json => {
  const left = (n: number, name: string) => ({
    cluster: { id: id(n), name, system: 'kafka' },
    cause: 'NOT_REPORTED',
    reason: 'Apache Kafka does not report messages added.',
  });
  const empty = (name: string, kind: string, accuracy = 'UNAVAILABLE') => ({
    metric: name,
    kind,
    unit: '',
    accuracy,
    reason: 'No cluster of this view reports it.',
    total: [],
    previous: [],
    coverage: 0,
    previousCoverage: 0,
    top: [],
    others: null,
    leftOut: [left(40, CLUSTERS.kafka), left(41, 'ledger')],
    leftOutTruncated: 0,
  });
  return series({
    clusters: 2,
    metrics: [
      empty('openbroker.enqueued', 'RATE'),
      empty('openbroker.acknowledged', 'RATE'),
      { ...(series().metrics as Json[])[2], total: [], previous: [], coverage: 0 },
    ],
  });
};

/** Answers the overview and the history with these bodies on the page, then opens `query` so the stubs are read. */
async function stub(page: Page, body: { overview: Json; series?: Json | 'fail' }, query = '/') {
  await page.route(
    (url) => url.pathname === '/api/v1/estate/overview',
    (route) => (route.request().method() === 'GET' ? route.fulfill({ json: body.overview }) : route.fallback()),
  );
  await page.route(
    (url) => url.pathname === '/api/v1/estate/series',
    (route) => {
      if (route.request().method() !== 'GET') return route.fallback();
      if (body.series === 'fail') {
        return route.fulfill({
          status: 503,
          contentType: 'application/problem+json',
          json: { type: 'about:blank', title: 'Unavailable', detail: 'The history could not be read.', status: 503 },
        });
      }
      return route.fulfill({ json: body.series ?? series() });
    },
  );
  await page.goto(new URL(query, page.url()).toString());
  await page.waitForTimeout(900);
}

const scene = (
  sceneId: string,
  body: () => { overview: Json; series?: Json | 'fail' },
  query = '/',
  expectedStatus?: number[],
): Scene => ({
  id: sceneId,
  act: (page) => stub(page, body(), query),
  ...(expectedStatus ? { expectedStatus } : {}),
});

const healthy = (): Json =>
  overviewOf({
    systems: {
      artemis: healthyClusters(9, 'artemis', 1),
      kafka: healthyClusters(8, 'kafka', 41),
      rabbitmq: healthyClusters(7, 'rabbit', 61),
    },
  });

const many = (): Json =>
  overviewOf({
    systems: {
      artemis: healthyClusters(80, 'artemis', 1),
      kafka: healthyClusters(80, 'kafka', 101),
      rabbitmq: healthyClusters(39, 'rabbit', 201),
    },
    total: 212,
  });

/** The states of the Dashboard the seed does not reach by itself. */
export const DASHBOARD_SCENES: Scene[] = [
  scene('healthy', () => ({ overview: healthy() })),
  scene('mixed', () => ({ overview: mixed() })),
  scene('clusters-212', () => ({ overview: many() })),
  scene('partial', () => ({
    overview: {
      ...mixed(),
      partial: true,
      partialReasons: ['orders-us is not answering.', `${CLUSTERS.kafka} could only be read in part.`],
    },
  })),
  scene('history-error', () => ({ overview: mixed(), series: 'fail' }), '/', [503]),
  scene('alerting-off', () => {
    const view = mixed();
    return {
      overview: {
        ...view,
        alertingEnabled: false,
        totals: {
          ...(view.totals as Json),
          firingAlerts: {
            state: 'OFF',
            count: null,
            clusters: null,
            reason: 'Alerting is turned off in this installation.',
          },
        },
      },
    };
  }),
  scene('kafka-only', () => ({
    overview: overviewOf({
      systems: { kafka: [cluster(40, CLUSTERS.kafka, 'kafka'), cluster(41, 'ledger', 'kafka')] },
    }),
    series: kafkaSeries(),
  })),
  scene('range-7d', () => ({ overview: mixed() }), '/?range=7d'),
];

/** Overview and history of an estate with no cluster: the empty states the route's `data` calls reach. */
export const EMPTY_SERIES = series({ clusters: 0, metrics: [] });
export const DASHBOARD_DATA = (empty: unknown): DataCall[] => [
  { path: '/estate/overview', empty },
  { path: '/estate/series', empty: EMPTY_SERIES },
];
