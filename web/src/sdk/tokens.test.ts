import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';

import { cssVariablesResolver, theme } from '../theme.ts';
import { cssVar, tokens } from './tokens.ts';

const css = readFileSync(resolve(process.cwd(), 'src/theme.css'), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
const resolved = cssVariablesResolver(theme as never);
const fromResolver = [
  ...Object.keys(resolved.variables),
  ...Object.keys(resolved.light),
  ...Object.keys(resolved.dark),
].filter((name) => name.startsWith('--as-'));

// The first block of theme.css, the one that declares the semantic tokens.
const rootBlock = css.slice(css.indexOf(':root {'), css.indexOf('\n}', css.indexOf(':root {')));
const declared = (text: string) => [...text.matchAll(/^\s*(--as-[a-z0-9-]+)\s*:/gm)].map((m) => m[1]!);
const all = new Set([...declared(css), ...fromResolver]);
const rootNames = new Set([...declared(rootBlock), ...fromResolver]);

/** Tokens a plugin must not rely on: they serve Rahdar's own screens and may change with them. */
const INTERNAL = [
  /^--as-(code|flow|graph|node|canvas)-/, // editors, diagrams and topology, which a plugin gets through their parts
  /^--as-(axis|axis-broken|alert-dot|palette-bg|skeleton|sticky-shadow|hold-duration)$/,
  /^--as-(grid|table)-/, // the one DataTable's own colours
  /^--as-series-/, // Message search charts
  /^--as-(nav|z)-/, // shell geometry and stacking
  /^--as-(lane|line)-/, // the lane's own colours, and the lines of a chart, which a plugin gets through its part
  /^--as-(gutter|list-row-h|space-.*)$/, // the page frame and its rhythm, which a plugin gets through its parts
  /^--as-(font-size-figure-panel|row-h|cell-pad|control-h|select-w|field-message)/, // sizes the parts own
];

describe('the public tokens', () => {
  it('are all declared by the theme', () => {
    for (const name of Object.values(tokens)) expect(all, name).toContain(name);
  });

  it('list every token the theme declares, unless it is marked internal', () => {
    const listed = new Set<string>(Object.values(tokens));
    const missing = [...rootNames].filter((name) => !listed.has(name) && !INTERNAL.some((rule) => rule.test(name)));
    expect(missing).toEqual([]);
  });

  it('never lists the same name twice', () => {
    const values = Object.values(tokens);
    expect(new Set(values).size).toBe(values.length);
  });

  it('come with the colour names an installed plugin may still use, as the ramps that replaced them', () => {
    expect(theme.colors?.iris).toBe(theme.colors?.teal);
    expect(theme.colors?.lagoon).toBe(theme.colors?.petrol);
  });

  it('become a var() reference', () => {
    expect(cssVar('surfaceRaised')).toBe('var(--as-surface-raised)');
  });
});
