import { describe, expect, it } from 'vitest';

import type { BrokerEventView } from './api.ts';
import { eventColumns, family, shortSummaryOf, summaryOf } from './columns.ts';

describe('family', () => {
  it.each([
    ['openbroker.consumer.attached', 'consumer'],
    ['openbroker.channel.closed', 'channel'],
    ['openbroker.client.connected', 'connection'],
    ['openbroker.resource.created', 'resource'],
    ['openbroker.message.delivered', 'message'],
    ['openbroker.route.class', 'route'],
    ['openbroker.placement.node', 'other'],
    ['vendor.thing', 'other'],
  ])('names %s as %s', (type, word) => {
    expect(family(type)).toBe(word);
  });
});

describe('summaryOf', () => {
  const delivered = (over: Partial<BrokerEventView>): BrokerEventView =>
    ({
      seq: 1,
      type: 'openbroker.message.delivered',
      occurredAt: '2026-10-29T10:00:00Z',
      destination: 'ORDERS.events',
      routingName: 'billing',
      props: { count: 120, from: '2026-10-29T09:59:00Z', to: '2026-10-29T10:00:00Z' },
      ...over,
    }) as BrokerEventView;

  it('says how many were delivered where and between when', () => {
    const text = summaryOf(delivered({}));
    expect(text).toMatch(/^120 messages delivered on ORDERS\.events\/billing between .+ and .+$/);
  });

  it('is singular for one, and drops the subscription when there is none', () => {
    const text = summaryOf(
      delivered({ routingName: null, props: { count: 1, from: '2026-10-29T09:59:00Z', to: '2026-10-29T09:59:30Z' } }),
    );
    expect(text).toMatch(/^1 message delivered on ORDERS\.events between/);
  });

  it('is nothing for another event, or a summary without its figures', () => {
    expect(summaryOf(delivered({ type: 'openbroker.consumer.attached' }))).toBeNull();
    expect(summaryOf(delivered({ props: { count: 'many' } }))).toBeNull();
  });
});

describe('the row of a delivery', () => {
  const delivered = (over: object = {}): BrokerEventView =>
    ({
      seq: 1,
      type: 'openbroker.message.delivered',
      occurredAt: '2026-10-29T10:00:00Z',
      receivedAt: '2026-10-29T10:00:00Z',
      destination: 'ORDERS.events',
      routingName: 'billing',
      props: { count: 1200, from: '2026-10-29T09:59:55Z', to: '2026-10-29T10:00:00Z' },
      ...over,
    }) as BrokerEventView;

  it('says how many and between which times, and leaves the rest to the columns beside it', () => {
    expect(shortSummaryOf(delivered())).toMatch(/^1,200 messages, \d\d:59:55 to \d\d:00:00$/);
  });

  it('names the subscription where the subject is something else', () => {
    expect(shortSummaryOf(delivered({ consumerName: 'c-1' }))).toMatch(/^1,200 messages to billing, /);
  });

  it('is empty for another event', () => {
    expect(shortSummaryOf(delivered({ type: 'openbroker.consumer.attached' }))).toBe('');
  });
});

describe('the columns of the events', () => {
  const all = { remote: true, summary: true };
  const ids = (holds: Partial<typeof all>) => eventColumns('UTC', { ...all, ...holds }).map((c) => c.id);

  it('hold a remote address and what happened only where an event has one', () => {
    expect(ids({})).toEqual(expect.arrayContaining(['summary', 'remote']));
    expect(ids({ remote: false })).not.toContain('remote');
    expect(ids({ summary: false })).not.toContain('summary');
  });

  it('leave the spare width to what happened, or to the names while nothing says so', () => {
    const names = eventColumns('UTC', { remote: false, summary: false }).filter((c) => c.kind === 'identifier');
    expect(names.map((c) => [c.id, c.grow])).toEqual([
      ['destination', true],
      ['subject', true],
    ]);
    expect(eventColumns('UTC').filter((c) => c.grow !== false && !['time', 'status'].includes(c.kind))).toEqual([
      expect.objectContaining({ id: 'summary' }),
    ]);
  });
});
