import { http, HttpResponse } from 'msw';

import { paged } from '../../kernel/api/paging.ts';
import { ledger } from '../../test/features.ts';
import { server } from '../../test/setup.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM } from '../../test/wire.ts';
import type { ClusterOverviewView, OverviewFigure } from './api.ts';

export const CLUSTER = 'c1';

type Over = Partial<ClusterOverviewView>;

export function figure(key: string, label: string, over: Partial<OverviewFigure> = {}): OverviewFigure {
  return {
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
  };
}

const SOURCES_OK = (...ids: string[]) =>
  ids.map((id) => ({ id, label: id, state: 'OK' as const, reason: null, permission: null }));

/** A healthy Artemis cluster of two nodes with nothing to report; a test overrides what it is about. */
export function overviewOf(over: Over = {}): ClusterOverviewView {
  return {
    clusterId: CLUSTER,
    system: ARTEMIS_SYSTEM,
    asOf: '2026-12-19T12:04:31Z',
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
    },
    attention: { state: 'OK', items: [], truncated: 0, sources: SOURCES_OK('system', 'alerts') },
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
      rate: {
        state: 'OK',
        reason: null,
        windowSeconds: 3600,
        stepSeconds: 120,
        points: [
          { ts: '2026-12-19T11:20:00Z', value: 100 },
          { ts: '2026-12-19T11:40:00Z', value: 150 },
          { ts: '2026-12-19T12:02:00Z', value: 182.5 },
        ],
      },
    },
    activity: { state: 'OK', items: [], sources: SOURCES_OK('changes', 'alerts', 'events') },
    nodes: {
      state: 'OK',
      items: [
        { id: 'n1', name: 'primary', role: 'Broker', tone: 'OK', state: 'Serving', version: '2.42.0', answered: true },
        {
          id: 'n2',
          name: 'backup',
          role: 'Broker',
          tone: 'OK',
          state: 'Standing by',
          version: null,
          versionReason: 'The backup does not report its version.',
          answered: true,
        },
      ],
      truncated: 0,
    },
    ...over,
  };
}

/** What the shell reads on any cluster screen, with the overview answered by `body`. */
export function shellWith(body: () => Response | ClusterOverviewView, system = ARTEMIS_SYSTEM) {
  server.use(
    http.get('*/api/v1/clusters', () =>
      HttpResponse.json(paged([{ id: CLUSTER, name: 'prod', health: 'OK', nodeCount: 2 }])),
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
    http.get(`*/api/v1/clusters/${CLUSTER}/overview`, () => {
      const result = body();
      return result instanceof Response ? result : HttpResponse.json(result);
    }),
  );
}
