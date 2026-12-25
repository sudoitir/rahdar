import type { components } from '../../kernel/api/schema.d.ts';
import { detail } from '../../kernel/approvals/fixtures.ts';
import { operationDetail } from '../../kernel/operations/fixtures.ts';
import { pendingChange, plan, policy } from '../../features/approvals/fixtures.ts';
import { accessFor } from '../accessSummary.ts';
import { activityOf, trialsOf } from './changes.ts';
import { pluginsAnswer } from './plugins.ts';
import { NEVER, Refusal } from './refusal.ts';
import { operationIn, requestIn } from './requests.ts';
import { CLUSTER_IDS, DECIDING_PLUGIN, POLICY, IMPORT_DELETES, WAITING_REQUEST } from './screens.ts';

/**
 * What the server would answer about approvals, in each state their screens have. The rest of the estate is the one of
 * `answers.ts`. A screen asks for a state by name (`&case=empty`); without one, three policies are in force.
 */
type S = components['schemas'];

const refuse = (slug: string, status: number, detailText: string) =>
  new Refusal(status, { type: `https://rahdar.dev/problems/${slug}`, title: slug, status, detail: detailText });

const POLICIES: S['ApprovalPolicyView'][] = [
  policy({
    id: '0198c1a0-0000-7000-8000-0000000000b2',
    name: 'Access changes',
    traits: ['ACCESS_CONTROL'],
    environmentIds: [],
    tolerancePct: 0,
    mfaRequired: true,
    changedAt: '2026-12-02T11:05:00Z',
    changedBy: 'jonas.weber',
  }),
  policy({ version: 3, ttlSeconds: 14_400, mfaRequired: true, changedBy: 'nadia.rahimi' }),
  policy({
    id: '0198c1a0-0000-7000-8000-0000000000b3',
    version: 2,
    name: 'Large purges and moves',
    types: ['message.delete', 'message.move', 'subscription.purge', 'transfer.execute'],
    traits: [],
    environmentIds: [],
    minCount: 1000,
    ttlSeconds: 28_800,
    changedAt: '2026-12-15T16:42:00Z',
    changedBy: 'jonas.weber',
  }),
];
/** One policy for each cluster of an environment: together they still leave out what is registered there next. */
const ON_CLUSTERS = (['eu-west-artemis', 'us-east-kafka', 'ap-south-rabbitmq', 'eu-north-activemq'] as const).map(
  (cluster, i) =>
    policy({ id: `c${i}`, name: `Destructive on ${cluster}`, environmentIds: [], clusterIds: [CLUSTER_IDS[cluster]] }),
);
const VERSIONS = [
  POLICIES[1],
  policy({ version: 2, ttlSeconds: 14_400, changedAt: '2026-12-08T08:12:00Z', changedBy: 'jonas.weber' }),
  policy({ version: 1, environmentIds: [], changedAt: '2026-12-01T15:30:00Z', changedBy: 'jonas.weber' }),
];
const PENDING = [
  pendingChange({
    requestId: '0198c1a0-0000-7000-8000-0000000000d3',
    type: 'approval-policy.create',
    policyId: null,
    summary: 'Create approval policy "Settings changes"',
    requestedBy: 'jonas.weber',
  }),
  pendingChange({ requestedBy: 'jonas.weber', requestedAt: '2026-12-18T12:51:00Z' }),
];

const TYPES = [
  ...['alert-rule.create', 'alert-rule.delete', 'approval-policy.create', 'approval-policy.delete', 'bulk.execute'],
  ...['cluster.delete', 'cluster.register', 'connection.close', 'destination.truncate', 'kafka.group.delete'],
  ...['kafka.topic.delete', 'message.delete', 'message.move', 'message.retry', 'role.update', 'settings.apply'],
  ...['subscription.delete', 'subscription.pause', 'subscription.purge', 'subscription.seek', 'transfer.execute'],
  ...['user.create', 'user.grant', 'user.revoke'],
];

const GATE: S['GateStatusView'] = {
  armed: true,
  providerId: 'builtin',
  attached: true,
  breakGlass: false,
  enforcing: true,
  approvers: 4,
  quorate: true,
  ungatedReplicas: 0,
};
const OFF: S['GateStatusView'] = {
  ...GATE,
  armed: false,
  providerId: null,
  attached: false,
  enforcing: false,
  approvers: 0,
  quorate: false,
  policyApprovers: 4,
};

const cursorPage = <T>(data: T[]) => ({ data, pageSize: 500, hasNext: false, next: null });

const REQUEST = detail(
  {
    mfaVerified: true,
    traits: ['DESTRUCTIVE'],
    display: [
      { label: 'Mode', from: null, to: 'move' },
      { label: 'From', from: null, to: 'ledger.postings on eu-west-artemis' },
      { label: 'To', from: null, to: 'ledger.postings.replay on eu-west-artemis' },
    ],
    effect: { count: 61_218, unit: 'messages', detail: null },
    environmentId: policy().environmentIds[0],
    policy: { id: POLICY, version: '3', name: POLICIES[1].name },
    policyRule: {
      ttlSeconds: 14_400,
      tolerancePct: 10,
      mfaRequired: true,
      policies: [
        { id: POLICY, version: 3, name: POLICIES[1].name },
        { id: POLICIES[2].id, version: 2, name: POLICIES[2].name },
      ],
    },
    alsoActsOn: [],
    approverHint: 'Anyone who may approve on each of its clusters',
    clusterName: 'eu-west-artemis',
    environmentName: 'production',
    approvers: { usernames: ['ines.moreau', 'nadia.rahimi'], more: false },
    events: [
      {
        seq: 1,
        kind: 'REQUESTED',
        actorId: 'u-jonas',
        actorUsername: 'jonas.weber',
        detail: null,
        at: '2026-12-18T13:58:00Z',
      },
    ],
  },
  {
    id: WAITING_REQUEST,
    type: 'transfer.execute',
    summary:
      'Move messages from queue ledger.postings on eu-west-artemis to queue ledger.postings.replay on eu-west-artemis',
    requesterUsername: 'jonas.weber',
    clusterId: CLUSTER_IDS['eu-west-artemis'],
    requestedAt: '2026-12-18T13:58:00Z',
    expiresAt: '2026-12-18T17:58:00Z',
  },
);

function request(state: string): S['HeldOperationDetailView'] {
  if (state === 'nobody') {
    return {
      ...REQUEST,
      mine: true,
      approvers: { usernames: [], more: false },
      canDecide: false,
      canCancel: true,
      decideRefusal: 'You made this request, so someone else must decide it.',
      noApprover:
        'Nobody else may approve this now, so it waits until it expires. Another administrator can give a' +
        ' second person the approver permission on every cluster it acts on. If you do that yourself, nobody may' +
        ' approve it any more.',
    };
  }
  if (state === 'factor') return { ...REQUEST, mfaVerified: false };
  // A plugin held it, so what it asks is not known here.
  if (state === 'plugin') return { ...REQUEST, policyRule: null, alsoActsOn: [], approvers: null };
  return REQUEST;
}

function gate(state: string): S['GateStatusView'] {
  switch (state) {
    case 'approver':
      return { ...OFF, policyApprovers: 1 };
    case 'empty':
    case 'release':
      return OFF;
    case 'plugin':
    case 'manager':
      return { ...GATE, providerId: DECIDING_PLUGIN };
    case 'bypassed':
      return { ...GATE, breakGlass: true };
    case 'bypassed-empty':
      return { ...OFF, breakGlass: true };
    case 'ungated':
      return { ...GATE, ungatedReplicas: 1 };
    default:
      return GATE;
  }
}

function preview(state: string, type: string): unknown {
  if (state === 'approver') {
    return refuse(
      'approver-quorum',
      409,
      'A policy needs at least 2 people who may approve, and 1 person may. Grant approval:decide for the whole' +
        ' installation to more people first.',
    );
  }
  if (state === 'release') {
    return refuse(
      'approval-releases-differ',
      409,
      'An older release still runs (2026.11.4 on rahdar-2) and would run changes without approval. Finish the' +
        ' upgrade, then create the policy.',
    );
  }
  // Break-glass runs it at once, and the effect goes on saying what the policy covers.
  if (state === 'bypassed') return plan({ type, outcome: 'RUN' });
  if (state === 'empty' || state === 'bypassed-empty') {
    return plan({
      outcome: 'RUN',
      effect: {
        count: 1,
        unit: 'policies',
        detail:
          'This is the first policy. From now on, changes to policies, to who may approve and to approval providers' +
          ' need a second person too.',
      },
    });
  }
  return plan({ type, cancelsRequests: state === 'last' ? 3 : null });
}

/** What importing a file would do, by what the file and the installation are like. */
function imported(state: string): unknown {
  const fate = (over: Partial<S['ImportedPolicyView']>): S['ImportedPolicyView'] => ({
    id: POLICIES[0].id,
    name: 'Access changes',
    version: 1,
    outcome: 'NEW',
    versionsAdded: 1,
    reason: null,
    ...over,
  });
  const list = [
    fate({ id: 'n1', name: 'Topic deletion on us-east-kafka', versionsAdded: 4, version: 4 }),
    fate({ id: 'n2', name: 'Settings changes' }),
    fate({ id: POLICIES[2].id, name: POLICIES[2].name, outcome: 'EXTENDED', versionsAdded: 2, version: 4 }),
    fate({ id: IMPORT_DELETES, name: 'Broker configuration in staging', outcome: 'EXTENDED', version: 3 }),
    fate({ id: POLICIES[1].id, name: POLICIES[1].name, outcome: 'NEWER_HERE', versionsAdded: 0, version: 3 }),
    fate({ outcome: 'UNCHANGED', versionsAdded: 0 }),
  ];
  const leftOut = fate({
    id: 'n3',
    name: 'Night changes',
    outcome: 'LEFT_OUT',
    versionsAdded: 0,
    version: 2,
    reason: 'Version 2: "archive.run" is no operation type that is known here.',
  });
  const plain = { staged: false, stored: false, grants: [], notificationRoutes: [] };
  const noPlugin =
    'No plugin decides now, so there is nothing to take over. Set what the channel is told on the channel instead.';
  switch (state) {
    case 'same':
      return { ...plain, policies: [fate({ outcome: 'UNCHANGED', versionsAdded: 0 })] };
    case 'plugin':
    case 'manager':
      return {
        ...plain,
        staged: true,
        policies: [list[0], list[1]],
        grants: [
          {
            roleId: 'r1',
            role: 'On call',
            heldPermission: 'acme-gate:decide',
            permission: 'approval:decide',
            users: 6,
          },
          {
            roleId: 'r2',
            role: 'Platform',
            heldPermission: 'acme-gate:manage',
            permission: 'approval:manage',
            users: 2,
          },
        ],
        notificationRoutes: [
          { channelId: 'c1', channel: 'on-call', outcome: 'NEW', reason: null },
          {
            channelId: 'c2',
            channel: 'platform-operations',
            outcome: 'KEPT_HERE',
            reason: 'Somebody made its route here.',
          },
          { channelId: 'c3-91b0c3d4', channel: null, outcome: 'LEFT_OUT', reason: 'There is no such channel here.' },
        ],
      };
    default:
      return {
        ...plain,
        policies: [...list, leftOut],
        notificationRoutes: [{ channelId: 'c1', channel: null, outcome: 'LEFT_OUT', reason: noPlugin }],
      };
  }
}

const APPROVERS: S['ApproverView'][] = [
  { username: 'daniel.kovacs', roles: ['Messaging lead'] },
  { username: 'ines.moreau', roles: ['Messaging lead'] },
  { username: 'mira.okafor', roles: ['Messaging lead'] },
  { username: 'nadia.rahimi', roles: ['ADMIN'] },
];

/** What waits: two of others, and one of the reader's own. */
const WAITS: readonly (readonly ['DECIDABLE' | 'MINE', Partial<S['HeldOperationSummaryView']>])[] = [
  [
    'DECIDABLE',
    { id: WAITING_REQUEST, approvers: { usernames: APPROVERS.map(({ username }) => username), more: false } },
  ],
  [
    'DECIDABLE',
    {
      id: 'w2',
      type: 'user.grant',
      summary: 'Give mira.okafor the role On call',
      requesterId: 'u-ines',
      requesterUsername: 'ines.moreau',
      clusterId: null,
      requestedAt: '2026-12-18T11:20:00Z',
      expiresAt: '2026-12-19T11:20:00Z',
      approvers: { usernames: ['daniel.kovacs', 'mira.okafor', 'nadia.rahimi'], more: false },
    },
  ],
  [
    'MINE',
    {
      id: 'w3',
      type: 'subscription.seek',
      summary: 'Reset the offsets of analytics on us-east-kafka',
      requesterId: '0198c1a0-0000-7000-8000-0000000000a1',
      requesterUsername: 'nadia.rahimi',
      clusterId: CLUSTER_IDS['us-east-kafka'],
      requestedAt: '2026-12-18T12:46:00Z',
      expiresAt: '2026-12-18T16:46:00Z',
      approvers: { usernames: ['daniel.kovacs', 'ines.moreau', 'mira.okafor'], more: false },
    },
  ],
];

/** The answer in `state`, or `undefined` for what is not about approvals; `sent` is the body of a request that has one. */
export function approvalsAnswer(state: string, method: string, url: URL, sent?: unknown): unknown {
  const path = url.pathname.replace('/api/v1', '');
  const none = ['empty', 'approver', 'release', 'bypassed-empty'].includes(state);
  if (method === 'POST') {
    if (path === '/approval-policies/import') return imported(state);
    if (path === '/approval-policies/trial') {
      const { policies } = JSON.parse(String(sent)) as S['PolicyTrialRequest'];
      return trialsOf(policies, none ? [] : POLICIES);
    }
    const type = /^\/operations\/types\/([^/]+)\/preview$/.exec(path)?.[1];
    return type ? preview(state, type) : undefined;
  }
  switch (path) {
    case '/gate/status':
      return gate(state);
    case '/gate/operations':
      return { items: TYPES.map((type) => ({ type, version: 1, mode: 'ON_APPROVAL' as const })) };
    case '/me/access':
      if (state !== 'forbidden' && state !== 'manager') return undefined;
      return accessFor(
        [
          {
            scopeType: 'GLOBAL',
            permissions: [state === 'manager' ? 'approval:manage' : 'user:admin', 'cluster:read', 'environment:read'],
          },
        ],
        url.searchParams.get('clusterId'),
      );
    case '/approval-policies/activity': {
      if (state === 'uncounted') return refuse('internal', 500, 'The changes could not be counted.');
      const waiting = none || state === 'idle' || state === 'bypassed' ? 0 : WAITS.length;
      return {
        ...activityOf(none ? [] : POLICIES),
        waiting,
        oldestWaitingAt: waiting > 0 ? '2026-12-18T11:20:00Z' : null,
        approvers: state === 'approver' ? APPROVERS.slice(3) : APPROVERS,
        moreApprovers: false,
      } satisfies S['ApprovalActivityView'];
    }
    case '/environments':
      return state === 'placeless' ? refuse('internal', 500, 'The environments could not be read.') : undefined;
    case '/held-operations': {
      if (state === 'uncounted') return refuse('internal', 500, 'The requests could not be read.');
      const scope = url.searchParams.get('scope');
      const own = none || state === 'idle' || state === 'bypassed' ? [] : WAITS.filter(([whose]) => whose === scope);
      return { items: own.map(([, row]) => ({ ...REQUEST.operation, ...row })), next: null };
    }
    case '/approval-policies':
      if (state === 'loading') return NEVER;
      if (state === 'error') return refuse('internal', 500, 'The policies could not be read from the database.');
      if (state === 'last') return cursorPage([POLICIES[1]]);
      if (state === 'clusters') return cursorPage([POLICIES[0], ...ON_CLUSTERS]);
      return cursorPage(none ? [] : POLICIES);
    case '/approval-policies/pending':
      if (state === 'partial') return refuse('internal', 500, 'The requests could not be read.');
      return { data: state === 'waiting' ? PENDING : [], page: 1, pageSize: 50, count: 0, hasNext: false };
    case `/approval-policies/${POLICY}/versions`:
      if (state === 'loading') return NEVER;
      if (state === 'error') return refuse('internal', 500, 'The policy could not be read from the database.');
      if (state === 'deleted')
        return cursorPage([
          { ...VERSIONS[0], version: 4, deleted: true, changedAt: '2026-12-16T10:20:00Z' },
          ...VERSIONS,
        ]);
      return cursorPage(VERSIONS);
    case `/operations/${WAITING_REQUEST}`:
      return (
        operationIn(state) ??
        operationDetail({ steps: [] }, { id: WAITING_REQUEST, held: true, state: 'HELD', endedAt: null })
      );
    case `/held-operations/${WAITING_REQUEST}`:
      return requestIn(state) ?? request(state);
    default:
      // The plugin that decides has handed its policies over.
      return state === 'plugin' ? pluginsAnswer('takeover', method, url) : undefined;
  }
}
