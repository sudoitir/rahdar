import { describe, expect, it } from 'vitest';

import { describeMarks } from './editorMarks.ts';

const mark = (severity: 'error' | 'warning', message: string, from: number) => ({
  severity,
  code: 'X',
  message,
  range: { from, to: from + 1 },
  fixes: [],
});

describe('describeMarks', () => {
  it('names the first error with its column', () => {
    expect(describeMarks('SELECT * FROM a WHERE staus = 1', [mark('error', 'Unknown column staus', 22)])).toBe(
      '1 error: Unknown column staus at column 23',
    );
  });

  it('counts errors and warnings and says nothing when there are none', () => {
    expect(describeMarks('q', [mark('warning', 'w', 0), mark('error', 'e1', 0), mark('error', 'e2', 0)])).toBe(
      '2 errors, 1 warning: e1 at column 1',
    );
    expect(describeMarks('q', [])).toBe('');
  });
});
