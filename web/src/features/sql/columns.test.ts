import { describe, expect, it } from 'vitest';

import { searchColumns } from './columns.ts';
import type { SearchSystem } from './api.ts';
import { searchRowOf } from './planFixture.ts';

const subscriptionOf = (subscription: string) => {
  const column = searchColumns({ zone: 'utc', systems: new Set(['rabbitmq']) }).find((c) => c.id === 'subscription');
  return column?.accessor(searchRowOf(1, { subscription }));
};

describe('searchColumns: key', () => {
  const ids = (systems: SearchSystem[]) => searchColumns({ zone: 'utc', systems: new Set(systems) }).map((c) => c.id);

  it('adds a Key column when a Kafka cluster is among several systems', () => {
    expect(ids(['kafka', 'artemis'])).toContain('key');
    expect(ids(['kafka'])).toContain('key');
  });

  it('leaves it out when no log cluster is in the result', () => {
    expect(ids(['artemis', 'rabbitmq'])).not.toContain('key');
    expect(ids(['rabbitmq'])).not.toContain('key');
  });

  it('shows the key of a Kafka row and blank for another system', () => {
    const key = searchColumns({ zone: 'utc', systems: new Set(['kafka', 'artemis']) }).find((c) => c.id === 'key');
    const kafka = searchRowOf(1, { ext: { kafka: { key: 'ORD-1', partition: 0, offset: 4 } } });
    expect(key?.accessor(kafka)).toBe('ORD-1');
    expect(key?.accessor(searchRowOf(2, {}))).toBe('');
  });
});

describe('searchColumns: subscription', () => {
  it('shows a RabbitMQ queue with its virtual host decoded', () => {
    expect(subscriptionOf('rabbitmq.queue/shop/orders.audit')).toBe('shop/orders.audit');
  });

  it('shows the default virtual host as a slash, not as %2F', () => {
    expect(subscriptionOf('rabbitmq.queue/%2F/shop.orders.audit')).toBe('/ · shop.orders.audit');
  });

  it('shows a topic by its name', () => {
    expect(subscriptionOf('kafka.topic/orders')).toBe('orders');
  });
});
