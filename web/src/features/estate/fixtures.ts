import type {
  EstateClusterRow,
  EstateMeasure,
  EstateMetricSeries,
  EstateOverview,
  EstateSeries,
  EstateSeriesPoint,
  EstateTopBacklog,
} from './api.ts';

/** Test builders for the Dashboard's two reads, typed by the generated schema so a field the API adds fails here. */

export const measure = (
  value: number | null,
  accuracy: 'EXACT' | 'ESTIMATE' | 'UNAVAILABLE' = 'EXACT',
  reason?: string,
): EstateMeasure => ({ value, accuracy, reason: reason ?? null });

export const RATE_OK: EstateClusterRow['rate'] = {
  state: 'OK',
  reason: null,
  windowSeconds: 3600,
  stepSeconds: 300,
  points: [
    { ts: '2026-01-01T10:00:00Z', value: 2 },
    { ts: '2026-01-01T10:05:00Z', value: 6 },
  ],
};

export function row(id: string, name: string, over: Partial<EstateClusterRow> = {}): EstateClusterRow {
  const base: EstateClusterRow = {
    id,
    name,
    environmentId: null,
    health: 'OK',
    healthCause: null,
    healthNotes: [],
    healthNotesTruncated: 0,
    reachability: 'REACHABLE',
    lastSeenAt: '2026-01-01T10:00:00Z',
    freshness: { asOf: '2026-01-01T10:00:00Z', state: 'LIVE', reason: null },
    nodes: { total: 2, reachable: 2 },
    backlog: measure(120),
    inFlight: measure(4),
    consumers: 3,
    subscriptions: 5,
    rate: RATE_OK,
    deadLetters: { state: 'OK', count: 0, reason: null, expired: 0 },
    firingAlerts: 0,
    needsAttention: false,
    arriving: { perSecond: 6, state: 'OK', reason: null, atLeast: false },
    leaving: { perSecond: 5.5, state: 'OK', reason: null, atLeast: false },
    silentNodes: [],
    ...over,
  };
  // As the server decides it, unless a test says otherwise.
  const needs =
    base.health !== 'OK' ||
    base.reachability !== 'REACHABLE' ||
    (base.firingAlerts ?? 0) > 0 ||
    (base.stalledSubscriptions ?? 0) > 0;
  return over.needsAttention === undefined ? { ...base, needsAttention: needs } : base;
}

export const TOTALS: EstateOverview['totals'] = {
  clusters: 1,
  health: { ok: 1, degraded: 0, critical: 0, unknown: 0, unreachable: 0, needsAttention: 0 },
  nodes: { total: 2, reachable: 2, accuracy: 'EXACT', reason: null },
  backlog: measure(120),
  inFlight: measure(4),
  consumers: measure(3),
  deadLetters: measure(0),
  expired: measure(0),
  firingAlerts: { state: 'OK', count: 0, clusters: 0, reason: null },
};

export function overview(over: Partial<EstateOverview> = {}): EstateOverview {
  const clusters = [row('c1', 'prod-emea')];
  return {
    asOf: new Date().toISOString(),
    partial: false,
    partialReasons: [],
    totals: TOTALS,
    systems: [{ system: { id: 'artemis', name: 'Apache ActiveMQ Artemis' }, clusters }],
    clustersTruncated: 0,
    environments: [],
    attention: { items: [], truncated: 0 },
    topBacklogs: { items: [], truncated: 0 },
    stalled: { items: [], truncated: 0 },
    recentChanges: { state: 'OK', reason: null, items: [] },
    alertingEnabled: true,
    consumerHealthEnabled: true,
    troubled: { items: [], truncated: 0 },
    ...over,
  };
}

/** How a subscription stands, unless a test says otherwise: it keeps up. */
export const STANDING: NonNullable<EstateTopBacklog['standing']> = {
  verdict: 'HEALTHY',
  cause: 'Keeping up with what arrives.',
  paused: false,
  arriving: 4,
  leaving: 4,
  net: 0,
  drainEtaSeconds: null,
};

/** One of the largest backlogs, on `c1`. */
export function backlogRow(id: string, name: string, over: Partial<EstateTopBacklog> = {}): EstateTopBacklog {
  return {
    cluster: { id: 'c1', name: 'prod-emea', system: 'Apache ActiveMQ Artemis' },
    subscriptionId: id,
    name,
    kind: 'artemis.queue',
    destination: name,
    backlog: measure(9_000),
    consumers: 2,
    standing: STANDING,
    ...over,
  };
}

/** A node that stopped answering, seven minutes ago. */
export function silentNode(name: string, over: Partial<EstateClusterRow['silentNodes'][number]> = {}) {
  return {
    id: `id-${name}`,
    name,
    state: 'NO_ANSWER' as const,
    since: new Date(Date.now() - 7 * MINUTE - 5_000).toISOString(),
    sinceKind: 'EXACT' as const,
    reason: null,
    peers: [],
    role: null,
    ...over,
  };
}

/** The end of every fixture window: a whole minute, so every bucket sits on the server's grid. */
export const SERIES_TO = Date.parse('2026-12-05T10:00:00Z');
const MINUTE = 60_000;

/** `count` one-minute buckets ending at `end`, without the buckets listed in `skip` (indices from the first). */
export function points(
  count: number,
  value: (i: number) => number = (i) => i + 1,
  { end = SERIES_TO, skip = [] }: { end?: number; skip?: number[] } = {},
): EstateSeriesPoint[] {
  return Array.from({ length: count }, (_, i) => i)
    .filter((i) => !skip.includes(i))
    .map((i) => ({ ts: new Date(end - (count - i) * MINUTE).toISOString(), value: value(i) }));
}

const WINDOW_MINUTES = 60;

export function metricSeries(
  metric: EstateMetricSeries['metric'],
  kind: 'RATE' | 'GAUGE',
  over: Partial<EstateMetricSeries> = {},
): EstateMetricSeries {
  return {
    metric,
    kind,
    unit: kind === 'RATE' ? 'messages per second' : 'messages',
    accuracy: 'EXACT',
    reason: null,
    total: points(WINDOW_MINUTES, (i) => 100 + i),
    previous: points(WINDOW_MINUTES, (i) => 90 + i, { end: SERIES_TO - WINDOW_MINUTES * MINUTE }),
    coverage: 1,
    previousCoverage: 1,
    top: [],
    others: null,
    leftOut: [],
    leftOutTruncated: 0,
    ...over,
  };
}

export function estateSeries(over: Partial<EstateSeries> = {}): EstateSeries {
  return {
    range: '1h',
    from: new Date(SERIES_TO - WINDOW_MINUTES * MINUTE).toISOString(),
    to: new Date(SERIES_TO).toISOString(),
    stepSeconds: 60,
    adjusted: false,
    adjustedReason: null,
    clusters: 3,
    metrics: [
      metricSeries('openbroker.enqueued', 'RATE'),
      metricSeries('openbroker.acknowledged', 'RATE'),
      metricSeries('openbroker.backlog', 'GAUGE', { accuracy: 'ESTIMATE', reason: 'includes Kafka lag.' }),
    ],
    ...over,
  };
}
