import { describe, expect, it } from 'vitest';

import type { AlertDetailView, AuditEventView, BrokerEventView } from './api.ts';
import { eventWords, timeline } from './timeline.ts';
import { conditionWords, subjectWords } from './words.ts';

const detail: AlertDetailView = {
  alert: {
    seq: 7,
    ruleId: 'r-1',
    clusterId: 'c-1',
    ruleName: 'Backlog',
    subjectKey: 'subscription:orders',
    severity: 'CRITICAL',
    value: 1200,
    startedAt: '2026-12-22T10:00:00Z',
    resolvedAt: '2026-12-22T10:30:00Z',
    closedBecause: 'RULE_DISABLED',
  },
  subject: { label: 'subscription orders', subscription: 'orders' },
  notes: [{ id: 1, at: '2026-12-22T10:05:00Z', kind: 'ACKNOWLEDGED', author: 'ana', text: 'Looking' }],
  earlier: [],
};
const change = (over: Partial<AuditEventView>): AuditEventView => ({
  id: 3,
  ts: '2026-12-22T09:55:00Z',
  username: 'ben',
  action: 'PAUSE_QUEUE',
  targetType: 'SUBSCRIPTION',
  targetName: 'orders',
  outcome: 'SUCCESS',
  dryRun: false,
  ...over,
});
const event: BrokerEventView = {
  seq: 9,
  occurredAt: '2026-12-22T09:58:00Z',
  receivedAt: '2026-12-22T09:58:01Z',
  type: 'openbroker.consumer.closed',
  destination: 'orders',
};

describe('timeline', () => {
  it('puts what changed before the alert, what people did, and why it ended, in order', () => {
    const moments = timeline(detail, [change({})], [event]);

    expect(moments.map((m) => m.what)).toEqual([
      'Pause queue orders',
      'Consumer closed orders',
      'Started firing',
      'Acknowledged',
      'Ended: its rule was disabled',
    ]);
    expect(moments[3]).toMatchObject({ who: 'ana', note: 'Looking' });
  });

  it('says once, with a count, what happened over and over', () => {
    const moments = timeline(
      detail,
      [change({ id: 1 }), change({ id: 2 }), change({ id: 4, targetName: 'bills' }), change({ id: 5 })],
      [],
    );

    expect(moments.filter((m) => m.kind === 'change').map((m) => [m.what, m.times])).toEqual([
      ['Pause queue orders', 2],
      ['Pause queue bills', undefined],
      ['Pause queue orders', undefined],
    ]);
  });

  it('leaves out events of other subscriptions, and keeps those of a node', () => {
    const events: BrokerEventView[] = [
      event,
      { ...event, seq: 10, destination: 'bills' },
      { ...event, seq: 11, destination: 'topic', routingName: 'orders' },
      { ...event, seq: 12, type: 'openbroker.node.stopped', destination: null },
    ];
    const keys = (of: AlertDetailView) =>
      timeline(of, [], events)
        .filter((m) => m.kind === 'event')
        .map((m) => m.key);

    expect(keys(detail)).toEqual(['event-9', 'event-11', 'event-12']);
    expect(keys({ ...detail, subject: { label: 'the cluster' } })).toHaveLength(4);
  });

  it('leaves out previews and the audit of its own answers, and says what failed', () => {
    const moments = timeline(
      detail,
      [change({ id: 1, dryRun: true }), change({ id: 2, targetType: 'ALERT' }), change({ id: 3, outcome: 'FAILURE' })],
      [],
    );

    expect(moments.filter((m) => m.kind === 'change')).toEqual([
      expect.objectContaining({ key: 'change-3', failed: true }),
    ]);
  });
});

it('names events and subjects as an operator does', () => {
  expect(eventWords('openbroker.consumer.slow')).toBe('Consumer slow');
  expect(subjectWords('subscription:orders/eu')).toBe('orders/eu');
  expect(subjectWords('node:0190c5a0-0000-7000-8000-000000000001/subscription:orders')).toBe('orders');
  expect(subjectWords('cluster')).toBe('cluster');
});

it('says what makes a rule fire as a sentence', () => {
  const rule = { kind: 'METRIC_THRESHOLD', metric: 'openbroker.backlog', comparator: 'GT', threshold: 50_000 };

  expect(conditionWords(rule as Parameters<typeof conditionWords>[0])).toBe('More than 50,000 messages waiting');
  expect(conditionWords({ ...rule, metric: 'acme.lag' } as Parameters<typeof conditionWords>[0])).toBe(
    'acme.lag > 50000',
  );
});
