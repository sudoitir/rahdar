import { describe, expect, it } from 'vitest';

import type { AttentionRow } from './AttentionList.tsx';
import { attentionFact } from './attentionFact.ts';

const rows = (...severities: AttentionRow['severity'][]): AttentionRow[] =>
  severities.map((severity, i) => ({ id: String(i), severity, subject: 's' + i, source: 'Alerts', words: 'w' }));

describe('attentionFact', () => {
  it('says nothing when nothing critical or warning is listed', () => {
    expect(attentionFact([])).toBeNull();
    expect(attentionFact(rows('info', 'info'))).toBeNull();
  });

  it('counts critical first, then warnings, in the singular for one', () => {
    expect(attentionFact(rows('critical'))).toBe('1 critical item needs attention');
    expect(attentionFact(rows('warning', 'warning'))).toBe('2 warning items need attention');
    expect(attentionFact(rows('critical', 'critical', 'critical', 'warning', 'info'))).toBe(
      '3 critical and 1 warning items need attention',
    );
  });

  it('says "at least" of the severity the cut list ends in, and leaves out what it cannot count', () => {
    expect(attentionFact(rows('critical', 'warning', 'warning'), 30)).toBe(
      '1 critical and at least 2 warning items need attention',
    );
    expect(attentionFact(rows('critical', 'critical'), 5)).toBe('at least 2 critical items need attention');
  });
});
