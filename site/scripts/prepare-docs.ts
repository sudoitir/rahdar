/**
 * Copy the repository's own Markdown into the VitePress source tree (ADR-0061 D3).
 *
 * `docs/` and `changelog/` are the single source. Nothing under `src/reference/`
 * or `src/public/img/` is committed — it is regenerated on every build, so a
 * decision recorded in an ADR cannot drift from the one the site publishes.
 *
 * `changelog/` holds the notes of every release up to 2026.09.60. Later releases
 * commit nothing to the repository (ADR-0129): their notes are the GitHub release
 * bodies, fetched here, and the release table is rebuilt from both.
 *
 * The only work beyond copying is rewriting the handful of links that point out
 * of the copied tree: `.claude/rules/*` has no page on the site, and the
 * changelog reaches the ADRs through a path that only exists in the repo.
 */
import { cp, mkdir, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { execFileSync } from 'node:child_process';
import { NAME, ORIGIN } from '../src/.vitepress/brand.ts';
import { chartIndex, type ChartRelease } from './chart-index.ts';
import { parseCatalogue, renderProblemPages } from './problem-pages.ts';
import { gitDate, newest, withLastUpdated } from './source-date.ts';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = resolve(HERE, '../..');
const SRC = resolve(HERE, '../src');
const REFERENCE = join(SRC, 'reference');
const BLOB = 'https://github.com/sudoitir/rahdar/blob/main';

/** Applied to every copied file, in order. */
const REWRITES: Array<[RegExp, string]> = [
  // `.claude/rules/*` is repository process, deliberately not published as pages.
  [/\]\((?:\.\.\/)+\.claude\//g, `](${BLOB}/.claude/`],
  // changelog → ADR, which sits one directory over once copied, not two.
  [/\]\(\.\.\/docs\/adr\//g, '](../adr/'],
  // The index of the decision records is README.md in the repository and index.md here.
  [/\]\(adr\/README\.md\)/g, '](adr/index.md)'],
  // The template's placeholder target is illustrative and resolves to nothing.
  [/\]\(xxxx-\*\.md\)/g, '](#)'],
];

/**
 * Changelog entries are commit bodies, and prose like "static <core> settings" is
 * parsed by VitePress as a Vue element that never closes, failing the build. Escape
 * a tag-like `<` outside fenced blocks and inline code; everything else is untouched. A bare URL that holds a
 * placeholder (`https://rahdar.dev/problems/<slug>`, at a line's start or after a space, so never a link target or an
 * attribute) becomes inline code first: escaped, it would be linked up to the `<` and point at a page that does not
 * exist.
 */
function escapeBareTags(text: string): string {
  let fenced = false;
  return text
    .split('\n')
    .map((line) => {
      if (/^\s*(```|~~~)/.test(line)) {
        fenced = !fenced;
        return line;
      }
      if (fenced) return line;
      return line
        .replace(/(^|\s)(https?:\/\/[^\s`<>]*<[A-Za-z][\w-]*>(?:[^\s`]*[^\s`.,;:!?)])?)/g, '$1`$2`')
        .split(/(`[^`]*`)/)
        .map((part) => (part.startsWith('`') ? part : part.replace(/<(?=[A-Za-z/!])/g, '&lt;')))
        .join('');
    })
    .join('\n');
}

/** Markdown reduced to one line of plain text, for a meta description. */
function plain(text: string): string {
  return text
    .replace(/`([^`]*)`/g, '$1')
    .replace(/!?\[([^\]]*)\]\([^)]*\)/g, '$1')
    .replace(/[*_]{1,2}([^*_]+)[*_]{1,2}/g, '$1')
    .replace(/<[^>]+>/g, '')
    // VitePress writes the description into its meta tag without escaping a double quote.
    .replace(/"([^"]*)"/g, '“$1”')
    .replace(/"/g, '”')
    .replace(/\s+/g, ' ')
    .trim();
}

/** At most `max` characters, cut at a word and closed with a full stop, so a snippet never ends mid-word. */
function clip(text: string, max = 155): string {
  if (text.length <= max) return text;
  const cut = text.slice(0, max - 1);
  return cut.slice(0, cut.lastIndexOf(' ')).replace(/[,;:.]$/, '') + '…';
}

/** The first paragraph of prose after `from` (or anywhere): not a heading, list, table, quote, fence or metadata bullet. */
function firstParagraph(text: string, from?: RegExp): string {
  const at = from ? text.search(from) : 0;
  const lines = text.slice(Math.max(at, 0)).split('\n');
  const para: string[] = [];
  let fenced = false;
  for (const line of from ? lines.slice(1) : lines) {
    if (/^\s*(```|~~~)/.test(line)) fenced = !fenced;
    if (fenced) continue;
    if (/^\s*$/.test(line)) {
      if (para.length) break;
      continue;
    }
    if (/^\s*([#|>]|- |\* |\d+\. |<!--)/.test(line)) {
      if (para.length) break;
      continue;
    }
    para.push(line);
  }
  return plain(para.join(' '));
}

/**
 * Every generated page gets its own title and description. Without them each one inherits the site's,
 * and search engines file hundreds of pages as duplicates of one another (ADR-0253).
 */
function frontmatter(title: string, description: string, body: string): string {
  if (body.startsWith('---\n')) return body;
  return `---\ntitle: ${JSON.stringify(title)}\ndescription: ${JSON.stringify(clip(description))}\n---\n\n${body}`;
}

/** A copied page described from its own H1 and opening paragraph (the Context, for a decision record). */
function describe(name: string, text: string): string {
  const h1 = plain(/^#\s+(.+)$/m.exec(text)?.[1] ?? name.replace(/\.md$/, ''));
  const lead = firstParagraph(text, /^## Context\s*$/m) || firstParagraph(text.replace(/^#\s+.+$/m, ''));
  return frontmatter(h1, lead || h1, text);
}

async function copyMarkdown(
  from: string,
  to: string,
  skip: (name: string) => boolean,
  transform: (text: string) => string = (text) => text,
) {
  await mkdir(to, { recursive: true });
  for (const name of await readdir(from)) {
    if (!name.endsWith('.md') || skip(name)) continue;
    const body = transform(
      REWRITES.reduce((text, [find, put]) => text.replace(find, put), await readFile(join(from, name), 'utf8')),
    );
    // README.md is the directory's index everywhere in this repo; VitePress wants index.md.
    await writeFile(join(to, name === 'README.md' ? 'index.md' : name), describe(name, body));
  }
}

const CALVER = /^(\d{4})\.(\d{2})\.(\d+)$/;
const RELEASES = 'https://api.github.com/repos/sudoitir/rahdar/releases?per_page=100';

type Release = ChartRelease & {
  tag_name: string;
  html_url: string;
  body: string | null;
  published_at: string | null;
  draft: boolean;
  prerelease: boolean;
};

/** Every published release, all pages. `GITHUB_TOKEN` raises the rate limit; CI sets it. */
async function fetchReleases(): Promise<Release[]> {
  const headers: Record<string, string> = { Accept: 'application/vnd.github+json' };
  if (process.env.GITHUB_TOKEN) headers.Authorization = `Bearer ${process.env.GITHUB_TOKEN}`;
  const out: Release[] = [];
  for (let url: string | null = RELEASES; url; ) {
    const res = await fetch(url, { headers });
    if (!res.ok) throw new Error(`GitHub releases: HTTP ${res.status}`);
    out.push(...((await res.json()) as Release[]));
    url = /<([^>]+)>;\s*rel="next"/.exec(res.headers.get('link') ?? '')?.[1] ?? null;
  }
  return out.filter((r) => !r.draft);
}

/** The number of releases the update check's list carries; an installation only needs the newest few. */
const FEED_LENGTH = 30;

/**
 * Write `src/public/releases.json`, the only list the console's update check reads (ADR-0257): the stable
 * releases, newest first, with whether each has a "### Breaking" heading in its notes. The console validates
 * `schema`; a change of shape raises it.
 */
async function writeReleaseFeed(releases: Release[]) {
  const parts = (tag: string) => tag.split('.').map(Number);
  const newestFirst = (a: Release, b: Release) => {
    const [x, y] = [parts(a.tag_name), parts(b.tag_name)];
    return y[0] - x[0] || y[1] - x[1] || y[2] - x[2];
  };
  const stable = releases.filter((r) => !r.draft && !r.prerelease && CALVER.test(r.tag_name)).sort(newestFirst);
  const charts = chartIndex(stable, 'rahdar', 'One console for Kafka, RabbitMQ, ActiveMQ Classic and Artemis clusters', ORIGIN.replace(/\/$/, ''));
  await mkdir(join(SRC, 'public/charts'), { recursive: true });
  await writeFile(join(SRC, 'public/charts/index.yaml'), `${JSON.stringify(charts, null, 2)}\n`);
  const feed = stable
    .slice(0, FEED_LENGTH)
    .map((r) => ({
      version: r.tag_name,
      publishedAt: r.published_at ?? '',
      url: r.html_url,
      breaking: /^###\s+breaking\b/im.test(r.body ?? ''),
    }));
  await mkdir(join(SRC, 'public'), { recursive: true });
  await writeFile(join(SRC, 'public/releases.json'), `${JSON.stringify({ schema: 1, releases: feed }, null, 2)}\n`);
  await writeBuiltReleases(feed);
}

/**
 * The same list for the upgrade guide's own build, so the page names a real version before its script asks GitHub.
 * Always written, empty when the releases could not be fetched, because the theme imports it.
 */
async function writeBuiltReleases(feed: unknown[]) {
  const out = join(SRC, '.vitepress/theme/releases.generated.json');
  await writeFile(out, `${JSON.stringify({ schema: 1, releases: feed }, null, 2)}\n`);
}

/**
 * Write a page for each release that has no committed file, then rebuild the release table.
 * CI fails rather than publish a changelog that silently stops at the committed files;
 * a local build without network keeps what is committed and says so.
 */
async function addPublishedReleases(dir: string) {
  const committed = new Set((await readdir(dir)).map((name) => name.replace(/\.md$/, '')));
  let releases: Release[] = [];
  try {
    releases = await fetchReleases();
    await writeReleaseFeed(releases);
  } catch (error) {
    if (process.env.CI) throw error;
    console.warn(`changelog: releases not fetched (${String(error)}); only committed notes are shown`);
    await writeBuiltReleases([]);
  }
  for (const r of releases) {
    if (!CALVER.test(r.tag_name) || committed.has(r.tag_name)) continue;
    const date = (r.published_at ?? '').slice(0, 10);
    await writeFile(join(dir, `${r.tag_name}.md`), `## ${r.tag_name} — ${date}\n\n${escapeBareTags(r.body ?? '')}\n`);
  }

  // A release page is titled by its version and described by its first entry, never by the site's tagline.
  for (const name of await readdir(dir)) {
    const version = name.replace(/\.md$/, '');
    if (!CALVER.test(version)) continue;
    const path = join(dir, name);
    const text = (await readFile(path, 'utf8')).replace(/^---\n[\s\S]*?\n---\n\n/, '');
    const date = /^##\s+\S+\s+—\s+(\d{4}-\d{2}-\d{2})\s*$/m.exec(text)?.[1] ?? '';
    const lead = firstParagraph(text.replace(/^##\s.*$/m, '').replace(/^#{3,}\s.*$/gm, '')) ||
      plain(/^\s*[-*]\s+(.+)$/m.exec(text)?.[1] ?? '');
    const title = `${NAME} ${version} release notes`;
    const intro = `What changed in ${NAME} ${version}${date ? `, released ${date}` : ''}.`;
    await writeFile(path, frontmatter(title, lead ? `${intro} ${lead}` : intro, text));
  }

  const rows: Array<[number[], string, string]> = [];
  for (const name of await readdir(dir)) {
    const version = name.replace(/\.md$/, '');
    const m = CALVER.exec(version);
    if (!m) continue;
    const date = /^##\s+\S+\s+—\s+(\d{4}-\d{2}-\d{2})\s*$/m.exec(await readFile(join(dir, name), 'utf8'))?.[1] ?? '';
    rows.push([m.slice(1).map(Number), version, date]);
  }
  rows.sort(([a], [b]) => b[0] - a[0] || b[1] - a[1] || b[2] - a[2]);
  const table = ['| Version | Date |', '| --- | --- |', ...rows.map(([, v, d]) => `| [${v}](${v}.md) | ${d} |`)];
  const index = join(dir, 'index.md');
  const text = await readFile(index, 'utf8');
  const listed = text.replace(
    /<!-- releases:start -->[\s\S]*<!-- releases:end -->/,
    `<!-- releases:start -->\n\n${table.join('\n')}\n\n<!-- releases:end -->`,
  );
  // The list changes with every release, which commits nothing here.
  const released = releases.map((r) => (r.published_at ? new Date(r.published_at) : undefined));
  await writeFile(index, withLastUpdated(listed, newest(gitDate(REPO, 'changelog/README.md'), ...released)));
}

await rm(REFERENCE, { recursive: true, force: true });
await rm(join(SRC, 'problems'), { recursive: true, force: true });
await rm(join(SRC, 'public/img'), { recursive: true, force: true });
await rm(join(SRC, 'public/brand'), { recursive: true, force: true });

// Only these top-level pages are for readers of the site; the other files in `docs/` are notes for the repository.
const PUBLISHED = new Set(['architecture.md', 'external-database.md', 'sizing.md']);
await copyMarkdown(join(REPO, 'docs'), REFERENCE, (name) => !PUBLISHED.has(name));
for (const name of PUBLISHED) {
  const page = join(REFERENCE, name);
  await writeFile(page, withLastUpdated(await readFile(page, 'utf8'), gitDate(REPO, `docs/${name}`)));
}
// `000-template.md` is a form to fill in, not a decision anyone needs to read.
await copyMarkdown(join(REPO, 'docs/adr'), join(REFERENCE, 'adr'), (name) => name === '000-template.md');
await copyMarkdown(join(REPO, 'changelog'), join(REFERENCE, 'changelog'), () => false, escapeBareTags);

await addPublishedReleases(join(REFERENCE, 'changelog'));

await cp(join(REPO, 'docs/img'), join(SRC, 'public/img'), { recursive: true });
// The product's mark has one home, the app's own public folder; the site and the README use it.
await cp(join(REPO, 'web/public/favicon.svg'), join(SRC, 'public/favicon.svg'));

// The skill an agent is told to read is the plugin's own file, at an address that keeps answering.
await mkdir(join(SRC, 'public/deploy'), { recursive: true });
await cp(join(REPO, 'agent-plugins/rahdar/skills/deploy-rahdar/SKILL.md'), join(SRC, 'public/deploy/SKILL.md'));

// The lockups are never retyped: the home's header takes them from the brand folder (ADR-0246).
for (const name of ['rahdar-horizontal-light.svg', 'rahdar-horizontal-dark.svg']) {
  await cp(join(REPO, 'brand', name), join(SRC, 'public/brand', name));
}

// The API's problem types, one page at each type URI (ADR-0260). The catalogue is written by the backend's tests.
const catalogue = parseCatalogue(await readFile(join(REPO, 'docs/problems.json'), 'utf8'));
await mkdir(join(SRC, 'problems'), { recursive: true });
for (const [name, text] of Object.entries(renderProblemPages(catalogue, ORIGIN))) {
  const dated = name === 'index.md' ? withLastUpdated(text, gitDate(REPO, 'docs/problems.json')) : text;
  await writeFile(join(SRC, 'problems', name), dated);
}

// Which commit this build is, so the smoke check after a deploy knows the new site is the one answering.
const sha = process.env.GITHUB_SHA ?? execFileSync('git', ['rev-parse', 'HEAD'], { cwd: REPO }).toString().trim();
await writeFile(join(SRC, 'public/build.json'), `${JSON.stringify({ sha, builtAt: new Date().toISOString() })}\n`);

console.log('prepared src/reference, src/public/img and src/public/brand from docs/, brand/ and changelog/');
