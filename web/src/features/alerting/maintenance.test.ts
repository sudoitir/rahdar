import { describe, expect, it } from 'vitest';

import { phaseOf, requestOf } from './maintenance.ts';

const NOW = Date.parse('2026-12-22T10:00:00Z');

describe('a maintenance window', () => {
  it('is planned, open and ended', () => {
    const window = { startsAt: '2026-12-22T10:00:00Z', endsAt: '2026-12-22T11:00:00Z' };

    expect(phaseOf(window, NOW - 1)).toBe('planned');
    expect(phaseOf(window, NOW)).toBe('open');
    expect(phaseOf(window, NOW + 3_600_000)).toBe('ended');
  });

  it('starts now unless a time is given, which is read in the zone of the page', () => {
    const draft = { reason: ' Upgrade ', subscriptionPattern: ' ', startsAt: '', lasts: '120' };

    expect(requestOf(draft)).toEqual({
      startsAt: undefined,
      minutes: 120,
      subscriptionPattern: undefined,
      reason: 'Upgrade',
    });
    expect(requestOf({ ...draft, startsAt: '2026-12-23T20:00' }, 'Europe/Berlin').startsAt).toBe(
      '2026-12-23T19:00:00.000Z',
    );
  });
});
