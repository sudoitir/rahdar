import type { components } from '../../kernel/api/schema.d.ts';
import {
  frees,
  hold,
  HOLD_ID,
  holdPage,
  pendingRelease,
  released,
  retention,
} from '../../features/auditfeed/fixtures.ts';
import { plan } from '../../features/approvals/fixtures.ts';
import { accessFor } from '../accessSummary.ts';
import { NEVER, Refusal } from './refusal.ts';
import { CLUSTER_IDS } from './screens.ts';

/**
 * What the server would answer about legal holds, in each state their screens have, by name (`&case=empty`); without
 * one, five are active on a trail that is kept for 90 days.
 */
type S = components['schemas'];

const refuse = (slug: string, status: number, detail: string) =>
  new Refusal(status, { type: `https://rahdar.dev/problems/${slug}`, title: slug, status, detail });

const id = (n: number) => `0198c1a0-0000-7000-8000-00000000c1${String(n).padStart(2, '0')}`;
const KAFKA = { clusterId: CLUSTER_IDS['us-east-kafka'] };
const ARTEMIS = { clusterId: CLUSTER_IDS['eu-west-artemis'] };

const HOLDS: S['LegalHoldView'][] = [
  hold({
    id: id(1),
    reason: 'Orders lost on 12 December, incident review with the auditors',
    records: { from: '2026-12-10T00:00:00Z', ...KAFKA },
    clusterName: 'us-east-kafka',
    placedAt: '2026-12-14T08:05:00Z',
    placedBy: 'jonas.weber',
  }),
  hold({
    id: id(2),
    reason: 'Works council request about night changes, until the hearing is over',
    records: { from: '2026-08-15T00:00:00Z', to: '2026-11-15T23:59:59.999999Z', username: 'amira.haddad' },
    placedAt: '2026-11-18T15:40:00Z',
  }),
  hold(),
  hold({
    id: id(4),
    reason: 'External audit 2026: every purge of a dead letter queue',
    records: {
      from: '2026-01-01T00:00:00Z',
      to: '2026-12-31T23:59:59.999999Z',
      action: 'PURGE_QUEUE',
      targetType: 'QUEUE',
      targetName: 'DLQ',
    },
    placedAt: '2026-03-03T10:00:00Z',
  }),
  hold({
    id: id(5),
    reason: 'Former contractor, claim pending',
    records: { username: 'marek.nowak', ...ARTEMIS },
    clusterName: 'eu-west-artemis',
    placedAt: '2026-02-11T13:20:00Z',
    placedBy: 'jonas.weber',
  }),
];
const RELEASED = [
  released({ id: id(11), reason: 'Billing error in September, case 2026-097' }),
  released({
    id: id(12),
    reason: 'Regulator inquiry about access to production',
    records: { from: '2025-11-01T00:00:00Z', to: '2026-01-31T23:59:59.999999Z', ...ARTEMIS },
    clusterName: 'eu-west-artemis',
    releasedAt: '2026-06-01T08:00:00Z',
    releasedBy: 'jonas.weber',
    releaseReason: 'Answered on 29 May. Legal confirmed that nothing is kept any longer.',
  }),
];

const MANY = Array.from({ length: 200 }, (_, n) =>
  hold({ id: id(n), reason: `Case 2026-${String(200 - n).padStart(3, '0')}` }),
);

function freed(state: string): S['ReleasePreviewView'] {
  switch (state) {
    case 'forever':
      return frees({
        retention: retention({ retention: 'forever', cutoff: null }),
        months: frees().months.map(({ month, due }) => ({ month, due: 0, undelivered: 0, later: due, kept: 0 })),
      });
    case 'mixed':
      return frees({
        months: [
          ...frees().months,
          { month: '2026-09', due: 1904, undelivered: 260, later: 1310, kept: 0 },
          { month: '2026-11', due: 0, undelivered: 0, later: 2204, kept: 118 },
          { month: '2026-12', due: 0, undelivered: 0, later: 1480, kept: 0 },
        ],
        atLeast: true,
      });
    case 'unknown':
      return frees({ months: [], atLeast: true });
    case 'refused':
      return frees({
        months: [],
        purgeRefused: 'The plugin acme-archive does not answer, and it may hold audit records.',
      });
    default:
      return frees();
  }
}

const STORES: S['StoresResponse'] = {
  stores: [
    {
      id: 'audit',
      label: 'Audit trail',
      source: 'core',
      retention: '90d',
      defaultRetention: '365d',
      minRetention: '30d',
      maxRetention: 'forever',
      quota: 0,
      quotaUnit: 'ROWS',
      quotaWarnPercent: 80,
      quotaTrims: null,
      rows: 412_800,
      bytes: 318_767_104,
      usageError: null,
      overWarning: false,
      lastPurgeAt: '2026-12-18T03:30:00Z',
      lastPurged: 3120,
      lastPurgeError: null,
    },
  ] as unknown as S['StoresResponse']['stores'],
} as S['StoresResponse'];

const EVENTS: S['AuditEventView'][] = [
  ['2026-12-18T13:58:02.114Z', 'jonas.weber', 'RESET_OFFSETS', 'orders'],
  ['2026-12-17T09:21:40.902Z', 'amira.haddad', 'CREATE_TOPIC', 'orders.retry'],
  ['2026-12-12T02:14:11.030Z', 'marek.nowak', 'PURGE_TOPIC', 'orders'],
  ['2026-12-12T02:13:57.641Z', 'marek.nowak', 'RESET_OFFSETS', 'orders'],
  ['2026-11-15T22:40:19.205Z', 'amira.haddad [token: night-jobs]', 'UPDATE_TOPIC', 'payments'],
  ['2026-11-02T16:02:33.480Z', 'jonas.weber', 'UPDATE_TOPIC', 'payments'],
].map(([ts, username, action, targetName], i) => ({
  id: 900 - i,
  ts,
  username,
  sourceIp: '10.20.4.18',
  requestId: `req-${900 - i}`,
  action,
  targetType: action === 'RESET_OFFSETS' ? 'GROUP' : 'TOPIC',
  targetName,
  outcome: 'SUCCESS',
  dryRun: false,
}));

const only = (...permissions: string[]) => accessFor([{ scopeType: 'GLOBAL', permissions }]);

/** The answer in `state`, or `undefined` for what is not about holds. */
export function holdsAnswer(state: string, method: string, url: URL): unknown {
  const path = url.pathname.replace('/api/v1', '');
  if (path === '/me/access' && state === 'forbidden') {
    return only('user:admin', 'cluster:read', 'environment:read', 'audit:read', 'data:read');
  }
  if (path === '/me/access' && state === 'reader') {
    return only('user:admin', 'cluster:read', 'environment:read', 'data:read', 'data:write');
  }
  if (method === 'POST') {
    if (path === '/data/stores/audit/preview') {
      return {
        rows: 3120,
        bytes: 2_408_448,
        heldRows: null,
        heldRowsAtLeast: false,
        keptLonger: true,
      } satisfies S['PreviewResponse'];
    }
    if (path === '/legal-holds/preview') {
      if (state === 'error') return refuse('internal', 500, 'The records could not be counted.');
      if (state === 'unknown') return { rows: 0, atLeast: true, months: [] };
      if (state === 'nobody') return { rows: 0, atLeast: false, months: [] };
      const months = frees().months.map(({ month, due, kept }) => ({ month, rows: due + kept }));
      return {
        rows: months.reduce((all, { rows }) => all + rows, 0),
        atLeast: false,
        months,
      } satisfies S['LegalHoldPreviewView'];
    }
    if (path === '/operations/types/legal-hold.release/preview') {
      return plan({ type: 'legal-hold.release', outcome: state === 'held' ? 'HOLD' : 'RUN' });
    }
    return undefined;
  }
  switch (path) {
    case '/legal-holds': {
      if (state === 'loading') return NEVER;
      if (state === 'error') return refuse('internal', 500, 'The legal holds could not be read from the database.');
      const data = { empty: [], upgrade: [], full: MANY }[state] ?? HOLDS;
      const over = { active: data.length, instancesWithoutHolds: state === 'upgrade' ? 1 : 0 };
      return holdPage(url.searchParams.get('active') === 'false' ? RELEASED : data, over);
    }
    case '/legal-holds/pending': {
      if (state === 'partial') return refuse('internal', 500, 'The requests could not be read.');
      const data = state === 'waiting' ? [pendingRelease()] : [];
      return { data, page: 1, pageSize: 50, count: data.length, hasNext: false };
    }
    case '/legal-holds/retention':
      if (state === 'loading') return NEVER;
      if (state === 'forever') return retention({ retention: 'forever', cutoff: null });
      if (state === 'failed')
        return retention({ lastPurgeError: 'The purge stopped: the database did not answer in time.' });
      return retention();
    case `/legal-holds/${HOLD_ID}`:
      if (state === 'loading') return NEVER;
      if (state === 'error') return refuse('internal', 500, 'The legal hold could not be read from the database.');
      if (state === 'gone') return refuse('not-found', 404, 'There is no such hold.');
      if (state === 'mixed') return hold({ records: { from: '2026-06-01T00:00:00Z', username: 'jonas.weber' } });
      return state === 'released' ? released() : hold();
    case `/legal-holds/${HOLD_ID}/release-preview`:
      return freed(state);
    case '/users':
    case '/service-accounts':
      return { data: [], page: 1, pageSize: 500, count: 0, hasNext: false };
    case '/data/stores':
      return STORES;
    case `/clusters/${CLUSTER_IDS['us-east-kafka']}/audit`:
      return { data: EVENTS, page: 1, pageSize: 100, count: EVENTS.length, hasNext: false, mayLag: false };
    default:
      return undefined;
  }
}
