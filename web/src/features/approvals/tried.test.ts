import { describe, expect, it } from 'vitest';

import { heldText, inPeriod, periodTitle, saidOf, type Tried } from './tried.ts';

const NOW = Date.parse('2026-12-18T14:00:00Z');
const tried = (over: Partial<Tried> = {}): Tried => ({
  since: '2026-11-18T14:00:00Z',
  limited: false,
  changes: 40,
  held: 12,
  untold: 0,
  alwaysHeld: 0,
  days: [],
  examples: [],
  sized: true,
  ...over,
});

describe('what a policy would have held', () => {
  it('says all of it, or what is missing from it', () => {
    expect(saidOf(tried(), NOW)).toEqual({ said: 'Would have held 12 of 40 changes in the last 30 days.' });
    expect(saidOf(tried({ held: 0 }), NOW).said).toBe('Would have held none of 40 changes in the last 30 days.');
    expect(saidOf(tried({ untold: 5 }), NOW)).toEqual({
      said: 'Would have held at least 12 of 40 changes in the last 30 days.',
      more: '5 more cannot be told: their size was not recorded.',
    });
    expect(saidOf(tried({ held: 0, untold: 1, sized: false }), NOW)).toEqual({
      said: 'Unknown for 1 of 40 changes in the last 30 days.',
      more: 'Its details were not recorded.',
    });
    expect(saidOf(tried({ alwaysHeld: 2 }), NOW).more).toBe(
      '2 more change approvals. Those wait as soon as there is a policy.',
    );
    expect(saidOf(tried({ held: 0, untold: 3, alwaysHeld: 1 }), NOW).more).toBe(
      'Their size was not recorded. 1 more changes approvals. That waits as soon as there is a policy.',
    );
    expect(saidOf(tried({ changes: 0, held: 0 }), NOW).said).toBe('Nobody changed anything in the last 30 days.');
  });

  it('never gives 0 for what is not known', () => {
    expect(heldText(tried({ held: 0 }))).toBe('0');
    expect(heldText(tried({ held: 0, untold: 3 }))).toBe('Unknown');
    expect(heldText(tried({ untold: 3 }))).toBe('At least 12');
  });

  it('names the day it counts from when that is not 30 days ago', () => {
    const young = tried({ since: '2026-12-03T08:00:00Z' });
    expect(inPeriod(young, NOW)).toBe('since 3 Dec');
    expect(periodTitle(tried(), NOW)).toBe('Last 30 days');
    expect(saidOf(tried({ limited: true, changes: 5000 }), NOW).said).toBe(
      'Would have held 12 of the latest 5,000 changes since 18 Nov.',
    );
  });
});
