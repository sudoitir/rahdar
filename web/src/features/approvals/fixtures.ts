import type { OperationPlan } from '../../kernel/operations/api.ts';
import type { Activity, PendingChange, Places, Policy, Trials } from './api.ts';

export const POLICY_ID = '0198c1a0-0000-7000-8000-0000000000b1';
export const OTHER_ID = '0198c1a0-0000-7000-8000-0000000000b2';
export const REQUEST_ID = '0198c1a0-0000-7000-8000-0000000000d1';
export const PRODUCTION = '0198c1a0-0000-7000-8000-0000000000e1';
export const PAYMENTS = '0198c1a0-0000-7000-8000-000000000001';

/** A policy as the list shows it: everything destructive in production. */
export function policy(over: Partial<Policy> = {}): Policy {
  return {
    id: POLICY_ID,
    version: 1,
    deleted: false,
    name: 'Destructive changes in production',
    types: [],
    traits: ['DESTRUCTIVE'],
    environmentIds: [PRODUCTION],
    clusterIds: [],
    minCount: 0,
    ttlSeconds: 86_400,
    tolerancePct: 10,
    mfaRequired: false,
    changedAt: '2026-12-10T09:30:00Z',
    changedBy: 'alice',
    ...over,
  };
}

export function pendingChange(over: Partial<PendingChange> = {}): PendingChange {
  return {
    requestId: REQUEST_ID,
    type: 'approval-policy.update',
    policyId: POLICY_ID,
    summary: 'Change approval policy "Destructive changes in production"',
    requestedBy: 'alice',
    requestedAt: '2026-12-18T13:20:00Z',
    expiresAt: '2099-01-01T00:00:00Z',
    ...over,
  };
}

/** What the server says a change of the policies would do: here, wait for a second person. */
export function plan(over: Partial<OperationPlan> = {}): OperationPlan {
  return {
    type: 'approval-policy.create',
    typeVersion: 1,
    summary: 'Create approval policy "Access changes"',
    display: [],
    traits: ['ACCESS_CONTROL', 'GATE_INTEGRITY'],
    effect: { count: 1, unit: 'policies', detail: null },
    reversible: false,
    outcome: 'HOLD',
    policy: null,
    reason: null,
    etag: 'e1',
    ...over,
  };
}

const SINCE = () => new Date(Date.now() - 30 * 86_400_000).toISOString();

/** What approvals did in 30 days, for whoever administers users. */
export function activity(over: Partial<Activity> = {}): Activity {
  return {
    since: SINCE(),
    limited: false,
    changes: 40,
    held: 12,
    rejected: 2,
    expired: 1,
    medianDecisionSeconds: 1980,
    days: [{ from: SINCE(), changes: 40, held: 12 }],
    policies: [{ policyId: POLICY_ID, held: 12 }],
    waiting: 0,
    oldestWaitingAt: null,
    approvers: [
      { username: 'alice', roles: ['ADMIN'] },
      { username: 'bob', roles: ['Messaging lead', 'TEAM_OPERATOR'] },
    ],
    moreApprovers: false,
    ...over,
  };
}

/** What one policy would have held of 40 changes. */
export function tried(over: Partial<Trials['policies'][number]> = {}): Trials['policies'][number] {
  return {
    held: 12,
    untold: 0,
    alwaysHeld: 0,
    days: [{ from: SINCE(), changes: 40, held: 12 }],
    examples: [],
    ...over,
  };
}

export function trials(policies: Trials['policies'], over: Partial<Trials> = {}): Trials {
  return { since: SINCE(), limited: false, changes: 40, policies, ...over };
}

/** The operation types of an installation with one plugin. */
export const TYPES = [
  'acme-notes:publish',
  'acme-notes:remove',
  'approval-policy.create',
  'cluster.check-features',
  'message.delete',
  'message.move',
  'subscription.delete',
  'subscription.pause',
  'subscription.purge',
  'user.grant',
];

/** Places as a component sees them, for the functions that only need names. */
export const PLACES: Places = {
  environments: [{ id: PRODUCTION, name: 'production' }],
  clusters: [{ id: PAYMENTS, name: 'payments', environmentId: PRODUCTION }],
  environmentName: (id) => (id === PRODUCTION ? 'production' : 'Unknown environment'),
  clusterName: (id) => (id === PAYMENTS ? 'payments' : 'Unknown cluster'),
  loading: false,
};
