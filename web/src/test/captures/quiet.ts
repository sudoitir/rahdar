import type { components } from '../../kernel/api/schema.d.ts';
import { answer } from './answers.ts';
import { clusterOf, estateRow } from './data.ts';
import { CLUSTER_IDS } from './screens.ts';

/**
 * The same estate on a day when nothing is wrong: `answers.ts` with the outage, its backlog and its alerts taken out.
 * Worked out from the one dataset, so what is the same on both days stays the same.
 */
type S = components['schemas'];
type Page<T> = { data: T[]; count: number };

const RESTING = {
  verdict: 'NO_CONSUMERS_EXPECTED',
  severity: 1,
  cause: 'Holds dead letters, so no consumers are expected. None arrived in the last 24 h.',
  holds: 'DEAD_LETTERS',
  newDeadLetters: 0,
} as const;

/** What was in trouble, as it is on a good day: how much waits, and how many read it. */
const CALM: Record<string, { depth: number; consumers: number; rate?: number }> = {
  'ledger.postings': { depth: 118, consumers: 12 },
  'fraud.review.manual': { depth: 14, consumers: 3 },
  // Dead letters of another week: nothing comes in, and nobody is meant to consume them.
  DLQ: { depth: 412, consumers: 0, rate: 0 },
  analytics: { depth: 36, consumers: 4 },
};
const PAYMENTS = 'eu-west-artemis';
const sum = (values: number[]) => values.reduce((a, b) => a + b, 0);

function health(h: S['ConsumerHealthView']): S['ConsumerHealthView'] {
  const calm = CALM[h.name];
  if (h.paused || (!calm && h.verdict !== 'FALLING_BEHIND')) return h;
  const consumers = calm?.consumers ?? h.consumers;
  const added = calm?.rate ?? h.addRate;
  return {
    ...h,
    addRate: added,
    verdict: 'HEALTHY',
    severity: 0,
    cause: 'Keeping up with what arrives.',
    ...(h.holds ? RESTING : {}),
    depth: calm?.depth ?? h.depth,
    consumers,
    ackRate: added,
    netRate: 0,
    depthSlopePerSecond: 0,
    ackRatePerConsumer: consumers > 0 && added != null ? added / consumers : null,
  };
}

function subscription(s: S['SubscriptionView']): S['SubscriptionView'] {
  const calm = CALM[s.name];
  if (!calm) return s;
  const parts = s.perNode.length;
  return {
    ...s,
    backlog: { ...s.backlog, value: calm.depth },
    totalConsumerCount: calm.consumers,
    totalDeliveringCount: Math.min(s.totalDeliveringCount, calm.depth),
    perNode: s.perNode.map((n, i) => ({
      ...n,
      messageCount: Math.floor(calm.depth / parts) + (i < calm.depth % parts ? 1 : 0),
      consumerCount: Math.floor(calm.consumers / parts) + (i < calm.consumers % parts ? 1 : 0),
      deliveringCount: Math.min(n.deliveringCount, Math.floor(calm.depth / parts)),
    })),
  };
}

const every = <T>(page: Page<T>, change: (row: T) => T): Page<T> => ({ ...page, data: page.data.map(change) });

const subscriptionsOf = (id: string) =>
  every(
    answer(new URL(`http://estate/api/v1/clusters/${id}/subscriptions?size=200`)) as Page<S['SubscriptionView']>,
    subscription,
  ).data;
const backlogOf = (id: string) => sum(subscriptionsOf(id).map((s) => s.backlog.value ?? 0));

const answering = (e: S['NodeEndpointView']): S['NodeEndpointView'] =>
  e.lastError ? { ...e, state: 'STARTED', replicaSync: true, lastError: null, lastErrorKind: null } : e;

const topology = (t: S['TopologyView']): S['TopologyView'] => ({
  ...t,
  nodes: t.nodes.map((n) => ({ ...n, endpoints: n.endpoints.map(answering) })),
});

/** What leaves is what arrives, and a backlog stays where it was before the outage. */
function series(s: S['EstateSeries']): S['EstateSeries'] {
  const outage = Date.parse('2026-12-18T14:00:00Z');
  const added = s.metrics.find((m) => m.metric === 'openbroker.enqueued');
  const metrics = s.metrics.map((metric) => {
    const top = metric.top.map((c) => {
      const before = c.points.filter((p) => Date.parse(p.ts) < outage - 60_000).at(-1)?.value;
      const arriving = added?.top.find((a) => a.cluster.id === c.cluster.id)?.points;
      const points = c.points.map((p, i) => {
        if (metric.metric === 'openbroker.backlog') return { ...p, value: backlogOf(c.cluster.id) * wave(i) };
        if (Date.parse(p.ts) < outage || before === undefined) return p;
        return metric.metric === 'openbroker.acknowledged'
          ? { ...p, value: arriving?.[Math.max(0, i - 1)].value ?? p.value }
          : p;
      });
      return { ...c, points };
    });
    const total = metric.total.map((p, i) => ({ ...p, value: sum(top.map((c) => c.points[i].value ?? 0)) }));
    return { ...metric, top, total };
  });
  return { ...s, metrics };
}
/** The same for one cluster's own hour. */
function hour(r: S['MetricSeriesResponse']): S['MetricSeriesResponse'] {
  const arriving = r.series.find((s) => s.metric === 'openbroker.enqueued')?.points;
  const calm = (s: S['MetricSeries']) =>
    s.metric === 'openbroker.acknowledged' && arriving
      ? { ...s, points: s.points.map((p, i) => ({ ...p, value: arriving[Math.max(0, i - 1)].value })) }
      : s;
  return { ...r, series: r.series.map(calm) };
}
/** A rate that every node is in. */
const whole = (flow: S['FlowRate']): S['FlowRate'] => ({ ...flow, atLeast: false });
/** A level backlog still breathes. */
const wave = (i: number) => 1 + 0.02 * Math.sin(i / 3) + 0.01 * Math.sin(i * 1.7);

function clusterRow(c: S['ClusterRow']): S['ClusterRow'] {
  return {
    ...c,
    health: 'OK',
    healthCause: null,
    healthNotes: [],
    reachability: 'REACHABLE',
    nodes: { total: c.nodes.total, reachable: c.nodes.total },
    backlog: { ...c.backlog, value: backlogOf(c.id) },
    firingAlerts: 0,
    stalledSubscriptions: 0,
    needsAttention: false,
    // What comes in goes out again.
    arriving: whole(c.arriving),
    leaving: whole(c.arriving),
    silentNodes: [],
  };
}

function estate(o: S['Overview']): S['Overview'] {
  const systems = o.systems.map((s) => ({ ...s, clusters: s.clusters.map(clusterRow) }));
  const clusters = systems.flatMap((s) => s.clusters);
  const waiting = clusters.flatMap((c) => subscriptionsOf(c.id).map((s) => ({ c, s })));
  return {
    ...o,
    systems,
    totals: {
      ...o.totals,
      health: { ...o.totals.health, ok: clusters.length, degraded: 0, needsAttention: 0 },
      nodes: { ...o.totals.nodes, reachable: o.totals.nodes.total },
      backlog: { ...o.totals.backlog, value: sum(clusters.map((c) => c.backlog.value ?? 0)) },
      firingAlerts: { ...o.totals.firingAlerts, count: 0, clusters: 0 },
    },
    attention: { items: [], truncated: 0 },
    stalled: { items: [], truncated: 0 },
    troubled: { items: [], truncated: 0 },
    topBacklogs: {
      truncated: 0,
      items: waiting
        .sort((a, b) => (b.s.backlog.value ?? 0) - (a.s.backlog.value ?? 0))
        .slice(0, 10)
        .map(({ c, s }) => {
          const row = estateRow(clusterOf(c.id)!, s);
          const calm = CALM[s.name];
          const standing = row.standing && {
            ...row.standing,
            ...(calm || row.standing.verdict === 'FALLING_BEHIND' ? { verdict: 'HEALTHY', net: 0 } : {}),
            ...(row.standing.holds ? RESTING : {}),
          };
          return { ...row, standing };
        }),
    },
    recentChanges: {
      ...o.recentChanges,
      items: (o.recentChanges.items ?? []).map((c) => ({ ...c, outcome: 'SUCCESS' })),
    },
  };
}

function overview(o: S['ClusterOverviewView']): S['ClusterOverviewView'] {
  const { total } = o.health.nodes;
  const rows = subscriptionsOf(o.clusterId);
  const values: Record<string, number> = {
    nodes: total,
    backlog: backlogOf(o.clusterId),
    'in-flight': sum(rows.map((s) => s.totalDeliveringCount)),
    consumers: sum(rows.map((s) => s.totalConsumerCount)),
    'dead-letters': CALM.DLQ.depth,
    'firing-alerts': 0,
  };
  return {
    ...o,
    health: {
      ...o.health,
      verdict: 'HEALTHY',
      level: 'OK',
      reachability: 'REACHABLE',
      nodes: { answered: total, total },
      notes: [],
      since: null,
      sinceKind: null,
      action: null,
      silentNodes: [],
    },
    attention: { ...o.attention, items: [] },
    figures: {
      ...o.figures,
      arriving: whole(o.figures.arriving),
      leaving: whole(o.figures.arriving),
      shared: o.figures.shared.map((f) => ({
        ...f,
        value: values[f.key] ?? f.value,
        tone: 'OK' as const,
        accuracy: 'EXACT' as const,
        atLeast: false,
        reason: null,
      })),
    },
    activity: {
      ...o.activity,
      items: o.activity.items
        .filter((i) => i.kind !== 'ALERT_FIRED')
        .map((i) => ({ ...i, outcome: 'SUCCEEDED' as const })),
    },
    nodes: {
      ...o.nodes,
      items: o.nodes.items.map((n) => ({
        ...n,
        tone: 'OK' as const,
        answered: true,
        state: n.role === 'Backup' ? 'Standing by' : 'Serving',
      })),
    },
  };
}

const NONE = { data: [], page: 1, pageSize: 50, count: 0, hasNext: false, next: null, mayLag: false };

/** What the server would answer on the good day; `undefined` where the dataset has nothing to say. */
export function quietAnswer(url: URL): unknown {
  const body = answer(url);
  if (body === undefined) return undefined;
  const path = url.pathname.replace('/api/v1', '');
  if (path.endsWith('/alerts/firing') || path === '/alerts/firing/counts') return NONE;
  if (path === '/alerts/started') return { more: false, alerts: [] } satisfies S['AlertStartsView'];
  if (path === '/estate/overview') return estate(body as S['Overview']);
  if (path === '/estate/series') return series(body as S['EstateSeries']);
  if (path.endsWith('/metrics') && !url.searchParams.has('resource')) return hour(body as S['MetricSeriesResponse']);
  if (path === '/clusters') {
    return every(body as Page<S['ClusterSummary']>, (c) => ({
      ...c,
      health: 'OK' as const,
      healthCause: null,
      reachability: 'REACHABLE' as const,
    }));
  }
  if (path.endsWith('/overview')) return overview(body as S['ClusterOverviewView']);
  if (path.endsWith('/topology')) return topology(body as S['TopologyView']);
  if (path.endsWith('/consumer-health')) return every(body as Page<S['ConsumerHealthView']>, health);
  if (path.endsWith('/subscriptions') && path !== '/subscriptions') {
    const page = every(body as Page<S['SubscriptionView']>, subscription);
    // The answer is in the order asked for by the backlogs of that day, not of this one.
    const sort = url.searchParams.get('sort');
    if (sort?.replace('-', '') !== 'depth') return page;
    const sign = sort.startsWith('-') ? -1 : 1;
    page.data.sort((a, b) => sign * ((a.backlog.value ?? 0) - (b.backlog.value ?? 0)) || a.name.localeCompare(b.name));
    return page;
  }
  if (path === `/clusters/${CLUSTER_IDS[PAYMENTS]}`) {
    const detail = body as S['ClusterDetail'];
    return {
      ...detail,
      topology: topology(detail.topology),
      health: { ...detail.health, level: 'OK', notes: [] },
    } satisfies S['ClusterDetail'];
  }
  return body;
}
