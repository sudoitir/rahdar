import { describe, expect, it } from 'vitest';

import { purposeWords } from './columns.ts';

describe('purposeWords', () => {
  it('reads a dead-letter purpose as words in sentence case', () => {
    expect(purposeWords('dead-letter')).toBe('Dead letter');
    expect(purposeWords('expiry')).toBe('Expiry');
  });
});
