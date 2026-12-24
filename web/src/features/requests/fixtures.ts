import type { RequestView } from './api.ts';

/** A cluster whose topics can be asked for, and requests on it, named like production. */
export const CLUSTER = {
  id: 'c1',
  name: 'us-east-kafka',
  health: 'OK',
  system: { id: 'kafka', name: 'Kafka' },
  kinds: [
    {
      id: 'kafka.topic',
      resourceClass: 'DESTINATION',
      label: { singular: 'Topic', plural: 'Topics' },
      partitioned: true,
      verbs: ['create', 'delete'],
    },
  ],
};

export const ASKED: RequestView = {
  id: 7,
  cluster: { id: 'c1', name: 'us-east-kafka' },
  type: 'DESTINATION',
  kind: 'kafka.topic',
  kindLabel: 'Topic',
  name: 'orders.refunds',
  reason: 'Billing sends an invoice correction for every refund.',
  requestedBy: 'Dana Whitfield',
  requestedAt: '2026-12-22T09:14:00Z',
  state: 'OPEN',
  mine: false,
  mayAnswer: true,
  access: false,
};

export const ACCESS_ASKED: RequestView = {
  ...ASKED,
  id: 8,
  name: 'orders.events',
  reason: 'Billing reads every order to invoice it.',
  access: true,
  team: { id: 't-billing', name: 'Billing' },
  owner: { id: 't-orders', name: 'Orders' },
};
