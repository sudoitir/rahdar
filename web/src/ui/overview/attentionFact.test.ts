import { describe, expect, it } from 'vitest';

import type { AttentionRow } from './AttentionList.tsx';
import { attentionCounts, countWords, notesNotListed } from './attentionFact.ts';

const rows = (...severities: AttentionRow['severity'][]): AttentionRow[] =>
  severities.map((severity, i) => ({ id: String(i), severity, subject: 's' + i, source: 'Alerts', words: 'w' }));

const words = (r: AttentionRow[], more = 0) => attentionCounts(r, more).map(countWords);

describe('attentionCounts', () => {
  it('is empty when nothing critical or warning is listed', () => {
    expect(attentionCounts([])).toEqual([]);
    expect(attentionCounts(rows('info', 'info'))).toEqual([]);
  });

  it('counts critical first, then warnings', () => {
    expect(words(rows('critical'))).toEqual(['1 critical']);
    expect(words(rows('warning', 'warning'))).toEqual(['2 warning']);
    expect(words(rows('critical', 'critical', 'critical', 'warning', 'info'))).toEqual(['3 critical', '1 warning']);
  });

  it('says "at least" of the severity the cut list ends in, and leaves out what it cannot count', () => {
    expect(words(rows('critical', 'warning', 'warning'), 30)).toEqual(['1 critical', 'at least 2 warning']);
    expect(words(rows('critical', 'critical'), 5)).toEqual(['at least 2 critical']);
  });
});

describe('notesNotListed', () => {
  const listed: AttentionRow[] = [
    { id: 'a', severity: 'critical', subject: 'orders.queue-1', source: 'Alerts', words: 'Backlog' },
  ];

  it('drops a note that opens with a listed subject and keeps the rest', () => {
    expect(
      notesNotListed(
        ['orders.queue-1 has held more than 10,000 messages.', 'orders.queue-10 is fine.', 'broker-3 did not answer.'],
        listed,
      ),
    ).toEqual(['orders.queue-10 is fine.', 'broker-3 did not answer.']);
  });
});
