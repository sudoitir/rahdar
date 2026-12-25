/**
 * Checks the home page's own contract before it is built (ADR-0246).
 *
 * The home is Vue components, so nothing else looks at what its copy links to or quotes:
 *  - every internal link in `content.ts` resolves to a page under `src/` (a renamed guide must not ship a 404);
 *  - the quickstart it shows is the README's, line for line;
 *  - no origin outside the allowlist is named in the home's sources or in a blog post (ADR-0217, ADR-0247: no third-party origin);
 *    a post may link out to cite a source, and a URL in code is an example (ADR-0255);
 *  - no em dash, en dash or middle dot in copy (the house style).
 */
import { access, readFile, readdir } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { foreignOrigins, originProblems } from './post-origins.ts';

const HERE = dirname(fileURLToPath(import.meta.url));
const SITE = resolve(HERE, '..');
const SRC = join(SITE, 'src');
const HOME = join(SRC, '.vitepress/theme/home');
// Anchored at the start, so an allowed name in another URL's path or query (https://evil.example/?rahdar.dev) is not allowed.
const ALLOWED = [
  /^(https?:)?\/\/rahdar\.dev(\/|$)/,
  /^(https?:)?\/\/github\.com\/sudoitir\//,
  /^(https?:)?\/\/raw\.githubusercontent\.com\/sudoitir\//,
  /^(https?:)?\/\/localhost:8080(\/|$)/,
];

const content = await import(join(HOME, 'content.ts'));
const { AGENT, QUICKSTART, TRY } = await import(join(HOME, 'quickstart.ts'));

const problems: string[] = [];

function strings(value: unknown, out: string[] = []): string[] {
  if (typeof value === 'string') out.push(value);
  else if (Array.isArray(value)) value.forEach((v) => strings(v, out));
  else if (value && typeof value === 'object') Object.values(value).forEach((v) => strings(v, out));
  return out;
}

async function exists(path: string): Promise<boolean> {
  try {
    await access(path);
    return true;
  } catch {
    return false;
  }
}

// 1. internal links
const links = new Set(strings(content).filter((s) => /^\/[a-z]/.test(s) && !s.startsWith('/img/')));
for (const link of links) {
  const path = link.split('#')[0].replace(/\/$/, '');
  const candidates = [join(SRC, path + '.md'), join(SRC, path, 'index.md')];
  const found = await Promise.all(candidates.map(exists));
  if (!found.some(Boolean)) problems.push('link does not resolve to a page: ' + link);
}

// 2. quickstart verbatim
const readme = (await readFile(resolve(SITE, '..', 'README.md'), 'utf8')).split('\n');
if (!readme.includes(TRY)) problems.push('the command that tries it is not in README.md: ' + TRY);
if (!(await exists(join(SRC, 'public/try.yaml')))) problems.push('the sample that command downloads is missing: public/try.yaml');
if (!readme.includes(AGENT)) problems.push('the line for a coding agent is not in README.md: ' + AGENT);
if (!(await exists(resolve(SITE, '..', 'agent-plugins/rahdar/skills/deploy-rahdar/SKILL.md')))) problems.push('the skill that line names is missing');
const at = readme.indexOf(QUICKSTART[0]);
if (at < 0) problems.push('quickstart: first line not found in README.md');
else
  QUICKSTART.forEach((line: string, i: number) => {
    if (readme[at + i] !== line) problems.push('quickstart line ' + (i + 1) + ' differs from README.md: ' + line);
  });

// 3 and 4. sources
async function walk(dir: string): Promise<string[]> {
  const out: string[] = [];
  for (const e of await readdir(dir, { withFileTypes: true })) {
    const p = join(dir, e.name);
    if (e.isDirectory()) out.push(...(await walk(p)));
    else if (/\.(vue|ts|css)$/.test(e.name)) out.push(p);
  }
  return out;
}
for (const file of [...(await walk(HOME)), ...(await walk(join(SRC, '.vitepress/theme/styles')))]) {
  const text = await readFile(file, 'utf8');
  for (const m of text.matchAll(/https?:\/\/[^"'\s)`]+/g)) {
    if (!ALLOWED.some((a) => a.test(m[0]))) problems.push(file.replace(SITE + '/', '') + ': origin not allowed: ' + m[0]);
  }
}
// The blog's posts are Markdown: a post cannot add a CDN image, a script or an embed (ADR-0247). It may link out to
// cite a source, and a URL in code is an example (ADR-0255); `post-origins.ts` decides, and its tests show how.
async function walkMarkdown(dir: string): Promise<string[]> {
  const out: string[] = [];
  for (const e of await readdir(dir, { withFileTypes: true })) {
    const p = join(dir, e.name);
    if (e.isDirectory()) out.push(...(await walkMarkdown(p)));
    else if (e.name.endsWith('.md')) out.push(p);
  }
  return out;
}
const blogs = ['blog', 'fa/blog', 'zh/blog'].map((dir) => join(SRC, dir));
for (const file of (await Promise.all(blogs.map((dir) => walkMarkdown(dir).catch(() => [])))).flat()) {
  // The blog's index page is the site's own: it may use a `<script setup>`, but loads nothing foreign either.
  const text = await readFile(file, 'utf8');
  const isIndex = blogs.some((dir) => file === join(dir, 'index.md'));
  const found = isIndex ? foreignOrigins(text, ALLOWED).map((u) => 'origin not allowed: ' + u) : originProblems(text, ALLOWED);
  for (const problem of found) {
    problems.push(file.replace(SITE + '/', '') + ': ' + problem);
  }
}
for (const file of await walk(HOME)) {
  if (file.endsWith('.css')) continue;
  const text = await readFile(file, 'utf8');
  if (/[—–·]/.test(text)) problems.push(file.replace(SITE + '/', '') + ': contains an em dash, en dash or middle dot');
}

if (problems.length) {
  console.error('check-home failed:\n  ' + problems.join('\n  '));
  process.exit(1);
}
console.log('check-home: ' + links.size + ' links resolve, quickstart matches README.md, no foreign origin in the home or the blog, no banned dash');
