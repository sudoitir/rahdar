import { describe, expect, it } from 'vitest';

import { METRIC_RANGES, type MetricRange } from '../../kernel/time/ranges.ts';
import type { EstateSeries } from './api.ts';
import { parseDashboardSearch, validateEstateSearch } from './search.ts';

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

describe('the Dashboard search', () => {
  it('defaults to one hour and keeps nothing it does not use', () => {
    expect(parseDashboardSearch({})).toEqual({ range: '1h' });
    expect(parseDashboardSearch({ range: '6h', view: 'table', split: 'cluster' })).toEqual({ range: '6h' });
  });

  it.each(METRIC_RANGES)('accepts the range %s', (range) => {
    expect(parseDashboardSearch({ range }).range).toBe(range);
  });

  it('ignores a value it does not know instead of failing', () => {
    expect(parseDashboardSearch({ range: '3d' })).toEqual({ range: '1h' });
  });

  it('reads the same ranges as the generated EstateRange enum of the series endpoint', () => {
    // A compile-time check against the generated schema: a range one side adds and the other lacks fails the typecheck.
    type Same<A, B> = [A] extends [B] ? ([B] extends [A] ? true : false) : false;
    const same: Same<EstateSeries['range'], MetricRange> = true;
    expect(same).toBe(true);
    expect([...METRIC_RANGES]).toEqual(['15m', '1h', '6h', '24h', '7d', '30d', '90d', '13mo']);
  });
});
