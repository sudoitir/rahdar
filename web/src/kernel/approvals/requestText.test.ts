import { describe, expect, it } from 'vitest';

import type { HeldDisplayRow } from './api.ts';
import { detail } from './fixtures.ts';
import { firstSentence, requestText, says, saysPlace } from './requestText.ts';

describe('says', () => {
  it('finds a name only as a whole', () => {
    expect(says('Purge queue orders.dlq on prod-eu', 'orders.dlq')).toBe(true);
    expect(says('Purge queue orders.dlq on prod-eu', 'orders')).toBe(false);
    expect(says('Purge queue orders.dlq on prod-eu', 'eu')).toBe(false);
    expect(says('Everything in ORDERS.', 'orders')).toBe(true);
    expect(says('Create policy "Deletes"', 'Deletes')).toBe(true);
    expect(says('anything', '')).toBe(false);
  });
});

describe('requestText', () => {
  it('ends the first sentence at its full stop and not inside a name', () => {
    expect(firstSentence('4 messages in orders.dlq go. Two nodes did not answer.')).toEqual([
      '4 messages in orders.dlq go.',
      'Two nodes did not answer.',
    ]);
    expect(firstSentence('No more')).toEqual(['No more', '']);
  });

  const shown = (summary: string, display: HeldDisplayRow[], sentence: string | null = null) =>
    requestText(detail({ display, effect: { count: 1, unit: 'things', detail: sentence } }, { summary })).rows.map(
      (row) => row.label,
    );

  it('never leaves out a changed row because both sides read the same', () => {
    const rows = [
      // As the topic settings mask one now, as an earlier release did, and as a plugin may.
      { label: 'ssl.key.password', from: 'set, sensitive', to: 'a new value, not shown' },
      { label: 'ssl.truststore.password', from: 'set, sensitive', to: 'set, sensitive' },
      { label: 'Token', from: '••••', to: '••••' },
      { label: 'Password', from: '[redacted]', to: '[redacted]' },
      { label: 'retention.ms', from: '604800000 (7 days)', to: '604800000 (7 days)' },
    ];
    expect(shown('Change the settings of topic orders', rows)).toEqual(rows.map((row) => row.label));
  });

  it('does not take a name that the requester chose for what the change says', () => {
    const waits = { label: 'Waits at most', from: null, to: '30 days' };
    expect(shown('Create approval policy "30 days"', [waits])).toEqual(['Waits at most']);
    expect(shown('Create approval policy "Waits at most 30 days"', [waits])).toEqual(['Waits at most']);
    expect(shown('Purge queue compact', [{ label: 'Policy', from: null, to: 'compact' }])).toEqual(['Policy']);
    const production = { label: 'Environments', from: null, to: 'production' };
    const covers = 'Destructive changes in production will wait for a second person.';
    expect(shown('Create approval policy "production"', [production], covers)).toEqual(['Environments']);
    expect(shown('Create approval policy "Deletes in production"', [production], covers)).toEqual([]);
  });

  it('leaves out a name that the title says as that', () => {
    expect(shown('Create approval policy "Deletes"', [{ label: 'Name', from: null, to: 'Deletes' }])).toEqual([]);
    expect(shown('Create team "Payments"', [{ label: 'Team', from: null, to: 'Payments' }])).toEqual([]);
    expect(shown('Purge queue orders.dlq on prod-eu', [{ label: 'Queue', from: null, to: 'orders.dlq' }])).toEqual([]);
  });

  it('leaves out the target that the title names without its label', () => {
    const queue = { label: 'Queue', from: null, to: 'ledger.postings' };
    expect(shown('Move 61,218 messages of ledger.postings to orders on us-east-kafka', [queue])).toEqual([]);
    const topic = { label: 'Topic', from: null, to: 'payments' };
    expect(shown('Raise partitions of payments to 12 on us-east-kafka', [topic])).toEqual([]);
    const address = { label: 'Address', from: null, to: 'orders' };
    expect(shown('Create queue orders on eu-west-artemis', [address])).toEqual(['Address']);
    expect(shown('Reset offsets of group payments to earliest', [topic])).toEqual(['Topic']);
    expect(shown('Purge queue "ledger.postings"', [{ ...queue, label: 'Policy' }])).toEqual(['Policy']);
  });

  it('tells a place from a thing that is called the same', () => {
    expect(saysPlace('Purge queue orders on prod-eu', 'prod-eu')).toBe(true);
    expect(saysPlace('Create queue prod-eu', 'prod-eu')).toBe(false);
    expect(saysPlace('Create approval policy "On prod-eu"', 'prod-eu')).toBe(false);
  });

  it('counts a title that only names a number as not saying the reach', () => {
    const reach = (summary: string) =>
      requestText(detail({ effect: { count: 1204, unit: 'messages', detail: null } }, { summary })).reach;
    expect(reach('Purge queue 1204')).toBe('1,204 messages');
    expect(reach('Delete 1,204 messages of orders')).toBeNull();
  });

  it('leaves out what the title says, and keeps a short value whose subject it does not', () => {
    const { rows } = requestText(
      detail(
        {
          display: [
            { label: 'Subscription', from: null, to: 'orders.dlq' },
            { label: 'Continue after a failure', from: null, to: 'on' },
            { label: 'Partitions', from: '3', to: '12' },
          ],
        },
        { summary: 'Change subscription orders.dlq on prod-eu' },
      ),
    );
    expect(rows.map((row) => row.label)).toEqual(['Continue after a failure', 'Partitions']);
  });

  it('says the reach only when it tells something', () => {
    const effect = (count: number, text: string | null = null) =>
      requestText(detail({ effect: { count, unit: 'messages', detail: text } })).reach;
    expect(effect(1204)).toBe('1,204 messages');
    expect(effect(1)).toBeNull();
    expect(effect(1204, '1,204 messages will be deleted for good.')).toBeNull();
  });
});
