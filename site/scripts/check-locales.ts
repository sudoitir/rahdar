/**
 * Every language has every page, and every page can stand alone in a search result (ADR-0253).
 *
 *  - each English guide page and blog post has a Persian and a Chinese counterpart;
 *  - every guide page and post, in every language, has a title and a description of a length a search
 *    result shows whole (titles about 60 characters, descriptions 50 to 170);
 *  - a translated page links the translated guide and blog, not the English ones;
 *  - a translated heading keeps the English anchor (`{#id}`), so a link with a fragment works in every language;
 *  - no em dash, en dash or middle dot in a translated page's prose or in any post (the house style);
 *  - the MCP guide names every tool the server offers;
 *  - a post's date is a plain day, the same in every language, and it links to no post that comes out later (`schedule.ts`).
 */
import { readFile, readdir } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { readPosts } from './schedule-files.ts';
import { scheduleProblems, todayFrom } from './schedule.ts';

const SRC = resolve(dirname(fileURLToPath(import.meta.url)), '../src');
const LANGS = ['fa', 'zh'];
const SECTIONS = ['guide', 'blog'];
const problems: string[] = scheduleProblems(readPosts(SRC), todayFrom({}));

const frontmatter = (text: string) => /^---\n([\s\S]*?)\n---\n/.exec(text)?.[1] ?? '';
const field = (fm: string, key: string) =>
  (new RegExp(`^${key}:\\s*(.+)$`, 'm').exec(fm)?.[1] ?? '').trim().replace(/^(["'])(.*)\1$/, '$2');
/** Prose only: frontmatter, fenced code and inline code removed. */
function prose(text: string): string {
  let fenced = false;
  return text
    .replace(/^---\n[\s\S]*?\n---\n/, '')
    .split('\n')
    .filter((line) => {
      if (/^\s*(```|~~~)/.test(line)) {
        fenced = !fenced;
        return false;
      }
      return !fenced;
    })
    .join('\n')
    .replace(/`[^`]*`/g, '');
}
/** Prose without heading anchors: an English anchor may hold a dash the house style bans from prose. */
function words(text: string): string {
  return prose(text).replace(/\{#[^}]*\}/g, '');
}

async function pages(dir: string): Promise<string[]> {
  return existsSync(dir) ? (await readdir(dir)).filter((n) => n.endsWith('.md') && !n.endsWith('.data.ts')) : [];
}

for (const section of SECTIONS) {
  const english = await pages(join(SRC, section));
  for (const lang of ['', ...LANGS]) {
    const dir = join(SRC, lang, section);
    const here = await pages(dir);
    if (lang) for (const name of english) if (!here.includes(name)) problems.push(`${lang}/${section}/${name} is missing`);
    for (const name of here) {
      const rel = join(lang, section, name);
      const text = await readFile(join(dir, name), 'utf8');
      const fm = frontmatter(text);
      for (const line of fm.split('\n')) {
        const m = /^([A-Za-z]+):\s+(.*)$/.exec(line);
        if (m && /: /.test(m[2]) && !/^(["']).*\1$/.test(m[2].trim())) problems.push(`${rel}: frontmatter ${m[1]} has ": " unquoted`);
      }
      const title = field(fm, 'seoTitle') || field(fm, 'title');
      const description = field(fm, 'description');
      if (!title) problems.push(`${rel}: no title`);
      else if (title.length > 70) problems.push(`${rel}: title is ${title.length} characters, over 70 (aim for 60, what a result shows whole)`);
      if (!description) problems.push(`${rel}: no description`);
      // VitePress writes the description into its meta tag without escaping a double quote.
      else if (description.includes('"')) problems.push(`${rel}: description contains a double quote; use “ ” instead`);
      else if (description.length < 50 || description.length > 170)
        problems.push(`${rel}: description is ${description.length} characters, outside 50 to 170 (aim for 70 to 160)`);
      if (section === 'blog' && name !== 'index.md' && !field(fm, 'image')) problems.push(`${rel}: no image (the share preview)`);
      if (!lang) {
        if (section === 'blog' && /[\u2014\u2013\u00b7]/.test(words(text))) problems.push(`${rel}: em dash, en dash or middle dot`);
        continue;
      }
      const body = prose(text);
      for (const m of body.matchAll(/\]\((\/(?:guide|blog)\/[^)#\s]*)/g)) if (!/\.(?!md$)[a-z0-9]+$/i.test(m[1])) problems.push(`${rel}: links the English ${m[1]}`);
      if (/[\u2014\u2013\u00b7]/.test(words(text))) problems.push(`${rel}: em dash, en dash or middle dot`);
      const enPath = join(SRC, section, name);
      if (existsSync(enPath)) {
        const ids = (t: string) => [...prose(t).matchAll(/^#{1,6}\s.*?\{#([^}]+)\}\s*$/gm)].map((m) => m[1]);
        const headings = (t: string) => [...prose(t).matchAll(/^#{1,6}\s/gm)].length;
        if (ids(text).length !== headings(text)) problems.push(`${rel}: a heading has no {#id} anchor`);
        if (headings(text) !== headings(await readFile(enPath, 'utf8'))) problems.push(`${rel}: heading count differs from English`);
      }
    }
  }
}

const JAVA = resolve(SRC, '../../src/main/java');
const tools = new Set<string>();
for (const name of await readdir(JAVA, { recursive: true })) {
  if (!/Mcp[^/]*\.java$/.test(name)) continue;
  for (const m of (await readFile(join(JAVA, name), 'utf8')).matchAll(/@McpTool\(\s*name = "([a-z_]+)"/g)) tools.add(m[1]);
}
if (!tools.size) problems.push('no MCP tool found in the source: how they are declared has changed, and this check with it');
for (const lang of ['', ...LANGS]) {
  const guide = await readFile(join(SRC, lang, 'guide/mcp.md'), 'utf8');
  for (const tool of tools) if (!guide.includes(`\`${tool}\``)) problems.push(`${join(lang, 'guide/mcp.md')}: the tool ${tool} is not in the table`);
}

if (problems.length) {
  console.error('check-locales failed:\n  ' + problems.join('\n  '));
  process.exit(1);
}
console.log('check-locales: every guide page and post exists in en, fa and zh, with titles, descriptions and anchors');
