import type { components } from '../../kernel/api/schema.d.ts';
import { NOW } from './data.ts';
import { destinationIdentity, subscriptionIdentity } from '../wire.ts';

/** What the activity pages of the payments cluster list: its audit trail, its broker events and its dead letters. */
type S = components['schemas'];

const ago = (minutes: number) => new Date(NOW - minutes * 60_000).toISOString();

type Done = [action: string, target: string, who: string, over?: Partial<S['AuditEventView']>];

const DONE: Done[] = [
  [
    'MOVE_MESSAGES',
    'DLQ',
    'nadia.rahimi',
    {
      outcome: 'IN_DOUBT',
      error: 'artemis-b2 did not answer within 10 s',
      affectedCount: 41,
      params: JSON.stringify({ to: 'refunds.requested', filter: "reason = 'issuer_timeout'", expected: 41 }, null, 2),
    },
  ],
  ['PAUSE_SUBSCRIPTION', 'direct-debit.collections', 'priya.raman'],
  ['PURGE_SUBSCRIPTION', 'ledger.postings.replay', 'priya.raman', { dryRun: true }],
  ['PAUSE_SUBSCRIPTION', 'payouts.scheduled', 'tomas.vidal'],
  ['RESUME_SUBSCRIPTION', 'payouts.scheduled', 'tomas.vidal'],
  ['UPDATE_ALERT_RULE', 'Backlog growing', 'nadia.rahimi'],
  ['DELETE_MESSAGES', 'card.authorisations', 'jonas.weber', { outcome: 'FAILURE', error: 'The broker refused it' }],
  ['bulk.pause', '6 subscriptions', 'release-pipeline (API key)'],
  ['CREATE_SUBSCRIPTION', 'chargebacks.disputed', 'release-pipeline (API key)'],
  ['SEND_MESSAGE', 'refunds.requested', 'marek.nowak'],
];

export const TRAIL: S['AuditEventView'][] = DONE.map(([action, targetName, username, over], i) => ({
  id: 48_122 - i * 7,
  ts: ago(4 + i * i * 6.3),
  username,
  action,
  targetType: 'SUBSCRIPTION',
  targetName,
  outcome: 'SUCCESS',
  dryRun: false,
  requestId: `01KD${(7_310_442 + i * 91_733).toString(36).toUpperCase()}`,
  sourceIp: `10.4.${12 + (i % 3)}.${40 + i}`,
  ...over,
}));

const HAPPENED: [type: string, destination: string | null, over?: Partial<S['BrokerEventView']>][] = [
  ['consumer.detached', 'ledger.postings', { consumerName: 'ledger-writer-3', remoteAddress: '10.4.12.61:51422' }],
  ['consumer.slow', 'ledger.postings', { consumerName: 'ledger-writer-3', remoteAddress: '10.4.12.61:51422' }],
  ['message.delivered', 'card.authorisations', { props: { count: 1336, from: ago(7.1), to: ago(7) } }],
  ['client.disconnected', null, { connectionName: 'c1f07a52', remoteAddress: '10.4.12.61:51422' }],
  ['client.connected', null, { connectionName: '8d20be14', remoteAddress: '10.4.13.18:40210' }],
  ['consumer.attached', 'refunds.requested', { consumerName: 'refund-worker-1', remoteAddress: '10.4.13.18:40210' }],
  ['message.expired', 'fraud.checks', { routingName: 'fraud.checks' }],
  ['message.delivered', 'payouts.scheduled', { props: { count: 212, from: ago(19.1), to: ago(19) } }],
  ['resource.created', 'chargebacks.disputed', { routingName: 'chargebacks.disputed' }],
];

export const HAPPENINGS: S['BrokerEventView'][] = HAPPENED.map(([type, destination, over], i) => ({
  seq: 90_418 - i,
  occurredAt: ago(6.4 + i * 2.1),
  receivedAt: ago(6.4 + i * 2.1),
  type: `openbroker.${type}`,
  destination,
  routingName: destination,
  username: 'payments',
  props: { 'artemis._AMQ_Distance': 0, 'artemis._AMQ_ConsumerCount': 3 - (i % 3) },
  ...over,
}));

const held = (name: string, address: string, first: number, second: number | null): S['DeadLetterSubscription'] => ({
  ...subscriptionIdentity(name, address),
  totalDepth: first + (second ?? 0),
  unknownDepthNodes: second === null ? 1 : 0,
  perNode: [
    { nodeId: '0198c1a0-0000-7000-8000-00000000a001', nodeName: 'artemis-a1', depth: first },
    { nodeId: '0198c1a0-0000-7000-8000-00000000a002', nodeName: 'artemis-b1', depth: second },
  ],
});

const collects = (name: string, purpose: string, subscriptions: S['DeadLetterSubscription'][]) => ({
  ...destinationIdentity(name),
  purpose,
  subscriptions,
  source: 'broker' as const,
  origins: [],
  redrivenThrough: [],
});

export const DEAD_LETTERS: S['DeadLetterView'] = {
  settingsAvailable: true,
  destinations: [
    collects('DLQ', 'dead-letter', [
      held('DLQ', 'DLQ', 96, 41),
      held('DLQ.card.authorisations', 'DLQ', 1204, 388),
      held('DLQ.refunds.requested', 'DLQ', 17, null),
      held('DLQ.payouts.scheduled', 'DLQ', 3, 1),
    ]),
    collects('ExpiryQueue', 'expiry', [held('ExpiryQueue', 'ExpiryQueue', 0, 58)]),
  ],
};
