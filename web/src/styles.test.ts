import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

describe('the style sheets', () => {
  it('take every sheet of the component library in its cascade layer, so that the load order cannot decide a tie', () => {
    const library = [...readFileSync('src/styles.ts', 'utf8').matchAll(/@mantine\/[^']+/g)].map(([path]) => path);
    expect(library.length).toBeGreaterThan(0);
    for (const path of library) expect(path).toMatch(/\/styles\.layer\.css$/);
  });
});
