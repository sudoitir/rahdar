import { describe, expect, it } from 'vitest';

import type { FiringAlert } from '../../kernel/lanes/api.ts';
import type { SubscriptionHealth } from '../../kernel/lanes/readings.ts';
import { laneWords } from '../../kernel/lanes/readings.ts';
import type { SubscriptionView } from './api.ts';
import { alertsOn, standingOf } from './standing.ts';

const alert = (subjectKey: string) => ({ seq: 1, subjectKey }) as FiringAlert;

const row = (over: Partial<SubscriptionView> = {}) =>
  ({
    id: 'artemis.queue/orders',
    kind: 'artemis.queue',
    name: 'orders',
    backlog: { value: 12, accuracy: 'EXACT', reason: null, breakdown: false },
    totalConsumerCount: 2,
    paused: false,
    perNode: [],
    ...over,
  }) as unknown as SubscriptionView;

const health = (over: Partial<SubscriptionHealth> = {}) =>
  ({
    kind: 'artemis.queue',
    subscription: 'artemis.queue/orders',
    name: 'orders',
    verdict: 'HEALTHY',
    depth: 12,
    consumers: 2,
    paused: false,
    addRate: 5,
    ackRate: 5,
    netRate: 0,
    ...over,
  }) as SubscriptionHealth;

const UNKNOWN = { value: null, accuracy: 'UNAVAILABLE', reason: 'no committed offsets', breakdown: false } as const;

describe('the alerts on a subscription', () => {
  it('are matched by the path a rule gives a group on a topic or a queue in a virtual host', () => {
    const group = row({ id: 'kafka.group-topic/billing/orders', kind: 'kafka.group-topic', name: 'billing' });
    const queue = row({ id: 'rabbitmq.quorum-queue/%2F/orders', kind: 'rabbitmq.quorum-queue', name: 'orders' });
    expect(alertsOn(group, [alert('subscription:billing/orders')])).toHaveLength(1);
    expect(alertsOn(group, [alert('subscription:billing/payments')])).toHaveLength(0);
    expect(alertsOn(queue, [alert('subscription:%2F/orders'), alert('node:7/subscription:%2F/orders')])).toHaveLength(
      2,
    );
    expect(alertsOn(queue, [alert('subscription:eu/orders')])).toHaveLength(0);
  });

  it('are matched by its name, and never by another subject of that name', () => {
    expect(alertsOn(row(), [alert('subscription:orders'), alert('node:orders'), alert('orders')])).toHaveLength(1);
  });
});

describe('how a subscription stands', () => {
  it('never reads as empty when the system gave no backlog, whatever the rates say', () => {
    for (const depth of [null, 0]) {
      const { reading, clock } = standingOf(row({ backlog: UNKNOWN }), health({ verdict: 'INSUFFICIENT_DATA', depth }));
      expect(reading.waiting).toBeNull();
      expect(clock.words).not.toBe('Empty');
      expect(laneWords(reading)).toContain('how much waits is unknown');
    }
  });

  it('takes what waits and who consumes from the listing, which is read more often than the rates', () => {
    const { reading, clock } = standingOf(row({ totalConsumerCount: 0 }), health({ depth: 0, consumers: 2 }));
    expect(reading).toMatchObject({ waiting: 12, exit: 'cut', arriving: 5 });
    expect(clock.words).toBe('No consumers');
  });

  it('says unknown for one that nobody judged, and nothing while the answer is on its way', () => {
    expect(standingOf(row(), undefined, { asked: false }).clock.words).toBe('');
    expect(standingOf(row(), undefined).clock.words).toBe('Unknown');
    expect(standingOf(row({ backlog: { ...UNKNOWN, value: 0, accuracy: 'EXACT' } }), undefined).clock.words).toBe(
      'Empty',
    );
  });

  it('is quiet for dead letters at rest, and closed at its end all the same', () => {
    const resting = health({ verdict: 'NO_CONSUMERS_EXPECTED', holds: 'DEAD_LETTERS', consumers: 0 });
    const { reading, clock } = standingOf(row({ totalConsumerCount: 0 }), resting);
    expect(reading).toMatchObject({ tone: 'quiet', exit: 'cut' });
    expect(clock).toEqual({ words: 'Dead letters', loud: false });
    const arriving = { ...resting, verdict: 'DEAD_LETTERS_ARRIVING' };
    expect(standingOf(row({ totalConsumerCount: 0 }), arriving).reading.tone).toBe('warning');
  });

  it('is in trouble when an alert fires on it, or when messages wait and nobody is there', () => {
    expect(standingOf(row(), health()).reading.tone).toBe('quiet');
    expect(standingOf(row(), health(), { alerting: true }).reading.tone).toBe('warning');
    expect(standingOf(row({ totalConsumerCount: 0 }), undefined).reading.tone).toBe('warning');
  });
});
