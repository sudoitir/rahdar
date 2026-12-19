import { describe, expect, it } from 'vitest';

import { relativeInterval } from './scopeLabels.ts';

describe('relativeInterval', () => {
  it('writes the ISO durations the plan answers in the words of the presets', () => {
    expect(relativeInterval('PT15M')).toBe('15 minutes');
    expect(relativeInterval('PT1H')).toBe('1 hour');
    expect(relativeInterval('PT24H')).toBe('24 hours');
    expect(relativeInterval('PT168H')).toBe('7 days');
    expect(relativeInterval('PT1H30M')).toBe('90 minutes');
  });

  it('keeps text that is not a duration, and says nothing for none', () => {
    expect(relativeInterval('1 hour')).toBe('1 hour');
    expect(relativeInterval(null)).toBeNull();
  });
});
