import { paged } from '../../kernel/api/paging.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { NEVER, Refusal } from './refusal.ts';
import { CLUSTER_IDS } from './screens.ts';

/** What the server would answer about service accounts, in each state their screen has, by name (`&case=empty`). */
type S = components['schemas'];

const id = (n: number) => `0198c1a0-0000-7000-8000-00000000e${String(n).padStart(3, '0')}`;
const ROLE = { OPERATOR: id(101), VIEWER: id(102) };
const on = (roleName: keyof typeof ROLE, cluster?: keyof typeof CLUSTER_IDS): S['GrantSummary'] => ({
  roleId: ROLE[roleName],
  roleName,
  scopeType: cluster ? 'CLUSTER' : 'GLOBAL',
  scopeId: cluster ? CLUSTER_IDS[cluster] : null,
});

const ACCOUNTS: S['ServiceAccountView'][] = [
  {
    id: id(1),
    name: 'capacity-report',
    disabled: false,
    createdAt: '2026-11-03T08:12:00Z',
    createdBy: 'jonas.weber',
    grants: [on('VIEWER')],
  },
  {
    id: id(2),
    name: 'orders-deploy-pipeline',
    disabled: false,
    createdAt: '2026-10-19T13:40:00Z',
    createdBy: 'nadia.rahimi',
    grants: [on('OPERATOR', 'us-east-kafka'), on('OPERATOR', 'eu-west-artemis'), on('VIEWER')],
  },
  {
    id: id(3),
    name: 'payments-replay-job',
    disabled: true,
    createdAt: '2026-08-02T10:05:00Z',
    createdBy: null,
    grants: [],
  },
];

const token = (over: Partial<S['TokenView']>): S['TokenView'] => ({
  id: id(11),
  name: 'github-actions',
  owner: 'orders-deploy-pipeline',
  prefix: 'as_7Kq2',
  createdAt: '2026-10-19T13:42:00Z',
  expiresAt: '2027-01-17T13:42:00Z',
  lastUsedAt: '2026-12-18T14:02:11Z',
  revokedAt: null,
  previousValidUntil: null,
  grants: ['cluster:view', 'queue:purge'].map((action) => ({
    action,
    scopeType: 'CLUSTER',
    scopeId: CLUSTER_IDS['us-east-kafka'],
  })),
  mcpTools: [],
  stale: false,
  ...over,
});

const TOKENS = [
  token({}),
  token({ id: id(12), name: 'staging-smoke', prefix: 'as_Zp81', lastUsedAt: null, stale: true }),
];

const PERMISSIONS: S['PermissionView'][] = [
  ['cluster:view', 'See clusters'],
  ['queue:purge', 'Purge queues'],
  ['message:send', 'Send messages'],
].map(([action, label]) => ({
  action,
  label,
  featureId: 'clusters',
  featureTitle: 'Clusters',
  scope: 'CLUSTER',
  resourceTypes: [],
  requires: [],
}));

const ROLES: S['RoleView'][] = (['OPERATOR', 'VIEWER'] as const).map((name) => ({
  id: ROLE[name],
  name,
  builtin: true,
  permissions: ['cluster:view'],
  requiresMfa: false,
  teamAssignable: false,
}));

export function serviceAccountsAnswer(state: string, method: string, url: URL): unknown {
  if (method !== 'GET') return undefined;
  const path = url.pathname.replace('/api/v1', '');
  if (/^\/tokens\/service-accounts\/[^/]+$/.test(path)) return paged(TOKENS);
  switch (path) {
    case '/service-accounts':
      if (state === 'loading') return NEVER;
      if (state === 'error') {
        const detail = 'The service accounts could not be read from the database.';
        const type = 'https://rahdar.dev/problems/internal';
        return new Refusal(500, { type, title: 'internal', status: 500, detail });
      }
      return paged(state === 'empty' ? [] : ACCOUNTS);
    case '/roles':
      return paged(ROLES);
    case '/permissions':
      return paged(PERMISSIONS);
    case '/mcp/tools':
      return paged([]);
    default:
      return undefined;
  }
}
