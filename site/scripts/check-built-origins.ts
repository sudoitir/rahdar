/**
 * The built blog loads nothing from another origin (ADR-0247 decision 4, ADR-0255).
 *
 * `check-home.ts` reads a post's Markdown before the build; this reads what VitePress actually rendered, so a way
 * of writing HTML that the Markdown check does not foresee still cannot ship. The rules are in `built-origins.ts`.
 */
import { readFile, readdir } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { builtOriginProblems } from './built-origins.ts';
import { hasBlogCsp } from './blog-csp.ts';

const DIST = resolve(dirname(fileURLToPath(import.meta.url)), '../src/.vitepress/dist');
const ALLOWED = /^https:\/\/rahdar\.dev(\/|$)/;
const problems: string[] = [];

async function pages(dir: string): Promise<string[]> {
  if (!existsSync(dir)) return [];
  const out: string[] = [];
  for (const e of await readdir(dir, { withFileTypes: true })) {
    const p = join(dir, e.name);
    if (e.isDirectory()) out.push(...(await pages(p)));
    else if (e.name.endsWith('.html')) out.push(p);
  }
  return out;
}

let checked = 0;
for (const file of (await Promise.all(['blog', 'fa/blog', 'zh/blog'].map((d) => pages(join(DIST, d))))).flat()) {
  checked++;
  const html = await readFile(file, 'utf8');
  const name = file.replace(DIST + '/', '');
  for (const problem of builtOriginProblems(html, ALLOWED)) problems.push(name + ': ' + problem);
  if (!hasBlogCsp(html)) problems.push(name + ': no Content-Security-Policy meta with the blog policy (ADR-0256)');
}

if (checked === 0) problems.push('no built blog page found under ' + DIST);
if (problems.length) {
  console.error('check-built-origins failed:\n  ' + problems.join('\n  '));
  process.exit(1);
}
console.log('check-built-origins: ' + checked + ' built blog pages load nothing from another origin');
