import { http, HttpResponse } from 'msw';

import { paged } from '../../kernel/api/paging.ts';
import { ledger } from '../../test/features.ts';
import { CLUSTER } from '../../test/overview.ts';
import { server } from '../../test/setup.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM } from '../../test/wire.ts';
import type { FiringAlert, NodePair } from '../../kernel/lanes/api.ts';
import type { SubscriptionHealth } from '../../kernel/lanes/readings.ts';
import type { ClusterOverviewView, SubscriptionRow } from './api.ts';

export { CLUSTER, figure, overviewOf } from '../../test/overview.ts';

/** The lists the page reads beside the overview; `null` answers one with a 500. */
export interface Lists {
  subscriptions?: SubscriptionRow[] | null;
  health?: SubscriptionHealth[] | null;
  firing?: FiringAlert[] | null;
  metrics?: null;
  /** The nodes as Topology pairs them. */
  pairs?: NodePair[];
}

const failed = (detail: string) => HttpResponse.json({ title: 'Error', detail }, { status: 500 });
const answer = <T>(rows: T[] | null | undefined, what: string) =>
  rows === null ? failed(`The ${what} could not be read.`) : HttpResponse.json(paged(rows ?? []));

const HOUR_AGO = () => Date.now() - 3_600_000;

/** What the shell reads on any cluster screen, with the overview answered by `body` and its lists by `lists`. */
export function shellWith(body: () => Response | ClusterOverviewView, system = ARTEMIS_SYSTEM, lists: Lists = {}) {
  const { metrics } = lists;
  server.use(
    http.get('*/api/v1/clusters', () =>
      HttpResponse.json(paged([{ id: CLUSTER, name: 'prod', system, health: 'OK', nodeCount: 2 }])),
    ),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'ops',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    http.get(`*/api/v1/clusters/${CLUSTER}`, () =>
      HttpResponse.json({
        id: CLUSTER,
        name: 'prod',
        description: null,
        system,
        kinds: ARTEMIS_KINDS,
        topology: { clusterId: CLUSTER, nodes: [], unmanaged: [] },
        health: { clusterId: CLUSTER, level: 'OK', splitBrain: 'NONE', replicationBehind: false, notes: [] },
        features: ledger(),
      }),
    ),
    http.get(`*/api/v1/clusters/${CLUSTER}/subscriptions`, () => answer(lists.subscriptions, 'subscriptions')),
    http.get(`*/api/v1/clusters/${CLUSTER}/consumer-health`, () => answer(lists.health, 'verdicts')),
    http.get(`*/api/v1/clusters/${CLUSTER}/alerts/firing`, () => answer(lists.firing, 'alerts')),
    http.get(`*/api/v1/clusters/${CLUSTER}/topology`, () =>
      HttpResponse.json({ clusterId: CLUSTER, nodes: lists.pairs ?? [] }),
    ),
    http.get(`*/api/v1/clusters/${CLUSTER}/metrics`, ({ request }) =>
      metrics === null
        ? failed('The metrics could not be read.')
        : HttpResponse.json({
            from: new Date(HOUR_AGO()).toISOString(),
            to: new Date().toISOString(),
            step: 'PT1M',
            truncated: false,
            series: new URL(request.url).searchParams.getAll('metric').map((metric) => ({
              metric,
              kind: 'RATE',
              unit: 'messages/s',
              points: [{ ts: new Date(HOUR_AGO() + 1_800_000).toISOString(), value: 12 }],
            })),
          }),
    ),
    http.get(`*/api/v1/clusters/${CLUSTER}/overview`, () => {
      const result = body();
      return result instanceof Response ? result : HttpResponse.json(result);
    }),
  );
}

/** One queue of the listing, on the node `primary`. */
export function queue(name: string, waiting: number | null, over: Partial<SubscriptionRow> = {}): SubscriptionRow {
  return {
    id: `artemis.queue/${name}`,
    kind: 'artemis.queue',
    kindLabel: { singular: 'Queue', plural: 'Queues' },
    name,
    destination: `artemis.address/${name}`,
    nativeAttributes: {},
    durable: true,
    backlog: { value: waiting, accuracy: waiting === null ? 'UNAVAILABLE' : 'EXACT', reason: null, breakdown: false },
    totalConsumerCount: 2,
    totalDeliveringCount: 0,
    totalScheduledCount: 0,
    nodesPresent: 1,
    nodesTotal: 1,
    clusterWide: false,
    paused: false,
    perNode: [
      {
        nodeId: 'u1',
        nodeName: 'primary',
        stale: false,
        lastSeenAt: '2026-12-19T12:04:30Z',
        messageCount: waiting ?? 0,
        consumerCount: 2,
        deliveringCount: 0,
        scheduledCount: 0,
        paused: false,
      },
    ],
    allowedActions: [],
    ownerTeam: null,
    deadLetter: false,
    ...over,
  };
}
