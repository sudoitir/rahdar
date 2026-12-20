import { describe, expect, it } from 'vitest';

import { searchColumns } from './columns.ts';
import { searchRowOf } from './planFixture.ts';

const subscriptionOf = (subscription: string) => {
  const column = searchColumns({ zone: 'utc', systems: new Set(['rabbitmq']) }).find((c) => c.id === 'subscription');
  return column?.accessor(searchRowOf(1, { subscription }));
};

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
