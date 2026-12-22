import type { ClusterOverviewView, OverviewFigure } from '../features/overview/api.ts';
import { ARTEMIS_SYSTEM } from './wire.ts';

/** Builders of a cluster's overview. They load in a browser: the request mocks are in the feature's `fixtures.ts`. */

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
      silentNodes: [],
    },
    attention: { state: 'OK', items: [], truncated: 0, sources: SOURCES_OK('system', 'alerts', 'stalled') },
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
      arriving: { perSecond: 182.5, state: 'OK', reason: null, atLeast: false },
      leaving: { perSecond: 180, state: 'OK', reason: null, atLeast: false },
    },
    activity: { state: 'OK', items: [], sources: SOURCES_OK('changes', 'alerts', 'events') },
    nodes: {
      clusterWide: false,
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
