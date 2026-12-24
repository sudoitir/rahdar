import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { DEFAULT_THEME, mergeMantineTheme } from '@mantine/core';
import { describe, expect, it } from 'vitest';

import { cssVariablesResolver, theme } from './theme.ts';
import { ICON } from './ui/icons.ts';

/**
 * WCAG contrast of the semantic tokens (ADR-0286): every text token on every surface token, and every
 * non-text mark on the surfaces it is drawn on, in both schemes. The values are read from the files the
 * browser reads, `theme.css` and the theme's own tuples and resolver, so the test cannot drift from them.
 */

type Rgba = readonly [number, number, number, number];
type Vars = Record<string, string>;
type Scheme = 'light' | 'dark';

const TEXT_MIN = 4.5;
const NON_TEXT_MIN = 3;
/** Two colours the eye must tell apart as different hues (accent against a tone or a chart series), in OKLab. */
const DISTANCE_MIN = 0.12;
/** A selected row and a hovered one differ in lightness, not in hue alone. */
const SELECTED_APART_MIN = 1.1;
/** Two status colours that must be told apart differ in lightness too, not in hue alone. */
const STATUS_APART_MIN = 1.5;

const mantine = mergeMantineTheme(DEFAULT_THEME, theme);
const css = readFileSync(resolve(process.cwd(), 'src/theme.css'), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');

/** The declarations of every top-level rule whose selector is exactly `selector`. */
function declarations(selector: string): Vars {
  const out: Vars = {};
  for (const [, sel, body] of css.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    if (sel.trim() !== selector) continue;
    for (const decl of body.split(';')) {
      const colon = decl.indexOf(':');
      if (colon > 0) out[decl.slice(0, colon).trim()] = decl.slice(colon + 1).trim();
    }
  }
  return out;
}

/** What `MantineProvider` puts on `:root` for a scheme: the colour ramps, then the resolver's variables. */
function mantineVars(scheme: Scheme): Vars {
  const vars: Vars = { '--mantine-color-white': mantine.white, '--mantine-color-black': mantine.black };
  for (const [name, tuple] of Object.entries(mantine.colors)) {
    tuple.forEach((value, i) => (vars[`--mantine-color-${name}-${i}`] = value));
  }
  const resolved = cssVariablesResolver(mantine);
  return { ...vars, ...resolved.variables, ...resolved[scheme] };
}

function schemeVars(scheme: Scheme): Vars {
  return {
    ...mantineVars(scheme),
    ...declarations(':root'),
    ...(scheme === 'light' ? declarations(":root[data-mantine-color-scheme='light']") : {}),
  };
}

function value(vars: Vars, name: string, depth = 0): string {
  const raw = vars[name];
  if (raw === undefined || depth > 12) throw new Error(`${name} does not resolve`);
  return raw.replace(/var\((--[\w-]+)\)/g, (_, ref: string) => value(vars, ref, depth + 1));
}

function parse(color: string): Rgba {
  const hex = /^#([0-9a-f]{3}|[0-9a-f]{6})$/i.exec(color);
  if (hex) {
    const digits = hex[1].length === 3 ? [...hex[1]].map((d) => d + d).join('') : hex[1];
    const n = parseInt(digits, 16);
    return [(n >> 16) & 255, (n >> 8) & 255, n & 255, 1];
  }
  const rgba = /^rgba?\(([^)]+)\)$/.exec(color);
  if (rgba) {
    const [r, g, b, a = '1'] = rgba[1].split(',').map((part) => part.trim());
    return [Number(r), Number(g), Number(b), Number(a)];
  }
  throw new Error(`cannot read the colour "${color}"`);
}

/** `top` laid over the opaque `under`. */
function over(top: Rgba, under: Rgba): Rgba {
  const a = top[3];
  return [0, 1, 2].map((i) => top[i] * a + under[i] * (1 - a)).concat(1) as unknown as Rgba;
}

function luminance([r, g, b]: Rgba): number {
  const [lr, lg, lb] = [r, g, b].map((c) => {
    const s = c / 255;
    return s <= 0.03928 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * lr + 0.7152 * lg + 0.0722 * lb;
}

function ratio(a: Rgba, b: Rgba): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

const SURFACES = [
  '--as-surface',
  '--as-surface-raised',
  '--as-surface-sunken',
  '--as-surface-overlay',
  '--as-grid-header-bg',
  '--as-grid-row-hover',
  '--as-row-open',
  '--as-code-bg',
  '--as-canvas-sunken',
  '--as-graph-node-bg',
  '--as-flow-node-bg',
  '--as-palette-bg',
];

/** Translucent surfaces: a tint is always laid over a surface, here the two a row sits on. */
const TINTS = ['--as-selected', '--as-grid-row-fresh', '--as-code-active-line'];
const TINTED_ON = ['--as-surface', '--as-surface-raised', '--as-surface-sunken', '--as-code-bg'];

const TEXT = [
  '--as-text',
  '--as-text-dimmed',
  '--as-table-header-text',
  '--as-link',
  '--as-ok',
  '--as-warning',
  '--as-danger',
  '--as-grid-num',
  '--as-grid-stale',
  '--as-live',
  '--as-stale',
  '--as-offline',
  '--as-node-live',
  '--as-node-backup',
  '--as-node-unmanaged',
  '--as-tone-info-fg',
  '--as-tone-warning-fg',
  '--as-tone-danger-fg',
  '--as-flow-fault',
  '--as-flow-depth',
  '--as-flow-lane',
  '--as-chart-axis',
  '--mantine-color-error',
  '--mantine-color-dimmed',
];

/** Syntax colours are text too, but only the editor and the code blocks draw them: on the surfaces below. */
const CODE_TEXT = [
  '--as-code-keyword',
  '--as-code-string',
  '--as-code-number',
  '--as-code-comment',
  '--as-code-property',
  '--as-code-meta',
];
const CODE_ON = [
  '--as-surface',
  '--as-surface-raised',
  '--as-code-bg',
  '--as-grid-row-hover',
  '--as-code-active-line over --as-surface',
  '--as-code-active-line over --as-code-bg',
];

/** Marks that carry state or find the eye (focus, a control's edge, a series, an edge of the graph). */
const NON_TEXT = [
  '--as-accent',
  '--as-accent-fill',
  '--as-border-strong',
  '--as-tone-info-fg',
  '--as-tone-warning-fg',
  '--as-tone-danger-fg',
  '--as-node-split-brain',
  '--as-node-down',
  '--as-axis-broken',
  '--as-graph-edge-behind',
  '--as-alert-dot',
  '--as-flow-edge',
  '--as-flow-dot',
  '--as-chart-1',
  '--as-chart-2',
  '--as-chart-3',
  '--as-chart-4',
  '--as-chart-threshold',
  '--as-chart-seq-1',
  '--as-chart-seq-2',
  '--as-chart-seq-3',
  '--as-series-1',
  '--as-series-2',
  '--as-series-3',
  '--as-series-4',
  '--as-series-5',
  '--as-line-1',
  '--as-line-2',
  '--as-line-3',
  '--as-line-4',
  '--as-line-5',
];

/** The marks of a lane, on the page it is drawn on: the two roads, the edge that says how much waits, and the walls. */
const LANE_MARKS = [
  '--as-lane-road',
  '--as-lane-edge',
  '--as-lane-warning-edge',
  '--as-lane-danger',
  '--as-border-strong',
];
const LANE_ON = ['--as-surface', '--as-surface-raised'];
/** The words on a load, and the fill they stand on (Lane.module.css). */
const LANE_WORDS = [
  ['--as-lane-ink', '--as-lane-warning'],
  ['--as-surface', '--as-lane-danger'],
];
const NON_TEXT_ON = [
  '--as-surface',
  '--as-surface-raised',
  '--as-surface-sunken',
  '--as-canvas-sunken',
  '--as-graph-node-bg',
  '--as-flow-node-bg',
];

/** What a filled control sits on: the page, a raised surface and a header. */
const FILL_ON = [
  '--as-surface',
  '--as-surface-raised',
  '--as-surface-sunken',
  '--as-surface-overlay',
  '--as-grid-header-bg',
];

/** The tones, as text on their own tinted background. */
const TONES = ['info', 'warning', 'danger'];
/** Every colour the accent must stay a distinct hue from: the tones' text and every chart series. */
const DISTINCT_FROM_ACCENT = [
  ...TONES.map((tone) => `--as-tone-${tone}-fg`),
  '--as-chart-1',
  '--as-chart-2',
  '--as-chart-3',
  '--as-chart-4',
  '--as-chart-seq-1',
  '--as-chart-seq-2',
  '--as-chart-seq-3',
  '--as-line-1',
  '--as-line-2',
  '--as-line-3',
  '--as-line-4',
  '--as-line-5',
];

/** OKLab, from sRGB 0-255 (Ottosson). */
function oklab([r, g, b]: Rgba): [number, number, number] {
  const lin = (c: number) => {
    const s = c / 255;
    return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
  };
  const [lr, lg, lb] = [lin(r), lin(g), lin(b)];
  const l = Math.cbrt(0.4122214708 * lr + 0.5363325363 * lg + 0.0514459929 * lb);
  const m = Math.cbrt(0.2119034982 * lr + 0.6806995451 * lg + 0.1073969566 * lb);
  const s = Math.cbrt(0.0883024619 * lr + 0.2817188376 * lg + 0.6299787005 * lb);
  return [
    0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s,
    1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s,
    0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s,
  ];
}

function distance(a: Rgba, b: Rgba): number {
  const [x, y] = [oklab(a), oklab(b)];
  return Math.hypot(x[0] - y[0], x[1] - y[1], x[2] - y[2]);
}

/** What a table can lay under a strong border: a surface, a hovered row, and the selected and fresh tints. */
const ROW_TINTS = ['--as-selected', '--as-grid-row-fresh'];
const ROW_ON = [
  '--as-surface',
  '--as-surface-raised',
  '--as-grid-row-hover',
  '--as-row-open',
  ...ROW_TINTS.flatMap((tint) =>
    ['--as-surface', '--as-surface-raised', '--as-code-bg'].map((u) => `${tint} over ${u}`),
  ),
];

function surfaces(vars: Vars): Map<string, Rgba> {
  const out = new Map<string, Rgba>();
  for (const name of SURFACES) out.set(name, parse(value(vars, name)));
  for (const tint of TINTS) {
    for (const under of TINTED_ON) {
      out.set(`${tint} over ${under}`, over(parse(value(vars, tint)), out.get(under) as Rgba));
    }
  }
  return out;
}

function below(vars: Vars, tokens: string[], on: Map<string, Rgba>, min: number): string[] {
  const failures: string[] = [];
  for (const token of tokens) {
    const color = parse(value(vars, token));
    for (const [surface, background] of on) {
      const r = ratio(over(color, background), background);
      if (r < min) failures.push(`${token} on ${surface}: ${r.toFixed(2)}:1`);
    }
  }
  return failures;
}

describe.each<Scheme>(['light', 'dark'])('contrast in the %s scheme', (scheme) => {
  const vars = schemeVars(scheme);
  const all = surfaces(vars);

  it(`gives every text token ${TEXT_MIN}:1 on every surface`, () => {
    expect(below(vars, TEXT, all, TEXT_MIN)).toEqual([]);
  });

  it(`keeps the sidebar's rows at ${TEXT_MIN}:1 on the sunken surface: resting, hovered (6% ink) and open (10% ink)`, () => {
    // A row's fill is the text colour at 6% and 10% over the sidebar's surface (NavItem.module.css), so the words are
    // measured on those composites, not on the bare surface.
    const sunken = all.get('--as-surface-sunken') as Rgba;
    const ink = parse(value(vars, '--as-text'));
    const fills = new Map<string, Rgba>([
      ['sunken', sunken],
      ['hovered row on sunken', over([ink[0], ink[1], ink[2], 0.06], sunken)],
      ['open row on sunken', over([ink[0], ink[1], ink[2], 0.1], sunken)],
    ]);
    expect(below(vars, ['--as-text', '--as-text-dimmed'], fills, TEXT_MIN)).toEqual([]);
  });

  it(`gives every syntax colour ${TEXT_MIN}:1 on the surfaces the editor draws it on`, () => {
    const on = new Map(CODE_ON.map((name) => [name, all.get(name) as Rgba]));
    expect(below(vars, CODE_TEXT, on, TEXT_MIN)).toEqual([]);
  });

  it(`gives every state mark and chart series ${NON_TEXT_MIN}:1 on the surfaces it is drawn on`, () => {
    const on = new Map(NON_TEXT_ON.map((name) => [name, all.get(name) as Rgba]));
    expect(below(vars, NON_TEXT, on, NON_TEXT_MIN)).toEqual([]);
  });

  it(`keeps a filled control's label at ${TEXT_MIN}:1, resting and hovered`, () => {
    // A number, not a per-scheme pair: the label `autoContrast` picks is fixed when the control renders.
    expect(typeof theme.primaryShade).toBe('number');
    const fillShade = theme.primaryShade as number;
    const white: Rgba = [255, 255, 255, 1];
    const black: Rgba = [0, 0, 0, 1];
    const failures: string[] = [];
    for (const name of ['teal', 'amber', 'signal']) {
      // Teal lifts on hover (step 5, see the theme's variantColorResolver); the others take the next step.
      for (const step of [fillShade, name === 'teal' ? fillShade - 1 : fillShade + 1]) {
        const fill = parse(mantine.colors[name][step]);
        // What `autoContrast` does: black on a light fill, white on a dark one.
        const label = luminance(fill) > (theme.luminanceThreshold ?? 0.3) ? black : white;
        const r = ratio(label, fill);
        if (r < TEXT_MIN) failures.push(`${name}-${step} filled: ${r.toFixed(2)}:1`);
      }
    }
    expect(failures).toEqual([]);
  });

  it(`gives the primary fill ${NON_TEXT_MIN}:1 against the surfaces it sits on, resting and hovered`, () => {
    const fillShade = theme.primaryShade as number;
    const failures: string[] = [];
    for (const step of [fillShade, fillShade - 1]) {
      const fill = parse(mantine.colors.teal[step]);
      for (const name of FILL_ON) {
        const r = ratio(fill, all.get(name) as Rgba);
        if (r < NON_TEXT_MIN) failures.push(`teal-${step} on ${name}: ${r.toFixed(2)}:1`);
      }
    }
    expect(failures).toEqual([]);
  });

  it(`keeps warning and danger ${STATUS_APART_MIN}:1 apart in lightness`, () => {
    const r = ratio(parse(value(vars, '--as-warning')), parse(value(vars, '--as-danger')));
    expect(r).toBeGreaterThanOrEqual(STATUS_APART_MIN);
  });

  it(`gives every tone's text ${TEXT_MIN}:1 on its own background`, () => {
    const failures: string[] = [];
    for (const tone of TONES) {
      const fg = parse(value(vars, `--as-tone-${tone}-fg`));
      const bg = parse(value(vars, `--as-tone-${tone}-bg`));
      const r = ratio(fg, bg);
      if (r < TEXT_MIN) failures.push(`${tone}: ${r.toFixed(2)}:1`);
    }
    expect(failures).toEqual([]);
  });

  it('keeps the hairline decorative (under 3:1) and the strong edge a boundary (3:1)', () => {
    const page = all.get('--as-surface') as Rgba;
    expect(ratio(parse(value(vars, '--as-border')), page)).toBeLessThan(NON_TEXT_MIN);
    expect(ratio(parse(value(vars, '--as-border-strong')), page)).toBeGreaterThanOrEqual(NON_TEXT_MIN);
  });

  it(`tells a selected row from a hovered one by lightness (${SELECTED_APART_MIN}:1)`, () => {
    const hover = parse(value(vars, '--as-row-hover'));
    const failures: string[] = [];
    for (const under of ['--as-surface', '--as-surface-raised']) {
      const r = ratio(all.get(`--as-selected over ${under}`) as Rgba, hover);
      if (r < SELECTED_APART_MIN) failures.push(`selected over ${under} vs hover: ${r.toFixed(2)}:1`);
    }
    expect(failures).toEqual([]);
  });

  it(`marks the row open beside its list with an edge at ${NON_TEXT_MIN}:1, and never by its fill alone`, () => {
    // The fill is one neutral step past the hovered row's and no more, so the edge carries it.
    const open = all.get('--as-row-open') as Rgba;
    expect(ratio(open, all.get('--as-surface') as Rgba)).toBeGreaterThanOrEqual(SELECTED_APART_MIN);
    expect(ratio(parse(value(vars, '--as-accent')), open)).toBeGreaterThanOrEqual(NON_TEXT_MIN);
  });

  it(`gives the range picker's chosen range its label at ${TEXT_MIN}:1 and its line ${NON_TEXT_MIN}:1`, () => {
    // The picker has no trough: words on the page or on a card, the chosen one in ink over a line in the accent.
    for (const under of ['--as-surface', '--as-surface-raised'].map((name) => all.get(name) as Rgba)) {
      expect(ratio(parse(value(vars, '--as-text')), under)).toBeGreaterThanOrEqual(TEXT_MIN);
      expect(ratio(parse(value(vars, '--as-accent')), under)).toBeGreaterThanOrEqual(NON_TEXT_MIN);
    }
  });

  it(`gives the marks of a lane ${NON_TEXT_MIN}:1 on the page, and the words on a load ${TEXT_MIN}:1`, () => {
    const on = new Map(LANE_ON.map((name) => [name, all.get(name) as Rgba]));
    expect(below(vars, LANE_MARKS, on, NON_TEXT_MIN)).toEqual([]);
    for (const [words, load] of LANE_WORDS) {
      const r = ratio(parse(value(vars, words)), parse(value(vars, load)));
      expect(r, `${words} on ${load}`).toBeGreaterThanOrEqual(TEXT_MIN);
    }
  });

  it(`gives the strong border ${NON_TEXT_MIN}:1 on every row tint`, () => {
    const on = new Map(ROW_ON.map((name) => [name, all.get(name) as Rgba]));
    expect(below(vars, ['--as-border-strong'], on, NON_TEXT_MIN)).toEqual([]);
  });
});

describe('the accent', () => {
  it('has a fill and a hover inside the luminance band that carries a white label and 3:1 on every surface', () => {
    // The band's floor is set by the lightest dark surface the fill sits on, its ceiling by autoContrast.
    const dark = schemeVars('dark');
    const lightest = Math.max(...FILL_ON.map((name) => luminance(parse(value(dark, name)))));
    const floor = NON_TEXT_MIN * (lightest + 0.05) - 0.05;
    const ceiling = theme.luminanceThreshold ?? 0.3;
    const shade = theme.primaryShade as number;
    for (const step of [shade, shade - 1]) {
      const l = luminance(parse(mantine.colors.teal[step]));
      expect(l, `teal-${step}`).toBeGreaterThanOrEqual(floor);
      expect(l, `teal-${step}`).toBeLessThanOrEqual(ceiling);
    }
  });

  it('lifts on hover: the hover is lighter than the fill, not darker', () => {
    const shade = theme.primaryShade as number;
    expect(luminance(parse(mantine.colors.teal[shade - 1]))).toBeGreaterThan(
      luminance(parse(mantine.colors.teal[shade])),
    );
  });

  it(`stays ${DISTANCE_MIN} apart in OKLab from every tone and chart colour, fill and text, in both schemes`, () => {
    const failures: string[] = [];
    for (const scheme of ['light', 'dark'] as const) {
      const vars = schemeVars(scheme);
      for (const accent of ['--as-accent-fill', '--as-link']) {
        const a = parse(value(vars, accent));
        for (const other of DISTINCT_FROM_ACCENT) {
          const d = distance(a, parse(value(vars, other)));
          if (d < DISTANCE_MIN) failures.push(`${scheme} ${accent} vs ${other}: ${d.toFixed(3)}`);
        }
      }
    }
    expect(failures).toEqual([]);
  });
});

describe('the token layer', () => {
  it('mirrors the icon sizes of ui/icons.ts in --as-icon-*', () => {
    const root = declarations(':root');
    for (const [name, px] of Object.entries(ICON)) {
      expect(root[`--as-icon-${name}`]).toBe(`${px / 16}rem`);
    }
  });

  it('keeps every chart series off the accent', () => {
    for (const scheme of ['light', 'dark'] as const) {
      const vars = schemeVars(scheme);
      const accent = value(vars, '--as-accent');
      for (const series of ['--as-chart-1', '--as-chart-2', '--as-chart-3', '--as-chart-4']) {
        expect(value(vars, series)).not.toBe(accent);
      }
    }
  });
});
