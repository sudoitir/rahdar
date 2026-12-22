import { describe, expect, it } from 'vitest';

import { waitedPhrase } from './verdict.ts';

const NOW = Date.parse('2026-12-22T14:00:00Z');

describe('how long the oldest message has waited', () => {
  it('is a length of time, and says when it may be longer', () => {
    const row = { depth: 3, oldestWaitingSince: '2026-12-22T13:46:00Z', oldestWaitingAtLeast: false };

    expect(waitedPhrase(row, NOW)).toBe('14m');
    expect(waitedPhrase({ ...row, oldestWaitingSince: '2026-12-21T14:00:00Z', oldestWaitingAtLeast: true }, NOW)).toBe(
      'over 24h',
    );
  });

  it('tells an empty subscription from one whose arrivals are not counted', () => {
    expect(waitedPhrase({ depth: 0, oldestWaitingAtLeast: false }, NOW)).toBe('nothing waits');
    expect(waitedPhrase({ depth: 9, oldestWaitingAtLeast: false }, NOW)).toBe('not measured');
  });
});
