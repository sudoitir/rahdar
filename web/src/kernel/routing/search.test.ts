import { describe, expect, it } from 'vitest';

import { keepScalarParams } from './search.ts';

describe('keepScalarParams', () => {
  it('keeps strings and finite numbers and drops everything else', () => {
    expect(
      keepScalarParams({ range: '6h', page: 2, nan: Number.NaN, flag: true, none: null, list: ['a'], obj: { a: 1 } }),
    ).toEqual({ range: '6h', page: 2 });
  });

  it('knows no key of its own', () => {
    expect(keepScalarParams({ anything: 'goes' })).toEqual({ anything: 'goes' });
    expect(keepScalarParams({})).toEqual({});
  });
});
