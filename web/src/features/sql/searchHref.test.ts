import { describe, expect, it } from 'vitest';

import { searchHref } from './searchHref.ts';
import { parseSearchFragment } from './searchFragment.ts';

const queryOf = (href: string) => parseSearchFragment(href.slice(href.indexOf('#'))).q;

describe('searchHref', () => {
  it('opens /search with the destination and the cluster written in the query', () => {
    const href = searchHref('prod-eu', 'orders');
    expect(href.startsWith('/search#q=')).toBe(true);
    expect(queryOf(href)).toBe(`SELECT * FROM "orders" WHERE cluster = 'prod-eu'`);
  });

  it('double-quotes a name that is also an SQL keyword', () => {
    for (const name of ['order', 'limit', 'select', 'from', 'where']) {
      expect(queryOf(searchHref('prod-eu', name))).toBe(`SELECT * FROM "${name}" WHERE cluster = 'prod-eu'`);
    }
  });

  it('quotes a name that is not a bare identifier, and doubles a quote in a cluster name', () => {
    expect(queryOf(searchHref("o'brien", 'ORDER.IN'))).toBe("SELECT * FROM \"ORDER.IN\" WHERE cluster = 'o''brien'");
  });

  it('keeps the query out of the path and the search, where a server would see it', () => {
    const href = searchHref('prod-eu', 'orders');
    expect(href.split('#')[0]).toBe('/search');
  });
});
