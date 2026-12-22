import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { expect, it } from 'vitest';

const read = (file: string) => readFileSync(resolve(import.meta.dirname, file), 'utf8');
const pairs = (text: string, pattern: RegExp) =>
  Object.fromEntries([...text.matchAll(pattern)].map(([, variable, name]) => [variable, name]));

it('names the same clusters and accounts as the seeds', () => {
  const seeds = pairs(read('../../scripts/lib/estate.sh'), /^: "\$\{(\w+):=([^}]+)\}"$/gm);
  expect(Object.keys(seeds)).toHaveLength(11);
  expect(pairs(read('estate.ts'), /named\('(\w+)', '([^']+)'\)/g)).toEqual(seeds);
});
