// Resolves the real tokens of web/src/theme.ts and web/src/theme.css into tokens.css.
// Plain text parsing, no TypeScript import. Run: node gen-tokens.mjs
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const web = resolve(here, '../../../../web/src');
const ts = readFileSync(resolve(web, 'theme.ts'), 'utf8');
const css = readFileSync(resolve(web, 'theme.css'), 'utf8');

// Mantine's own default ramps, used by the code and chart tokens that name them (grape, violet, cyan, indigo).
// They are not in theme.ts: Mantine supplies them.
const mantineDefaults = {
  grape: ['#f8f0fc', '#f3d9fa', '#eebefa', '#e599f7', '#da77f2', '#cc5de8', '#be4bdb', '#ae3ec9', '#9c36b5', '#862e9c'],
  violet: ['#f3f0ff', '#e5dbff', '#d0bfff', '#b197fc', '#9775fa', '#845ef7', '#7950f2', '#7048e8', '#6741d9', '#5f3dc4'],
  cyan: ['#e3fafc', '#c5f6fa', '#99e9f2', '#66d9e8', '#3bc9db', '#22b8cf', '#15aabf', '#1098ad', '#0c8599', '#0b7285'],
  indigo: ['#edf2ff', '#dbe4ff', '#bac8ff', '#91a7ff', '#748ffc', '#5c7cfa', '#4c6ef5', '#4263eb', '#3b5bdb', '#364fc7'],
};

// 1. Palettes: const <name>: MantineColorsTuple = [ '#..', ... ];
const palettes = {};
for (const m of ts.matchAll(/const (\w+): MantineColorsTuple = \[([\s\S]*?)\];/g)) {
  palettes[m[1]] = [...m[2].matchAll(/'(#[0-9A-Fa-f]{6})'/g)].map((x) => x[1]);
}
// 2. The names Mantine sees, from the colors: { ... } block of createTheme.
const colorsBlock = ts.match(/colors: \{([\s\S]*?)\n  \},/)[1].replace(/\/\/.*$/gm, '');
const names = {};
for (const m of colorsBlock.matchAll(/(\w+),|(\w+): (\w+),/g)) {
  if (m[1]) names[m[1]] = palettes[m[1]];
  else names[m[2]] = palettes[m[3]];
}
for (const [k, v] of Object.entries(mantineDefaults)) names[k] = names[k] ?? v;
for (const [k, v] of Object.entries(names)) if (!v) throw new Error('palette missing: ' + k);

const shadows = {};
const shadowsBlock = ts.match(/shadows: \{([\s\S]*?)\n  \},/)[1];
for (const m of shadowsBlock.matchAll(/(\w+): '([^']+)'/g)) shadows[m[1]] = m[2];

// 3. cssVariablesResolver: light and dark blocks, expressions such as graphite[0], t.white, cobalt[8].
const resolver = ts.slice(ts.indexOf('export const cssVariablesResolver'));
const evalExpr = (expr) => {
  expr = expr.trim();
  if (expr === 't.white') return '#ffffff';
  const m = expr.match(/^(\w+)\[(\d)\]$/);
  if (!m) throw new Error('cannot resolve ' + expr);
  const p = palettes[m[1]];
  if (!p) throw new Error('no palette ' + m[1]);
  return p[Number(m[2])];
};
const block = (name) => {
  const body = resolver.match(new RegExp(name + ': \\{([\\s\\S]*?)\\n    \\},'))[1];
  const out = {};
  for (const m of body.matchAll(/'(--[\w-]+)': ([^,]+),/g)) out[m[1]] = evalExpr(m[2]);
  return out;
};
const light = block('light');
const dark = block('dark');

// The numbers from "other" and the variables block.
const dens = ts.match(/compact: \{ rowH: (\d+), pad: (\d+) \},\s*comfortable: \{ rowH: (\d+), pad: (\d+) \}/);
const mot = ts.match(/motion: \{ fast: (\d+), base: (\d+), slow: (\d+) \}/);
const lay = ts.match(/layout: \{ navW: (\d+), navRailW: (\d+) \}/);
const fixed = {
  '--as-row-h-compact': dens[1] / 16 + 'rem',
  '--as-row-h-comfortable': dens[3] / 16 + 'rem',
  '--as-cell-pad-compact': dens[2] / 16 + 'rem',
  '--as-cell-pad-comfortable': dens[4] / 16 + 'rem',
  '--as-duration-fast': mot[1] + 'ms',
  '--as-duration-base': mot[2] + 'ms',
  '--as-duration-slow': mot[3] + 'ms',
  '--as-nav-w': lay[1] / 16 + 'rem',
  '--as-row-h': dens[1] / 16 + 'rem',
  '--as-cell-pad': dens[2] / 16 + 'rem',
};

// 4. theme.css: first ":root {" block is dark, the light block overrides.
const rootDark = css.match(/\n:root \{([\s\S]*?)\n\}/)[1];
const rootLight = css.match(/:root\[data-mantine-color-scheme='light'\] \{([\s\S]*?)\n\}/)[1];
const decls = (txt) => {
  const o = {};
  const clean = txt.replace(/\/\*[\s\S]*?\*\//g, '');
  for (const m of clean.matchAll(/(--[\w-]+):\s*([^;]+);/g)) o[m[1]] = m[2].trim().replace(/\s+/g, ' ');
  return o;
};
const darkDecl = decls(rootDark);
const lightDecl = { ...darkDecl, ...decls(rootLight) };

const mantineVars = (scheme) => {
  const v = { ...(scheme === 'light' ? light : dark) };
  for (const [name, p] of Object.entries(names)) p.forEach((hex, i) => (v['--mantine-color-' + name + '-' + i] = hex));
  for (const [k, s] of Object.entries(shadows)) v['--mantine-shadow-' + k] = s;
  v['--mantine-scale'] = '1';
  return v;
};

const resolveAll = (decl, scheme) => {
  const env = { ...mantineVars(scheme), ...decl };
  const seen = new Set();
  const res = (name) => {
    let val = env[name];
    if (val === undefined) throw new Error('unresolved ' + name);
    let guard = 0;
    while (/var\(/.test(val) && guard++ < 20) {
      val = val.replace(/var\((--[\w-]+)(?:,[^)]*)?\)/g, (_, n) => res(n));
    }
    return val;
  };
  const out = {};
  for (const name of Object.keys(decl)) {
    if (!name.startsWith('--as-')) continue;
    try {
      out[name] = res(name);
    } catch (e) {
      seen.add(name + ' (' + e.message + ')');
    }
  }
  return { out, skipped: [...seen] };
};

const d = resolveAll(darkDecl, 'dark');
const l = resolveAll(lightDecl, 'light');
// A resolved value that still carries calc() on a Mantine scale is layout, not a token the mockup needs.
const emit = (o) => Object.entries(o).map(([k, v]) => '  ' + k + ': ' + v + ';').join('\n');
const lightOnly = Object.fromEntries(Object.entries(l.out).filter(([k, v]) => d.out[k] !== v));

const header = '/* Generated by gen-tokens.mjs from web/src/theme.ts and web/src/theme.css. Do not edit by hand. */\n';
const text =
  header +
  ':root {\n' +
  emit({ ...fixed, ...d.out }) +
  '\n}\n\n[data-scheme=light] {\n' +
  emit(lightOnly) +
  '\n}\n';
writeFileSync(resolve(here, 'tokens.css'), text);
console.log('dark tokens:', Object.keys(d.out).length, 'light overrides:', Object.keys(lightOnly).length);
if (d.skipped.length) console.log('skipped (layout from Mantine scale, not used by the mockup):', d.skipped.join('; '));
