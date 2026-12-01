import { describe, expect, it } from 'vitest';

import { validateTopologySearch } from './topologySearch.ts';

describe('validateTopologySearch', () => {
  it('keeps a node, the table view and a sort, including a camel-case fact column', () => {
    expect(validateTopologySearch({ node: 'kafka:broker:1', view: 'table', sort: '-factlastSeen' })).toEqual({
      node: 'kafka:broker:1',
      view: 'table',
      sort: '-factlastSeen',
    });
  });

  it('leaves the graph, the default, out of the address', () => {
    expect(validateTopologySearch({ view: 'graph' })).toEqual({});
  });

  it('drops what it does not know', () => {
    expect(validateTopologySearch({ node: '', view: 'cards', sort: '../x', other: 1 })).toEqual({});
  });
});
