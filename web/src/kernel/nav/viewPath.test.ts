import { describe, expect, it } from 'vitest';

import { clusterViewPath } from './viewPath.ts';

describe('clusterViewPath', () => {
  it('is the cluster itself for the view with no path', () => {
    expect(clusterViewPath('c1', '')).toBe('/clusters/c1');
  });

  it('adds the view under the cluster otherwise', () => {
    expect(clusterViewPath('c1', 'topology')).toBe('/clusters/c1/topology');
  });
});
