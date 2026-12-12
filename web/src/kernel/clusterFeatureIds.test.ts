import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';

import { FEATURE } from './clusterFeatureIds.ts';

describe('the cluster feature ids', () => {
  it('are the ones the backend declares', () => {
    const java = readFileSync(
      resolve(process.cwd(), '../src/main/java/io/github/sudoitir/rahdar/kernel/plugin/ClusterFeatureIds.java'),
      'utf8',
    );
    const declared = [...java.matchAll(/public static final String [A-Z_]+ = "([^"]+)";/g)].map((m) => m[1]).sort();
    expect(Object.values(FEATURE).sort()).toEqual(declared);
  });
});
