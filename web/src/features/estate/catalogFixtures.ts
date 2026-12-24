import type { ListGap } from '../../kernel/api/paging.ts';
import type { CatalogItem, CatalogPageView } from './api.ts';

/** A small estate for the Catalog's tests, named like production. */
const KAFKA = { id: 'c1', name: 'us-east-kafka', system: 'Kafka' };
const ARTEMIS = { id: 'c2', name: 'eu-west-artemis', system: 'ActiveMQ Artemis' };
const CHECKOUT = { id: 't1', name: 'Checkout' };
const PAYMENTS = { id: 't2', name: 'Payments' };

const nothing = { text: null, link: null, tags: [], by: null, at: null };

export const ORDERS: CatalogItem = {
  id: 'kafka.topic/orders.created',
  type: 'DESTINATION',
  kindLabel: 'topic',
  name: 'orders.created',
  destination: null,
  namespace: null,
  cluster: KAFKA,
  owner: CHECKOUT,
  description: {
    text: 'Every order, once, when it is placed.',
    link: 'https://wiki.example.com/checkout/orders-created',
    tags: ['pii', 'tier-1'],
    by: 'Dana Whitfield',
    at: '2026-12-20T09:14:00.123456Z',
  },
};

export const UNDESCRIBED: CatalogItem = {
  id: 'artemis.queue/payments.settlement.retry',
  type: 'SUBSCRIPTION',
  kindLabel: 'queue',
  name: 'payments.settlement.retry',
  destination: 'payments.settlement',
  namespace: null,
  cluster: ARTEMIS,
  owner: null,
  description: nothing,
};

const named = (name: string, over: Partial<CatalogItem> = {}): CatalogItem => ({
  ...ORDERS,
  id: `kafka.topic/${name}`,
  name,
  description: nothing,
  ...over,
});

export const ESTATE: CatalogItem[] = [
  ORDERS,
  named('orders.cancelled', {
    description: { ...ORDERS.description, text: 'An order the customer or the shop took back.', tags: ['tier-1'] },
  }),
  named('inventory.stock-levels', { owner: null }),
  named('fraud-screening.checkout-attempts.enriched-with-device-fingerprint.v2', {
    description: {
      ...ORDERS.description,
      text: 'Each checkout attempt with what is known of the device. The fraud model reads it and answers on fraud-screening.verdicts within two seconds.',
      tags: ['pii', 'fraud', 'ml-input'],
    },
  }),
  named('billing', {
    id: 'kafka.group-topic/billing/orders.created',
    type: 'SUBSCRIPTION',
    kindLabel: 'group',
    destination: 'orders.created',
  }),
  named('billing', {
    id: 'kafka.group-topic/billing/orders.cancelled',
    type: 'SUBSCRIPTION',
    kindLabel: 'group',
    destination: 'orders.cancelled',
  }),
  UNDESCRIBED,
  {
    ...UNDESCRIBED,
    id: 'artemis.queue/payments.capture',
    name: 'payments.capture',
    owner: PAYMENTS,
    description: { ...ORDERS.description, text: 'Card payments to capture. Safe to replay.', tags: ['tier-1'] },
  },
];

export const catalogPage = (rows: CatalogItem[], gaps?: ListGap[]): CatalogPageView => ({
  items: { data: rows, page: 1, pageSize: 50, count: rows.length, hasNext: false, gaps } as CatalogPageView['items'],
  tags: ['fraud', 'ml-input', 'pii', 'tier-1'],
  owners: [CHECKOUT, PAYMENTS],
});
