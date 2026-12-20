import { describe, expect, it } from 'vitest';

import { planOf, PROD_EU, PROD_US } from './planFixture.ts';
import { clustersLabel, relativeInterval } from './scopeLabels.ts';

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

describe('clustersLabel', () => {
  it('names the unreadable clusters on the trigger, so a partial scope never reads as the whole estate', () => {
    const plan = planOf();
    plan.scope = { ...plan.scope, kind: 'ALL', searched: [PROD_EU], notReadable: [PROD_US] };
    expect(clustersLabel(plan)).toBe('All readable (1 of 2)');
  });

  it('keeps All clusters when every cluster is readable', () => {
    const plan = planOf();
    plan.scope = { ...plan.scope, kind: 'ALL', searched: [PROD_EU], notReadable: [] };
    expect(clustersLabel(plan)).toBe('All clusters');
  });
});
