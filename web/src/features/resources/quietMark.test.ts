import { describe, expect, it } from 'vitest';

import { answerOf, suggestedLimit } from './quietMark.ts';

describe('the limit a queue without consumers is offered', () => {
  it.each([
    [null, 100],
    [0, 100],
    [50, 100],
    [51, 200],
    [420, 1_000],
    [4_210, 10_000],
    [260_000, 1_000_000],
  ])('is round and leaves room above %s', (waiting, limit) => {
    expect(suggestedLimit(waiting)).toBe(limit);
  });
});

it('reads 0 as consumers being expected', () => {
  expect(answerOf({ quietUpTo: 0 })).toBe('never');
  expect(answerOf({ quietUpTo: 500 })).toBe('limit');
  expect(answerOf(null)).toBe('limit');
});
