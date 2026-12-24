import { describe, expect, it } from 'vitest';

import { detail } from './fixtures.ts';
import { firstSentence, requestText, says } from './requestText.ts';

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
        { summary: 'Change orders.dlq on prod-eu' },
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
