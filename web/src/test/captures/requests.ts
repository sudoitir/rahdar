import type { components } from '../../kernel/api/schema.d.ts';
import type { HeldOperationDetail, HeldOperationSummary } from '../../kernel/approvals/api.ts';
import type { OperationDetail } from '../../kernel/operations/api.ts';
import { CLUSTER_IDS, POLICY, WAITING_REQUEST } from './screens.ts';

/**
 * Approval requests as the server words them, one for each kind of change an approver weighs and each way one ends. A
 * case that ends has the run it started too.
 */
type S = components['schemas'];

const ASKED = '2026-12-18T13:58:00Z';
const DECIDED = '2026-12-18T14:04:00Z';
const RAN = '2026-12-18T14:04:03Z';
const PRODUCTION = 'production';

const step = (seq: number, kind: string, actorUsername: string | null, at: string, detail: string | null = null) => ({
  seq,
  kind,
  actorId: actorUsername ? `u-${actorUsername}` : null,
  actorUsername,
  detail,
  at,
});

function request(over: Partial<HeldOperationDetail>, operation: Partial<HeldOperationSummary>): HeldOperationDetail {
  return {
    operation: {
      id: WAITING_REQUEST,
      type: 'subscription.purge',
      state: 'HELD',
      summary: 'Purge queue orders.dlq on eu-west-artemis',
      requesterId: 'u-jonas.weber',
      requesterUsername: 'jonas.weber',
      authKind: 'SESSION',
      clusterId: CLUSTER_IDS['eu-west-artemis'],
      requestedAt: ASKED,
      expiresAt: '2026-12-18T17:58:00Z',
      approverUsername: null,
      decidedAt: null,
      finishedAt: null,
      ...operation,
    },
    typeVersion: 2,
    mode: 'ON_APPROVAL',
    traits: ['DESTRUCTIVE'],
    environmentId: '0198c1a0-0000-7000-8000-0000000000e1',
    display: [
      { label: 'Cluster', from: null, to: 'eu-west-artemis' },
      { label: 'Queue', from: null, to: 'orders.dlq' },
    ],
    params: '{"queue":"orders.dlq"}',
    paramsHash: 'hash-1',
    version: 1,
    tokenName: null,
    effect: {
      count: 18_240,
      unit: 'messages',
      detail: '18,240 messages in orders.dlq on eu-west-artemis will be deleted for good.',
    },
    policy: { id: POLICY, version: '3', name: 'Destructive changes in production' },
    policyRule: {
      ttlSeconds: 14_400,
      tolerancePct: 10,
      mfaRequired: true,
      policies: [{ id: POLICY, version: 3, name: 'Destructive changes in production' }],
    },
    alsoActsOn: [],
    noApprover: null,
    approverHint: 'Anyone who may approve on each of its clusters',
    clusterName: 'eu-west-artemis',
    environmentName: PRODUCTION,
    approvers: { usernames: ['ines.moreau', 'nadia.rahimi'], more: false },
    hindsight: null,
    approverId: null,
    decisionReason: null,
    outcomeDetail: null,
    link: `/operations/${WAITING_REQUEST}`,
    events: [step(1, 'REQUESTED', 'jonas.weber', ASKED)],
    mine: false,
    canDecide: true,
    decideRefusal: null,
    canCancel: false,
    mfaVerified: true,
    requesterLacksPermission: false,
    ...over,
  };
}

const PURGE = request({}, {});

const CLOSED = { canDecide: false, approvers: null, requesterLacksPermission: null } as const;
const decided = (state: HeldOperationSummary['state'], finishedAt: string | null = RAN) => ({
  state,
  approverUsername: 'ines.moreau',
  decidedAt: DECIDED,
  finishedAt,
});
const RUN_EVENTS = (kind: string, detail: string | null = null) => [
  step(1, 'REQUESTED', 'jonas.weber', ASKED),
  step(2, 'APPROVED', 'ines.moreau', DECIDED),
  step(3, 'EXECUTING', null, DECIDED),
  step(4, kind, null, RAN, detail),
];

const SETTING = request(
  {
    traits: ['SETTINGS'],
    typeVersion: 1,
    display: [
      { label: 'Cluster', from: null, to: 'us-east-kafka' },
      { label: 'Topic', from: null, to: 'orders.events' },
      { label: 'cleanup.policy', from: 'compact', to: 'delete' },
      { label: 'retention.ms', from: '604800000 (7 days)', to: '3600000 (1 hour)' },
      { label: 'segment.bytes', from: '1048576 (1 MiB)', to: '1073741824 (1 GiB), the default' },
    ],
    effect: { count: 3, unit: 'settings', detail: null },
    clusterName: 'us-east-kafka',
  },
  {
    type: 'destination.update-config',
    summary: 'Change the settings of topic orders.events on us-east-kafka',
    clusterId: CLUSTER_IDS['us-east-kafka'],
    authKind: 'TOKEN',
  },
);

const ROLE = request(
  {
    traits: ['ACCESS_CONTROL'],
    typeVersion: 1,
    display: [
      { label: 'Role', from: 'Operator', to: 'Operator' },
      { label: 'Permissions gained', from: null, to: 'message:delete, subscription:purge' },
      { label: 'Permissions lost', from: 'message:send', to: null },
      { label: 'Requires a second factor', from: 'no', to: 'yes' },
    ],
    effect: {
      count: 1,
      unit: 'role',
      detail:
        'Everyone who holds it gains 2 permissions and loses 1. It has 7 grants outside teams. The sessions of everyone who' +
        ' holds it end.',
    },
    environmentId: null,
    environmentName: null,
    clusterName: null,
    policy: { id: 'p-access', version: '1', name: 'Access changes' },
    policyRule: {
      ttlSeconds: 14_400,
      tolerancePct: 0,
      mfaRequired: true,
      policies: [{ id: 'p-access', version: 1, name: 'Access changes' }],
    },
  },
  { type: 'role.update', summary: 'Change role Operator', clusterId: null },
);

const BULK_ERROR =
  '34 of 37 queues succeeded.\nBroker eu-west-2 did not answer: orders.eu.audit, orders.eu.retry.\n' +
  'The permission subscription:purge on this queue is no longer held, so it was not acted on: orders.eu.failed.';
const BULK = request(
  {
    traits: ['BULK', 'DESTRUCTIVE'],
    typeVersion: 1,
    display: [
      { label: 'Cluster', from: null, to: 'eu-west-artemis' },
      {
        label: 'Queues',
        from: null,
        to: 'orders.eu.audit, orders.eu.confirmed, orders.eu.created, orders.eu.expired, orders.eu.failed and 32 more',
      },
      { label: 'Continue after a failure', from: null, to: 'yes' },
    ],
    params: '{"runId":"0198c1a0-0000-7000-8000-0000000000f1"}',
    effect: { count: 37, unit: 'queues', detail: 'About 61,402 messages will be deleted for good.' },
  },
  { type: 'bulk.execute', summary: 'Purge 37 queues on eu-west-artemis' },
);

const NEW_POLICY = request(
  {
    traits: ['ACCESS_CONTROL', 'GATE_INTEGRITY'],
    typeVersion: 1,
    display: [
      { label: 'Name', from: null, to: 'Deletes in production' },
      { label: 'Kinds of change', from: null, to: 'Destructive' },
      { label: 'Environments', from: null, to: 'production' },
      { label: 'Messages or records, at least', from: null, to: '1,000' },
      { label: 'Waits at most', from: null, to: '4 hours' },
      { label: 'May affect more than approved', from: null, to: 'up to 10%' },
      { label: 'Second factor', from: null, to: 'required' },
    ],
    effect: {
      count: 1,
      unit: 'policies',
      detail: 'Destructive changes in production, from 1,000 messages or records, will wait for a second person.',
    },
    environmentId: null,
    environmentName: null,
    clusterName: null,
    policy: { id: 'integrity', version: '1', name: 'Gate integrity' },
    policyRule: {
      ttlSeconds: 14_400,
      tolerancePct: 0,
      mfaRequired: false,
      policies: [{ id: 'integrity', version: 1, name: 'Gate integrity' }],
    },
    hindsight: {
      since: '2026-11-18T14:00:00Z',
      changes: 212,
      heldBefore: null,
      held: 14,
      untold: 31,
      examples: [
        {
          id: '0198c1a0-0000-7000-8000-0000000000e7',
          summary: 'Purge queue ledger.postings.dlq on eu-west-artemis',
          at: '2026-12-17T09:12:00Z',
        },
        {
          id: '0198c1a0-0000-7000-8000-0000000000e8',
          summary: 'Delete 4,120 messages on queue payments.retry on eu-west-artemis',
          at: '2026-12-14T16:40:00Z',
        },
        {
          id: '0198c1a0-0000-7000-8000-0000000000e9',
          summary: 'Purge 12 queues on eu-west-artemis',
          at: '2026-12-09T07:31:00Z',
        },
      ],
    },
  },
  { type: 'approval-policy.create', summary: 'Create approval policy "Deletes in production"', clusterId: null },
);

const REQUESTS: Readonly<Record<string, HeldOperationDetail>> = {
  purge: PURGE,
  setting: { ...SETTING, tokenName: 'release-pipeline' },
  role: ROLE,
  bulk: BULK,
  policy: NEW_POLICY,
  near: {
    ...PURGE,
    operation: { ...PURGE.operation, requestedAt: '2026-12-18T10:11:00Z', expiresAt: '2026-12-18T14:11:00Z' },
  },
  mine: {
    ...PURGE,
    mine: true,
    canDecide: false,
    canCancel: true,
    decideRefusal: 'You made this request.',
    approvers: { usernames: ['ines.moreau', 'marek.nowak'], more: false },
    operation: { ...PURGE.operation, requesterId: 'u-nadia', requesterUsername: 'nadia.rahimi' },
  },
  approved: {
    ...PURGE,
    ...CLOSED,
    operation: { ...PURGE.operation, ...decided('SUCCEEDED') },
    events: RUN_EVENTS('SUCCEEDED'),
  },
  rejected: {
    ...PURGE,
    ...CLOSED,
    operation: { ...PURGE.operation, ...decided('REJECTED', DECIDED) },
    decisionReason: 'Finance still reads these. Move them to orders.parked instead.',
    events: [step(1, 'REQUESTED', 'jonas.weber', ASKED), step(2, 'REJECTED', 'ines.moreau', DECIDED)],
  },
  expired: {
    ...PURGE,
    ...CLOSED,
    operation: {
      ...PURGE.operation,
      state: 'EXPIRED',
      requestedAt: '2026-12-18T09:40:00Z',
      expiresAt: '2026-12-18T13:40:00Z',
      finishedAt: '2026-12-18T13:40:00Z',
    },
    events: [
      step(1, 'REQUESTED', 'jonas.weber', '2026-12-18T09:40:00Z'),
      step(2, 'EXPIRED', null, '2026-12-18T13:40:00Z'),
    ],
  },
  failed: {
    ...PURGE,
    ...CLOSED,
    operation: { ...PURGE.operation, ...decided('FAILED') },
    outcomeDetail: 'Broker eu-west-2 did not answer within 10 seconds.',
    events: RUN_EVENTS('FAILED', 'Broker eu-west-2 did not answer within 10 seconds.'),
  },
  partial: {
    ...BULK,
    ...CLOSED,
    operation: { ...BULK.operation, ...decided('SUCCEEDED') },
    events: RUN_EVENTS('SUCCEEDED'),
  },
};

const ENDS: Readonly<
  Record<string, [state: S['OperationView']['state'], affected: number | null, error: string | null]>
> = {
  approved: ['SUCCEEDED', 18_240, null],
  failed: ['FAILED', null, 'Broker eu-west-2 did not answer within 10 seconds.'],
  partial: ['PARTIAL', 58_771, BULK_ERROR],
};

/** The request of a case, or `undefined` for a name that is not one. */
export const requestIn = (name: string): HeldOperationDetail | undefined => REQUESTS[name];

/** The operation of the same case, with the step the audit log has once it ran. */
export function operationIn(name: string): OperationDetail | undefined {
  const held = REQUESTS[name];
  if (!held) return undefined;
  const { operation } = held;
  const end = ENDS[name];
  return {
    operation: {
      id: operation.id,
      type: operation.type,
      summary: operation.summary,
      state: end ? end[0] : (operation.state as S['OperationView']['state']),
      origin: 'CONSOLE',
      username: operation.requesterUsername,
      tokenName: held.tokenName,
      clusterId: operation.clusterId,
      askedAt: operation.requestedAt,
      endedAt: end ? '2026-12-18T14:04:09Z' : operation.finishedAt,
      affected: end?.[1] ?? null,
      error: end?.[2] ?? null,
      held: true,
    },
    typeVersion: held.typeVersion,
    display: held.display,
    policy: null,
    approver: operation.approverUsername,
    bypassed: false,
    wayBack: null,
    mine: held.mine,
    steps: end
      ? [
          {
            id: 41,
            at: DECIDED,
            action: name === 'partial' ? 'bulk.purge' : 'PURGE_QUEUE',
            targetType: 'SUBSCRIPTION',
            targetName: name === 'partial' ? '37 queues' : 'orders.dlq',
            clusterId: operation.clusterId,
            outcome: end[0] === 'SUCCEEDED' ? 'SUCCESS' : 'FAILURE',
            affected: end[1],
            error: end[2],
          },
        ]
      : [],
  };
}
