import type { components } from '../../kernel/api/schema.d.ts';
import { covers } from '../../features/approvals/actions.ts';
import { clusterSummaries } from './data.ts';
import { CLUSTER_IDS, NOW_ISO } from './screens.ts';

/**
 * What people changed in the last 30 days, most on working days and some held first, counted by the server's own rules:
 * a change whose size was not recorded is not told, and one that acts on no cluster is in no environment.
 */
type S = components['schemas'];

const PEOPLE = ['jonas.weber', 'ines.moreau', 'nadia.rahimi', 'daniel.kovacs', 'mira.okafor'];
const QUEUES = ['orders.dlq', 'payments.settlement', 'invoice.events', 'shipping.labels', 'ledger.postings.replay'];
const GROUPS = ['analytics', 'fulfilment', 'billing-export'];

/** A repeatable number in [0, 1). */
const chance = (seed: number) => {
  const x = Math.sin(seed * 91.7 + 47.3) * 43_758.5453;
  return x - Math.floor(x);
};
const pick = <T>(list: readonly T[], seed: number) => list[Math.floor(chance(seed) * list.length)];

type Trait = S['ApprovalPolicyView']['traits'][number];

interface Made {
  type: string;
  traits: Trait[];
  summary: string;
  cluster?: keyof typeof CLUSTER_IDS;
  /** How many messages, where it is counted in them. */
  messages?: number;
}

interface Change extends Made {
  id: string;
  username: string;
  at: number;
  /** The policies that held it. */
  heldBy: string[];
  ended?: 'REJECTED' | 'EXPIRED';
}

const KINDS: readonly [number, (n: number) => Made][] = [
  [
    14,
    (n) => ({
      type: 'subscription.purge',
      traits: ['DESTRUCTIVE'],
      summary: `Purge queue ${pick(QUEUES, n)} on eu-west-artemis`,
      cluster: 'eu-west-artemis',
      messages: Math.floor(chance(n + 1) * 30_000),
    }),
  ],
  [
    6,
    (n) => ({
      type: 'message.retry',
      traits: ['DESTRUCTIVE'],
      summary: `Retry messages of ${pick(QUEUES, n)} on ap-south-rabbitmq`,
      cluster: 'ap-south-rabbitmq',
      messages: Math.floor(chance(n + 1) * 400),
    }),
  ],
  [
    7,
    (n) => ({
      type: 'subscription.seek',
      traits: ['DESTRUCTIVE'],
      summary: `Reset the offsets of ${pick(GROUPS, n)} on us-east-kafka`,
      cluster: 'us-east-kafka',
      messages: Math.floor(chance(n + 1) * 90_000),
    }),
  ],
  [
    9,
    (n) => ({
      type: 'destination.update-config',
      traits: ['DESTRUCTIVE'],
      summary: `Change retention.ms of ${pick(['orders', 'payments', 'audit.events'], n)} on us-east-kafka`,
      cluster: 'us-east-kafka',
    }),
  ],
  [
    38,
    (n) => ({
      type: 'alert-rule.update',
      traits: ['SETTINGS'],
      summary: `Change the alert ${pick(['Backlog grows', 'No consumers'], n)}`,
    }),
  ],
  [
    9,
    (n) => ({
      type: 'user.grant',
      traits: ['ACCESS_CONTROL'],
      summary: `Give ${pick(PEOPLE, n)} the role ${pick(['On call', 'Reader'], n + 3)}`,
    }),
  ],
  [
    5,
    () => ({
      type: 'bulk.execute',
      traits: ['BULK', 'DESTRUCTIVE'],
      summary: 'Purge 14 queues on eu-north-activemq',
      cluster: 'eu-north-activemq',
    }),
  ],
  [
    8,
    (n) => ({
      type: 'subscription.pause',
      traits: ['DESTRUCTIVE'],
      summary: `Pause ${pick(QUEUES, n)} on eu-west-artemis`,
      cluster: 'eu-west-artemis',
    }),
  ],
];

const total = KINDS.reduce((sum, [weight]) => sum + weight, 0);
function made(n: number): Made {
  let at = chance(n * 3 + 11) * total;
  for (const [weight, make] of KINDS) {
    at -= weight;
    if (at < 0) return make(n);
  }
  return KINDS[0][1](n);
}

const DAY = 86_400_000;
const DAYS = 30;
const environmentOf = new Map(clusterSummaries.map(({ id, environmentId }) => [id, environmentId]));

type Rule = Partial<S['ApprovalPolicyRequest']>;

/** Whether the rule covers the change; `undefined` when it would take a size that was not recorded. */
function covered(rule: Rule, change: Made, sizes: boolean): boolean | undefined {
  const { types = [], traits = [], environmentIds = [], clusterIds = [], minCount = 0 } = rule;
  const cluster = change.cluster && CLUSTER_IDS[change.cluster];
  const environment = cluster && environmentOf.get(cluster);
  const met =
    (types.length === 0 || types.some((type) => covers(type, change.type))) &&
    (traits.length === 0 || traits.some((trait) => change.traits.includes(trait))) &&
    (environmentIds.length === 0 || (environment != null && environmentIds.includes(environment))) &&
    (clusterIds.length === 0 || (cluster !== undefined && clusterIds.includes(cluster)));
  if (!met || minCount === 0) return met;
  if (!sizes) return undefined;
  return !change.messages || change.messages >= minCount;
}

/** The latest first; `policies` are those in force, none while approvals are off. */
function changesMade(policies: readonly S['ApprovalPolicyView'][]): Change[] {
  const now = Date.parse(NOW_ISO);
  const rows: Change[] = [];
  let n = 0;
  for (let day = 0; day < DAYS; day += 1) {
    const date = new Date(now - day * DAY);
    const working = date.getUTCDay() !== 0 && date.getUTCDay() !== 6;
    const many = working ? 4 + Math.floor(chance(day + 500) * 11) : Math.floor(chance(day + 500) * 3);
    for (let i = 0; i < many; i += 1) {
      n += 1;
      const change = made(n);
      const heldBy = policies.filter((policy) => covered(policy, change, true)).map(({ id }) => id);
      const ended = chance(n + 77);
      rows.push({
        ...change,
        id: `0198c1a0-0000-7000-9000-${String(n).padStart(12, '0')}`,
        username: pick(PEOPLE, n + 40),
        at: now - day * DAY - Math.floor(((i + chance(n)) / many) * 9 * 3_600_000) - 600_000,
        heldBy,
        ended: heldBy.length === 0 || ended >= 0.1 ? undefined : ended < 0.07 ? 'REJECTED' : 'EXPIRED',
      });
    }
  }
  return rows.sort((a, b) => b.at - a.at);
}

const since = new Date(Date.parse(NOW_ISO) - DAYS * DAY).toISOString();

function daysOf(rows: readonly Change[], held: (change: Change) => boolean): S['ActivityDayView'][] {
  const now = Date.parse(NOW_ISO);
  return Array.from({ length: DAYS }, (_, i) => {
    const from = now - (DAYS - i) * DAY;
    const on = rows.filter(({ at }) => at > from && at <= from + DAY);
    return { from: new Date(from).toISOString(), changes: on.length, held: on.filter(held).length };
  });
}

/** What `GET /approval-policies/activity` counts. */
export function activityOf(
  policies: readonly S['ApprovalPolicyView'][],
): Omit<S['ApprovalActivityView'], 'waiting' | 'approvers' | 'moreApprovers'> {
  const rows = changesMade(policies);
  const held = rows.filter(({ heldBy }) => heldBy.length > 0);
  return {
    since,
    limited: false,
    changes: rows.length,
    held: held.length,
    rejected: held.filter(({ ended }) => ended === 'REJECTED').length,
    expired: held.filter(({ ended }) => ended === 'EXPIRED').length,
    medianDecisionSeconds: held.length > 0 ? 1980 : null,
    days: daysOf(rows, ({ heldBy }) => heldBy.length > 0),
    policies: policies.map(({ id }) => ({
      policyId: id,
      held: held.filter(({ heldBy }) => heldBy.includes(id)).length,
    })),
  };
}

/** What `POST /approval-policies/trial` answers. While approvals are off, no size is recorded. */
export function trialsOf(rules: readonly Rule[], inForce: readonly S['ApprovalPolicyView'][]): S['PolicyTrialsView'] {
  const rows = changesMade(inForce);
  return {
    since,
    limited: false,
    changes: rows.length,
    policies: rules.map((rule) => {
      const told = new Map(rows.map((change) => [change.id, covered(rule, change, inForce.length > 0)]));
      const held = rows.filter(({ id }) => told.get(id));
      return {
        held: held.length,
        untold: rows.filter(({ id }) => told.get(id) === undefined).length,
        alwaysHeld: rows.filter(({ id, traits }) => told.get(id) === false && traits.includes('GATE_INTEGRITY')).length,
        days: daysOf(rows, ({ id }) => told.get(id) === true),
        examples: held.slice(0, 5).map(({ id, summary, username, at }) => ({
          id,
          summary,
          username,
          at: new Date(at).toISOString(),
        })),
      };
    }),
  };
}
