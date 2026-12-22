import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';

import { FEATURE_EDGES } from '../lint/boundaries.ts';

/**
 * The project's own lint configuration, run on a small source tree of its own: each module boundary (ADR-0074) and
 * each rule that keeps a string from becoming markup or code (ADR-0168) refuses what it is for, and accepts what the
 * code does instead. A linter that loads no plugin or matches no path reports nothing, which is why this exists.
 */
const web = resolve(import.meta.dirname, '..');

/** The modules the fixtures import. A boundary is decided by the file an import resolves to, so each one exists. */
const MODULES = [
  'src/branding.ts',
  'src/stray/index.ts',
  'src/app/router.ts',
  'src/kernel/feature.ts',
  'src/kernel/api/schema.d.ts',
  'src/ui/Page.ts',
  'src/sdk/index.ts',
  'src/test/render.ts',
  ...['clusters', 'plugins', ...new Set(Object.entries(FEATURE_EDGES).flatMap(([from, to]) => [from, ...to]))].flatMap(
    (id) => [`src/features/${id}/index.ts`, `src/features/${id}/api.ts`],
  ),
];

interface Case {
  readonly name: string;
  readonly path: string;
  readonly code: string;
  /** The rule that must fire, or none. */
  readonly rule?: string;
}

const BOUNDARY = 'boundaries(dependencies)';

const edge = (from: string, to: string, rule?: string): Case => ({
  name: `${from} → ${to}`,
  path: from,
  code: `import '${'../'.repeat(from.split('/').length - 1)}${to}';\n`,
  rule,
});

const REFUSED_EDGES = [
  edge('src/ui/a.ts', 'src/kernel/feature.ts', BOUNDARY),
  edge('src/ui/b.ts', 'src/features/clusters/index.ts', BOUNDARY),
  edge('src/kernel/a.ts', 'src/features/clusters/index.ts', BOUNDARY),
  edge('src/kernel/b.ts', 'src/app/router.ts', BOUNDARY),
  edge('src/kernel/c.ts', 'src/test/render.ts', BOUNDARY),
  edge('src/sdk/a.ts', 'src/features/clusters/index.ts', BOUNDARY),
  edge('src/features/audit/a.ts', 'src/app/router.ts', BOUNDARY),
  edge('src/features/audit/b.ts', 'src/test/render.ts', BOUNDARY),
  edge('src/features/audit/c.ts', 'src/features/plugins/index.ts', BOUNDARY),
  // Past the entry of a feature it may use: the platform's, and one of its own edge.
  edge('src/features/audit/d.ts', 'src/features/clusters/api.ts', BOUNDARY),
  edge('src/features/audit/e.ts', 'src/features/security/api.ts', BOUNDARY),
  // A folder that is no module.
  edge('src/features/audit/f.ts', 'src/stray/index.ts', 'boundaries(no-unknown-dependencies)'),
  // An edge has one direction, and a test keeps to its own module's.
  edge('src/features/security/a.ts', 'src/features/audit/index.ts', BOUNDARY),
  edge('src/features/audit/a.test.ts', 'src/features/plugins/index.ts', BOUNDARY),
];

const ALLOWED_EDGES = [
  edge('src/ui/ok-a.ts', 'src/ui/Page.ts'),
  edge('src/features/audit/ok-root.ts', 'src/branding.ts'),
  edge('src/main.tsx', 'src/app/router.ts'),
  edge('src/ui/ok-b.ts', 'src/kernel/api/schema.d.ts'),
  edge('src/kernel/ok.ts', 'src/ui/Page.ts'),
  edge('src/sdk/ok.ts', 'src/kernel/feature.ts'),
  edge('src/app/ok.ts', 'src/features/plugins/api.ts'),
  edge('src/test/ok.ts', 'src/features/plugins/api.ts'),
  edge('src/features/audit/ok-a.ts', 'src/kernel/feature.ts'),
  edge('src/features/audit/ok-b.ts', 'src/features/audit/api.ts'),
  edge('src/features/plugins/ok.ts', 'src/features/clusters/index.ts'),
  edge('src/features/audit/ok.test.ts', 'src/test/render.ts'),
  edge('src/features/audit/fixtures.ts', 'src/test/render.ts'),
  ...Object.entries(FEATURE_EDGES).flatMap(([from, to]) =>
    to.map((id) => edge(`src/features/${from}/ok-${id}.ts`, `src/features/${id}/index.ts`)),
  ),
];

const RAW_HTML = 'rahdar(no-raw-html)';

const REFUSED_CODE = [
  [
    'dangerouslySetInnerHTML as a prop',
    'export const A = (p: { h: string }) => <div dangerouslySetInnerHTML={{ __html: p.h }} />;',
    RAW_HTML,
  ],
  [
    'dangerouslySetInnerHTML in spread props',
    'export const props = { dangerouslySetInnerHTML: { __html: "x" } };',
    RAW_HTML,
  ],
  ['innerHTML assignment', 'export const f = (el: HTMLElement, h: string) => { el.innerHTML = h; };', RAW_HTML],
  ['outerHTML assignment', 'export const f = (el: HTMLElement, h: string) => { el.outerHTML = h; };', RAW_HTML],
  [
    'insertAdjacentHTML',
    'export const f = (el: HTMLElement, h: string) => { el.insertAdjacentHTML("beforeend", h); };',
    RAW_HTML,
  ],
  ['document.write', 'export const f = (h: string) => { document.write(h); };', RAW_HTML],
  ['eval', 'export const f = (s: string) => eval(s);', 'eslint(no-eval)'],
  ['new Function', 'export const f = (s: string) => new Function(s);', 'eslint(no-new-func)'],
  ['a string passed to setTimeout', 'export const f = () => setTimeout("go()", 10);', 'eslint(no-implied-eval)'],
  ['a string passed to setInterval', 'export const f = () => setInterval("go()", 10);', 'eslint(no-implied-eval)'],
  ['a javascript: URL', 'export const url = "javascript:alert(1)";', 'eslint(no-script-url)'],
  [
    'a hook behind a condition',
    'import { useState } from "react"; export function useA(on: boolean) { if (on) useState(0); }',
    'react-hooks(rules-of-hooks)',
  ],
  ['any', 'export const f = (a: any) => a;', 'typescript(no-explicit-any)'],
  ['an unused name that starts with an underscore', 'const _dead = 1; export {};', 'eslint(no-unused-vars)'],
  [
    'a value used only as a type',
    'const LIST = ["a"] as const; export type Item = (typeof LIST)[number];',
    'eslint(no-unused-vars)',
  ],
].map(([name, code, rule], i): Case => ({ name, code, rule, path: `src/ui/refused${i}.tsx` }));

const PAYLOAD = 'export const payload = "javascript:alert(1)";';

const ALLOWED_CODE: Case[] = [
  {
    name: 'text, and a function passed to a timer',
    path: 'src/ui/allowed.tsx',
    code: 'export const f = (el: HTMLElement, text: string) => { el.textContent = text; };\nexport const g = () => setTimeout(() => undefined, 10);',
  },
  { name: 'a test that carries an attack payload', path: 'src/ui/payload.test.ts', code: PAYLOAD },
];

const REFUSED: Case[] = [
  // Only the project's own `public` folder is left out, not every folder of that name.
  {
    name: 'eval in a feature folder named public',
    path: 'src/features/public/a.ts',
    code: 'export const f = (s: string) => eval(s);',
    rule: 'eslint(no-eval)',
  },
  ...REFUSED_EDGES,
  ...REFUSED_CODE,
  {
    name: 'raw HTML in a test',
    path: 'src/ui/sink.test.ts',
    code: 'export const f = (el: HTMLElement) => { el.innerHTML = "x"; };',
    rule: RAW_HTML,
  },
];
const ALLOWED: Case[] = [...ALLOWED_EDGES, ...ALLOWED_CODE];

let root: string;
const fired = new Map<string, string[]>();

beforeAll(() => {
  root = mkdtempSync(join(tmpdir(), 'rahdar-lint-'));
  const put = (path: string, text: string): void => {
    mkdirSync(dirname(join(root, path)), { recursive: true });
    writeFileSync(join(root, path), text);
  };
  for (const path of MODULES) put(path, 'export {};\n');
  for (const { path, code } of [...REFUSED, ...ALLOWED]) put(path, code);
  put('oxlint.config.ts', `export { default } from '${join(web, 'oxlint.config.ts')}';\n`);
  let out: string;
  try {
    out = execFileSync(process.execPath, [join(web, 'node_modules/oxlint/bin/oxlint'), '-f', 'json'], {
      cwd: root,
      encoding: 'utf8',
    });
  } catch (failure) {
    // The findings are the point: Oxlint exits with 1 and has printed them.
    out = (failure as { stdout: string }).stdout;
  }
  const report = JSON.parse(out) as { diagnostics: { code?: string; message: string; filename: string }[] };
  for (const { code, message, filename } of report.diagnostics) {
    fired.set(filename, [...(fired.get(filename) ?? []), code ?? message]);
  }
}, 60_000);

afterAll(() => rmSync(root, { recursive: true, force: true }));

describe('the lint configuration', () => {
  it.each(REFUSED)('refuses $name', ({ path, rule }) => {
    expect(fired.get(path) ?? []).toContain(rule);
  });

  it.each(ALLOWED)('accepts $name', ({ path }) => {
    expect(fired.get(path) ?? []).toEqual([]);
  });
});
