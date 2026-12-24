import type { components } from '../../kernel/api/schema.d.ts';
import { answer } from './answers.ts';
import { DECIDING_PLUGIN, NOW_ISO } from './screens.ts';
import { NEVER } from './refusal.ts';

/**
 * What the server would answer about a plugin that decides about approvals, in each state its removal has
 * (`&case=takeover`). The rest of the estate is the one of `answers.ts`.
 */
type S = components['schemas'];

const AT = '2026-12-14T09:20:00Z';

const PLUGIN: S['PluginView'] = {
  id: DECIDING_PLUGIN,
  version: '2.4.0',
  status: 'active',
  installedAt: '2026-10-02T08:00:00Z',
  activatedAt: AT,
  installedBy: 'nadia.rahimi',
  sha256: '5f0c1d9ab3e74c21'.repeat(4),
  rollbackAvailable: false,
  stuck: false,
  dependants: [],
  signerFingerprint: '9d:4e:11:7a',
  signerSubject: 'Acme Software',
  verified: true,
  info: {
    name: DECIDING_PLUGIN,
    title: 'Acme Gate',
    description: 'Decides which changes need a second person.',
    vendor: { name: 'Acme Software', url: 'https://acme.example', email: null },
    license: 'Apache-2.0',
    changeNotes: null,
    since: '2026.10.0',
    until: null,
    restartToActivate: false,
    updateUrl: null,
    requires: [],
    requiresLicense: false,
    contributions: {
      ui: true,
      permissions: [],
      settingKeys: [],
      streamTopics: [],
      mcpTools: [],
      identityProviders: [],
      auditReceive: false,
      auditRetentionHold: false,
    },
  },
};

const PLUGINS: S['PluginsView'] = {
  canInstall: true,
  uploadEnabled: true,
  safeMode: false,
  budget: { inUse: 14, limit: 60, maxConnections: 100, perPlugin: 4 },
  restart: { supervised: true, needed: false, restarting: false, command: '', unreleased: [] },
  plugins: [PLUGIN],
};

const NAMES = [
  'Destructive changes in production',
  'Access changes',
  'Large purges and moves',
  'Topic deletion on us-east-kafka',
  'Offset resets of payment groups',
  'Broker configuration in production',
  'Dead letters of the ledger',
  'Bulk retries over 10,000 messages',
];

const SAYS = [
  'Destructive changes, in production; waits 4 hours; with a second factor',
  'Access changes; waits 1 day',
  'Purges and moves from 1,000 messages; waits 8 hours',
];

const policies = (count: number): S['PolicyTakingOverView'][] =>
  Array.from({ length: count }, (_, i) => ({
    id: `0198c1a0-0000-7000-8000-0000000001${String(i).padStart(2, '0')}`,
    name: i < NAMES.length ? NAMES[i] : `${NAMES[i % NAMES.length]} (${Math.floor(i / NAMES.length) + 1})`,
    version: 1,
    says: SAYS[i % SAYS.length],
  }));

const requests = (count: number): S['CancelledRequestView'][] =>
  Array.from({ length: count }, (_, i) => ({
    id: `0198c1a0-0000-7000-8000-0000000002${String(i).padStart(2, '0')}`,
    type: 'subscription.purge',
    summary: 'Purge a queue',
    requestedBy: 'jonas.weber',
    requestedAt: AT,
  }));

const TAKEOVER: S['PluginApprovalsView'] = {
  pluginId: DECIDING_PLUGIN,
  holdsNow: true,
  needsConfirmation: false,
  policies: policies(3),
  notTaken: [],
  given: [{ roleId: 'r-on-call', role: 'On call', permission: 'approval:decide' }],
  grants: [],
  takenBack: [],
  openRequests: requests(2),
  obstacles: [],
  handedOverAt: AT,
  handedOverBy: 'nadia.rahimi',
  noticeRoutes: [
    {
      channelId: 'ch-on-call',
      channel: 'on-call',
      says: 'when a request is requested; what is asked, by whom and where',
    },
  ],
};

function removal(state: string): S['PluginApprovalsView'] {
  switch (state) {
    case 'nothing':
      return {
        ...TAKEOVER,
        needsConfirmation: true,
        policies: [],
        given: [],
        noticeRoutes: [],
        handedOverAt: null,
        handedOverBy: null,
      };
    case 'partly':
      return {
        ...TAKEOVER,
        needsConfirmation: true,
        policies: policies(2),
        notTaken: [
          { id: null, name: 'Night changes', reason: 'It holds by time of day, which Rahdar cannot do.' },
          { id: null, name: 'Archive topics', reason: 'Its operation type archive.run is not known here.' },
        ],
      };
    case 'obstacles':
      return {
        ...TAKEOVER,
        obstacles: [
          {
            code: 'approver-quorum',
            message: 'A policy needs at least 2 people who may approve, and 1 person may.',
          },
        ],
      };
    case 'many':
      return { ...TAKEOVER, policies: policies(24), openRequests: requests(17) };
    default:
      return TAKEOVER;
  }
}

const AUDIT: S['AuditOutlook'] = {
  pluginId: DECIDING_PLUGIN,
  effect: 'SWITCH',
  running: true,
  startedAt: AT,
  chainEntries: 1_842_330,
  copied: 1_842_330,
  bytes: 1_610_612_736,
  activeHolds: 2,
  destinations: [
    {
      id: '0198c1a0-0000-7000-8000-000000000301',
      name: 'Splunk, production',
      address: 'splunk.eu-west.example:8088',
      paused: false,
      pausedBecause: null,
      waiting: 0,
      lost: 0,
      mayRepeat: false,
    },
    {
      id: '0198c1a0-0000-7000-8000-000000000302',
      name: 'Local forwarder',
      address: '127.0.0.1:6514',
      paused: true,
      pausedBecause: 'It is this machine, which records are never sent to.',
      waiting: 118,
      lost: 0,
      mayRepeat: false,
    },
  ],
  replaces: null,
  differences: null,
  gains: [
    { roleId: 'r-sec', role: 'Security', permission: 'audit:forward', because: 'acme-gate:destinations' },
    { roleId: 'r-sec', role: 'Security', permission: 'audit:hold', because: 'acme-gate:holds' },
  ],
  losses: [{ holder: 'log-export', token: true, permissions: ['acme-gate:destinations'] }],
  policies: [
    { policyId: 'p1', policy: 'Destructive changes in production', added: ['audit-destination.delete'], onlyWith: [] },
  ],
  policiesElsewhere: null,
  alertChannels: ['on-call'],
  notCarried: ['Its monthly report'],
  obstacles: [],
  follows: 'x',
  needsConfirmation: true,
};

/** A plugin that keeps the audit trail, before, during and after it hands over. */
function auditAfter(state: string): S['AuditOutlook'] {
  switch (state) {
    case 'audit-behind':
      return {
        ...AUDIT,
        copied: 1_204_500,
        obstacles: [
          { code: 'not-copied-yet', message: "637,830 entries of the plugin's chain are still to be copied." },
        ],
      };
    case 'audit-holds':
      return { ...AUDIT, effect: 'KEEP_HOLDS', running: false, activeHolds: null, alertChannels: [], notCarried: [] };
    case 'audit-differs':
      return {
        ...AUDIT,
        differences: {
          count: 12,
          entry: 48_211,
          first: 'Audit record 48198 is not what its entry says.',
          kinds: [
            { code: 'RECORD_CHANGED', text: 'Audit record 48198 is not what its entry says.' },
            { code: 'RECORD_NOT_CHAINED', text: 'Audit record 51002 was never chained.' },
          ],
        },
      };
    default:
      return AUDIT;
  }
}

function handOver(state: string): S['AuditHandOverView'] {
  const startedAt = state === 'audit-start' ? null : AT;
  const done = state === 'audit-done';
  return {
    pluginId: DECIDING_PLUGIN,
    startedAt,
    doneAt: done ? NOW_ISO : null,
    outlook: done ? null : { ...auditAfter(state), startedAt },
  };
}

/** The answer in `state`, or `undefined` for what is not about the plugin. */
export function pluginsAnswer(state: string, method: string, url: URL): unknown {
  const path = url.pathname.replace('/api/v1', '');
  if (method !== 'GET') return undefined;
  switch (path) {
    case '/auth/me': {
      if (state === 'signin') return undefined;
      // Signed in just now, so the dialog asks for no password.
      const me = answer(url) as S['MeView'];
      return { ...me, reauthentication: { ...me.reauthentication!, authenticatedAt: NOW_ISO } };
    }
    case '/admin/plugins':
      return PLUGINS;
    case `/admin/plugins/${DECIDING_PLUGIN}/removal`:
      if (state === 'reading') return NEVER;
      return (
        state.startsWith('audit-')
          ? { approvals: null, audit: auditAfter(state) }
          : { approvals: removal(state), audit: null }
      ) satisfies S['PluginRemovalView'];
    case '/audit-hand-overs': {
      const data = state.startsWith('audit-') ? [handOver(state)] : [];
      return { data, page: 1, pageSize: 50, count: data.length, hasNext: false };
    }
    case `/admin/plugins/${DECIDING_PLUGIN}/history`:
      return { data: [], page: 1, pageSize: 50, count: 0, hasNext: false };
    case '/gate/status':
      return {
        armed: true,
        providerId: DECIDING_PLUGIN,
        attached: true,
        breakGlass: false,
        enforcing: true,
        approvers: 4,
        quorate: true,
        ungatedReplicas: 0,
      } satisfies S['GateStatusView'];
    default:
      return undefined;
  }
}
