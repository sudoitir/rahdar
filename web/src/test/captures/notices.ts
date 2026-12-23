import type { components } from '../../kernel/api/schema.d.ts';
import { accessFor } from '../accessSummary.ts';
import { answer } from './answers.ts';
import { NEVER, Refusal } from './refusal.ts';
import { CLUSTER_IDS, DECIDING_PLUGIN } from './screens.ts';

/**
 * What the server would answer about what channels are told of approval requests, in each state the screen has; by name
 * (`&case=limited`), and without one two of four channels are told something.
 */
type S = components['schemas'];
type Route = S['ApprovalNoticeRouteView'];

const channel = (id: string, name: string, kind: string, enabled = true) => ({
  id,
  name,
  kind,
  config: '{}',
  enabled,
  hasSecret: true,
  boundRuleCount: 2,
  health: null,
});
const CHANNELS = [
  channel('ch-audit', 'audit-archive', 'WEBHOOK'),
  channel('ch-on-call', 'on-call', 'PAGERDUTY'),
  channel('ch-ops', 'platform-operations', 'SLACK'),
  channel('ch-mail', 'team-leads', 'EMAIL'),
];

function route(id: string, over: Partial<Route> = {}): Route {
  const of = CHANNELS.find((one) => one.id === id)!;
  return {
    channelId: id,
    channel: of.name,
    channelKind: of.kind,
    channelEnabled: true,
    events: ['REQUESTED', 'EXPIRED', 'FAILED', 'REFUSED', 'OUTCOME_UNKNOWN'],
    content: 'SUMMARY',
    environmentIds: [],
    clusterIds: [],
    state: 'SENDING',
    standsAsideFor: null,
    alsoToldBy: null,
    linked: true,
    updatedAt: '2026-12-15T16:42:00Z',
    updatedBy: 'nadia.rahimi',
    ...over,
  };
}
const CLUSTERS = [CLUSTER_IDS['eu-west-artemis'], CLUSTER_IDS['us-east-kafka']];

function routes(state: string): Route[] {
  switch (state) {
    case 'none':
      return [];
    case 'limited':
      return [route('ch-ops', { clusterIds: CLUSTERS, linked: false })];
    case 'unheard':
      return [route('ch-mail', { events: ['APPROVED', 'REJECTED'] })];
    case 'plugin': {
      const standsAsideFor = DECIDING_PLUGIN;
      return [
        route('ch-on-call', { state: 'WAITING', standsAsideFor }),
        route('ch-ops', { alsoToldBy: DECIDING_PLUGIN }),
        route('ch-mail', { state: 'STANDS_ASIDE', standsAsideFor, content: 'MINIMAL' }),
      ];
    }
    case 'stopped':
      return [
        route('ch-on-call', { state: 'PLUGIN_NOT_RUNNING', standsAsideFor: DECIDING_PLUGIN }),
        route('ch-ops', { channelEnabled: false }),
      ];
    default:
      return [
        route('ch-on-call'),
        route('ch-ops', { events: ['REQUESTED', 'APPROVED', 'REJECTED'], clusterIds: CLUSTERS, content: 'MINIMAL' }),
      ];
  }
}

/** The answer in `state`, or `undefined` for what is not about channels. */
export function noticesAnswer(state: string, method: string, url: URL): unknown {
  const path = url.pathname.replace('/api/v1', '');
  if (method !== 'GET') return undefined;
  switch (path) {
    case '/me/access':
    case '/auth/me': {
      if (state !== 'reader' && state !== 'forbidden') return undefined;
      const permissions = [
        'settings:read',
        'cluster:read',
        'environment:read',
        ...(state === 'reader' ? ['alert:read'] : []),
      ];
      if (path === '/me/access') {
        return accessFor([{ scopeType: 'GLOBAL', permissions }], url.searchParams.get('clusterId'));
      }
      return { ...(answer(url) as S['MeView']), grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions }] };
    }
    // The section is one of the Settings page, which reads them.
    case '/settings':
      return { settings: {} } satisfies S['SettingsResponse'];
    case '/channels': {
      const data =
        state === 'empty'
          ? []
          : CHANNELS.map((one) => ({ ...one, enabled: state !== 'stopped' || one.id !== 'ch-ops' }));
      return { data, page: 1, pageSize: 500, count: data.length, hasNext: false };
    }
    case '/approval-notice-routes':
      if (state === 'loading') return NEVER;
      if (state === 'error') {
        return new Refusal(500, {
          type: 'https://rahdar.dev/problems/internal',
          title: 'internal',
          status: 500,
          detail: 'What channels are told could not be read from the database.',
        });
      }
      return { data: state === 'empty' ? [] : routes(state), pageSize: 500, hasNext: false, next: null };
    default:
      return undefined;
  }
}
