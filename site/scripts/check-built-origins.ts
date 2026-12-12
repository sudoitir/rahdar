/**
 * The built blog loads nothing from another origin (ADR-0247 decision 4, ADR-0255).
 *
 * `check-home.ts` reads a post's Markdown before the build; this reads what VitePress actually rendered, so a way
 * of writing HTML that the Markdown check does not foresee still cannot ship. In every built blog page, each
 * `src`, `srcset`, `data` and `poster` of an element, and each `href` of a `<link>`, must be relative or on
 * rahdar.dev. An `<a href>` is navigation and is not checked.
 */
import { readFile, readdir } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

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

const foreign = (url: string) => /^(https?:)?\/\//i.test(url.trim()) && !ALLOWED.test(url.trim());

let checked = 0;
for (const file of (await Promise.all(['blog', 'fa/blog', 'zh/blog'].map((d) => pages(join(DIST, d))))).flat()) {
  checked++;
  const html = await readFile(file, 'utf8');
  for (const tag of html.matchAll(/<([a-z][a-z0-9-]*)\b[^>]*>/gi)) {
    const name = tag[1].toLowerCase();
    for (const attr of tag[0].matchAll(/\s(src|srcset|data|poster|href)\s*=\s*("([^"]*)"|'([^']*)'|([^\s>]+))/gi)) {
      const key = attr[1].toLowerCase();
      if (key === 'href' && name !== 'link') continue;
      const value = attr[3] ?? attr[4] ?? attr[5] ?? '';
      const urls = key === 'srcset' ? value.split(',').map((c) => c.trim().split(/\s+/)[0]) : [value];
      for (const url of urls.filter(foreign)) problems.push(file.replace(DIST + '/', '') + ': <' + name + ' ' + key + '> loads ' + url);
    }
  }
}

if (checked === 0) problems.push('no built blog page found under ' + DIST);
if (problems.length) {
  console.error('check-built-origins failed:\n  ' + problems.join('\n  '));
  process.exit(1);
}
console.log('check-built-origins: ' + checked + ' built blog pages load nothing from another origin');
