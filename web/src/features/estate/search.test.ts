import { describe, expect, it } from 'vitest';

import { validateEstateSearch } from './search.ts';

describe('the estate subscriptions search', () => {
  it('keeps a name filter, a cluster and a sort', () => {
    expect(validateEstateSearch({ q: 'orders', cluster: 'c1', sort: '-backlog' })).toEqual({
      q: 'orders',
      cluster: 'c1',
      sort: '-backlog',
    });
  });

  it('drops empty and non-text values, so a default is never written into the address', () => {
    expect(validateEstateSearch({ q: '', cluster: 7, sort: null })).toEqual({});
    expect(validateEstateSearch({})).toEqual({});
  });

  it('keeps a page after the first, whole, and drops the first and anything that is not a number', () => {
    expect(validateEstateSearch({ page: 3 })).toEqual({ page: 3 });
    expect(validateEstateSearch({ page: '4' })).toEqual({ page: 4 });
    expect(validateEstateSearch({ page: 2.9 })).toEqual({ page: 2 });
    expect(validateEstateSearch({ page: 1 })).toEqual({});
    expect(validateEstateSearch({ page: 0 })).toEqual({});
    expect(validateEstateSearch({ page: 'next' })).toEqual({});
  });
});
