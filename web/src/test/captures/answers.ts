import { paged } from '../../kernel/api/paging.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { resourcePath } from '../../kernel/api/resourceId.ts';
import { accessFor } from '../accessSummary.ts';
import { manifestView } from '../manifest.ts';
import {
  clusterDetail,
  clusterHour,
  clusterOf,
  clusterSummaries,
  consumerHealth,
  certificates,
  environments,
  estateOverview,
  estateSeries,
  estateSubscriptions,
  firing,
  firingCounts,
  NOW,
  orderRecord,
  orders,
  ORDERS_RESOURCE,
  paymentsOverview,
  subscriptionHour,
  subscriptions,
  topology,
  alertDetail,
  auditOf,
  board,
  NOTICES,
  outlook,
  queried,
} from './data.ts';
import { DEAD_LETTERS, HAPPENINGS, TRAIL } from './activity.ts';
import { queued, queuedMessage, QUEUE_RESOURCE } from './queue.ts';

/**
 * What the server would answer to each request the screens make, from `data.ts`; `undefined` when the dataset has
 * nothing to say, which the page logs and the runner fails on.
 */
type S = components['schemas'];

const GRANTS = [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }];

const ME: S['MeView'] = {
  id: '0198c1a0-0000-7000-8000-0000000000a1',
  username: 'nadia.rahimi',
  mustChangePassword: false,
  providerId: 'local',
  secondFactorEnrolmentRequired: false,
  grants: GRANTS,
  reauthentication: { method: 'PASSWORD', startPath: null, authenticatedAt: null, windowSeconds: 900 },
};

const GATE: S['GateStatusView'] = {
  armed: false,
  providerId: null,
  attached: false,
  breakGlass: false,
  enforcing: false,
  approvers: 0,
  quorate: false,
  ungatedReplicas: 0,
};

/** No topic of the estate is bound to a schema: the records are plain JSON. */
const BINDINGS: S['PagedViewSchemaBinding'] = { data: [], page: 1, pageSize: 50, count: 0, hasNext: false };

/** One page of a list, as the server pages it. */
function pageOf<T>(rows: T[], url: URL) {
  const page = Number(url.searchParams.get('page') ?? 1);
  const pageSize = Number(url.searchParams.get('size') ?? 50);
  const data = rows.slice((page - 1) * pageSize, page * pageSize);
  return { data, page, pageSize, count: rows.length, hasNext: page * pageSize < rows.length };
}

const SORT: Record<string, (r: S['SubscriptionView']) => string | number> = {
  name: (r) => r.name,
  destination: (r) => r.destination ?? '',
  depth: (r) => r.backlog.value ?? 0,
  consumers: (r) => r.totalConsumerCount,
  delivering: (r) => r.totalDeliveringCount,
  scheduled: (r) => r.totalScheduledCount,
};

/** The filter and the sort of a subscription list: by name unless `sort` says otherwise, `-` for descending. */
function listed<T>(rows: T[], url: URL, of: (row: T) => S['SubscriptionView']): T[] {
  const q = url.searchParams.get('q')?.toLowerCase() ?? '';
  const sort = url.searchParams.get('sort') ?? 'name';
  const by = SORT[sort.replace(/^-/, '')] ?? SORT.name;
  const sign = sort.startsWith('-') ? -1 : 1;
  return rows
    .filter((r) => `${of(r).name} ${of(r).destination ?? ''}`.toLowerCase().includes(q))
    .sort((a, b) => {
      const [x, y] = [by(of(a)), by(of(b))];
      if (x === y) return of(a).name.localeCompare(of(b).name);
      return (x < y ? -1 : 1) * sign;
    });
}

function healthPage(rows: S['ConsumerHealthView'][], url: URL) {
  const one = url.searchParams.get('subscription');
  const q = url.searchParams.get('q')?.toLowerCase() ?? '';
  return pageOf(
    rows.filter((r) => (one ? r.subscription === one : r.name.toLowerCase().includes(q))),
    url,
  );
}

function clusterAnswer(id: string, path: string, url: URL): unknown {
  const cluster = clusterOf(id);
  if (!cluster) return undefined;
  const records = `${resourcePath(ORDERS_RESOURCE)}/messages`;
  if (cluster.name === 'us-east-kafka' && path.startsWith(`${records}/`)) {
    return orderRecord(url.searchParams.get('partition'), path.slice(records.length + 1));
  }
  const waiting = `${resourcePath(QUEUE_RESOURCE)}/messages`;
  if (cluster.name === 'eu-west-artemis' && path.startsWith(waiting)) {
    const node = topology(cluster).nodes[0].endpoints[0].id;
    return path === waiting ? queued(node) : queuedMessage(path.slice(waiting.length + 1), node);
  }
  switch (path) {
    case '':
      return clusterDetail(cluster);
    case '/topology':
      return topology(cluster);
    case '/overview':
      return id === paymentsOverview.clusterId ? paymentsOverview : undefined;
    case '/subscriptions':
      return pageOf(
        listed(subscriptions(cluster), url, (r) => r),
        url,
      );
    case '/metrics':
      return url.searchParams.has('resource')
        ? subscriptionHour(cluster, url.searchParams.get('resource') ?? '')
        : clusterHour(cluster, url.searchParams.getAll('metric'));
    case '/consumer-health':
      return healthPage(consumerHealth(cluster), url);
    case '/alerts/firing':
      return pageOf(
        firing.filter((a) => a.clusterId === id),
        url,
      );
    case '/audit':
      // The alert's page asks for the changes and the events around it; their own pages list more.
      return pageOf(
        !url.searchParams.has('from') && cluster.name === 'eu-west-artemis' ? TRAIL : auditOf(cluster.name),
        url,
      );
    case '/events':
      if (cluster.name !== 'eu-west-artemis') return pageOf([], url);
      return { ...pageOf(url.searchParams.has('from') ? NOTICES : HAPPENINGS, url), dropped: 0, oldestRetained: null };
    case '/dead-letters':
      return cluster.name === 'eu-west-artemis' ? DEAD_LETTERS : undefined;
    case '/kafka/schemas/bindings':
      return cluster.name === 'us-east-kafka' ? BINDINGS : undefined;
    case records:
      return cluster.name === 'us-east-kafka' ? orders : undefined;
    default:
      return undefined;
  }
}

export function answer(url: URL): unknown {
  const path = url.pathname.replace('/api/v1', '');
  const inCluster = /^\/clusters\/([^/]+)(.*)$/.exec(path);
  if (inCluster) return clusterAnswer(inCluster[1], inCluster[2], url);
  const alert = /^\/alerts\/(\d+)$/.exec(path);
  if (alert) return alertDetail(Number(alert[1]));
  switch (path) {
    case '/auth/me':
      return ME;
    case '/me/access':
      return accessFor(GRANTS, url.searchParams.get('clusterId'));
    case '/manifest':
      return manifestView();
    case '/views':
      return paged([]);
    case '/me/preferences':
      return { userId: ME.id, values: {} } satisfies S['PreferencesView'];
    case '/gate/status':
      return GATE;
    case '/inbox/count':
      return { unread: 2, capped: false } satisfies S['CountView'];
    case '/time':
      return { nowMs: NOW } satisfies S['TimeView'];
    case '/users':
    case '/service-accounts':
    case '/legal-holds':
      return pageOf([], url);
    case '/certificates':
      return pageOf(certificates, url);
    case '/environments':
      return pageOf(environments, url);
    case '/plugin-clusters':
    case '/plugin-clusters/kinds':
      return pageOf([], url);
    case '/clusters':
      return pageOf(clusterSummaries, url);
    case '/subscriptions':
      return pageOf(
        listed(estateSubscriptions, url, (r) => r.subscription),
        url,
      );
    // Only what the captures type: an action and a name, which names no resource.
    case '/estate/find':
      return { items: [], truncated: 0 } satisfies S['FindResult'];
    case '/estate/outlook':
      return outlook;
    case '/boards':
      return pageOf([board], url);
    case `/boards/${board.id}`:
      return board;
    case '/metrics/query':
      return queried(url.searchParams);
    case '/estate/overview':
      return estateOverview;
    case '/estate/series':
      return url.searchParams.get('range') === estateSeries.range ? estateSeries : undefined;
    case '/alerts/firing/counts':
      return pageOf(firingCounts, url);
    case '/alerts/started': {
      const { searchParams: asked } = url;
      const [from, to] = [asked.get('from') ?? '', asked.get('to') ?? ''];
      const [clusters, subscription] = [asked.getAll('cluster'), asked.get('subscription')];
      return {
        more: false,
        alerts: firing
          .map(({ seq, severity, clusterId, ruleName, startedAt, subjectKey }) => ({
            seq,
            severity,
            clusterId,
            ruleName,
            startedAt,
            subscription: /subscription:(.+)$/.exec(subjectKey)?.[1] ?? null,
          }))
          .filter((a) => a.startedAt >= from && a.startedAt <= to)
          .filter((a) => clusters.length === 0 || clusters.includes(a.clusterId ?? ''))
          .filter((a) => !subscription || a.subscription === subscription),
      } satisfies S['AlertStartsView'];
    }
    case '/alerts/firing':
      return { ...pageOf(firing, url), next: null, mayLag: false } satisfies S['HistoryPageAlertFiringView'];
    default:
      return undefined;
  }
}
