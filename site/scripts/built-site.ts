/**
 * What the built site must satisfy before it is published (ADR-0259). Pure: it reads a description of `dist/`
 * (its file names and a way to read one), so a rule is tested with a few strings.
 *
 * VitePress fails a build on a dead link in Markdown. It does not look at what the theme and the head add: the
 * canonical, hreflang and Open Graph addresses, the feeds, the sitemap, the preloaded chunks. A reference that does
 * not resolve ships as a 404, so every one is resolved here the way GitHub Pages resolves it.
 */
export interface Dist {
  /** Every file under dist, relative, with forward slashes: `fa/blog/x.html`. */
  files: Set<string>;
  read(path: string): string;
}

export interface Options {
  /** `https://rahdar.dev/`, with the trailing slash. */
  origin: string;
  /** Every type slug in `docs/problems.json`: each must have a page. */
  problemSlugs: string[];
  /** The posts that are not out on this build's day, as source paths: `fa/blog/x.md` (`schedule.ts`). */
  scheduled?: string[];
  /** A build with no network has no release list; CI must. */
  requireReleases: boolean;
  /** A page that is not committed yet has no date; CI builds only committed pages. */
  requireLastmod: boolean;
  /** Old address to new address: `page-moves.ts`. */
  moves: Readonly<Record<string, string>>;
  /** Every decision record main has ever held, without `.md`: `published-records.ts`. */
  publishedRecords: string[];
}

import { ENGLISH_ONLY } from '../src/.vitepress/theme/englishOnly.ts';
import { NO_COPY } from './agent-markdown.ts';
import { moveFile } from './page-moves.ts';

type Locale = 'en' | 'fa' | 'zh';
const LANG: Record<Locale, string> = { en: 'en', fa: 'fa', zh: 'zh-Hans' };

export const localeOfPath = (path: string): Locale => (path.startsWith('fa/') ? 'fa' : path.startsWith('zh/') ? 'zh' : 'en');

/** The address a page file answers at, with clean URLs: `guide/kafka.html` is `/guide/kafka`, `guide/index.html` is `/guide/`. */
export function pageUrl(file: string): string {
  if (file === 'index.html') return '/';
  return '/' + file.replace(/(^|\/)index\.html$/, '$1').replace(/\.html$/, '');
}

const decode = (s: string): string =>
  s.replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'");

/** Attributes of one start tag. */
function attrs(tag: string): Record<string, string> {
  const out: Record<string, string> = {};
  for (const m of tag.matchAll(/([a-zA-Z:-]+)(?:=(?:"([^"]*)"|'([^']*)'|([^\s>]+)))?/g)) {
    out[m[1].toLowerCase()] = decode(m[2] ?? m[3] ?? m[4] ?? '');
  }
  return out;
}

function tags(html: string, name: string): Record<string, string>[] {
  return [...html.matchAll(new RegExp(`<${name}\\b[^>]*>`, 'gi'))].map((m) => attrs(m[0].slice(name.length + 1)));
}

/**
 * The pathname a reference names inside this site, or null when it leaves it (another origin, mailto:, data:,
 * a fragment only). Relative references resolve against the page.
 */
export function internalPath(ref: string, from: string, origin: string): string | null {
  const value = ref.trim();
  if (value === '' || value.startsWith('#') || /^(?:mailto|tel|data|javascript|blob):/i.test(value)) return null;
  let url: URL;
  try {
    url = new URL(value, new URL(from, origin));
  } catch {
    return null;
  }
  return url.origin === new URL(origin).origin ? decodeURIComponent(url.pathname) : null;
}

/** Whether a pathname answers 200 on GitHub Pages: the file, `x.html` for `/x`, or `x/index.html` for `/x` or `/x/`. */
export function resolves(pathname: string, files: Set<string>): boolean {
  const path = pathname.replace(/^\//, '');
  if (path === '' || path.endsWith('/')) return files.has(path + 'index.html');
  return files.has(path) || files.has(path + '.html') || files.has(path + '/index.html');
}

/** A page under /fa/ or /zh/ for an English-only address can only be a redirect stub (ADR-0276). */
export const isStub = (file: string): boolean => /^(?:fa|zh)\//.test(file) && ENGLISH_ONLY.test(file.replace(/^(?:fa|zh)\//, ''));

const isPage = (file: string): boolean => file.endsWith('.html') && file !== '404.html';

/** The pages, as file name to HTML. */
function pages(dist: Dist): Map<string, string> {
  return new Map([...dist.files].filter(isPage).sort().map((f) => [f, dist.read(f)]));
}

const robotsOf = (html: string): string =>
  tags(html, 'meta').find((m) => m.name === 'robots')?.content ?? '';
const titleOf = (html: string): string => decode(/<title>([^<]*)<\/title>/.exec(html)?.[1] ?? '').trim();
const descriptionOf = (html: string): string => tags(html, 'meta').find((m) => m.name === 'description')?.content ?? '';

/** Every reference in a page that has to resolve, as [what, value]. */
function references(html: string): Array<[string, string]> {
  const out: Array<[string, string]> = [];
  for (const a of tags(html, 'a')) if (a.href) out.push(['a href', a.href]);
  for (const l of tags(html, 'link')) if (l.href) out.push([`link ${l.rel ?? ''}`.trim(), l.href]);
  for (const name of ['img', 'script', 'source', 'iframe']) {
    for (const t of tags(html, name)) {
      if (t.src) out.push([`${name} src`, t.src]);
    }
  }
  for (const m of tags(html, 'meta')) {
    const key = m.property ?? m.name ?? '';
    if (/^(?:og:(?:url|image)|twitter:image)$/.test(key) && m.content) out.push([key, m.content]);
  }
  return out;
}

function jsonLd(html: string): string[] {
  return [...html.matchAll(/<script\b[^>]*type="application\/ld\+json"[^>]*>([\s\S]*?)<\/script>/gi)].map((m) => m[1]);
}

const sitemapLocs = (xml: string): string[] => [...xml.matchAll(/<loc>([^<]+)<\/loc>/g)].map((m) => decode(m[1]));

/** Every problem, as `file: rule: detail`. Empty when the site may ship. */
export function checkBuiltSite(dist: Dist, options: Options): string[] {
  const problems: string[] = [];
  const bad = (where: string, rule: string, detail: string) => problems.push(`${where}: ${rule}: ${detail}`);
  const { origin } = options;
  const abs = (pathname: string) => origin + pathname.replace(/^\//, '');
  const everything = pages(dist);
  const moved = new Map(Object.entries(options.moves).map(([from, to]) => [moveFile(from), to]));
  const all = new Map([...everything].filter(([file]) => !isStub(file) && !moved.has(file)));

  // 1. Every reference resolves.
  const seenRef = new Set<string>();
  for (const [file, html] of everything) {
    for (const [what, value] of references(html)) {
      const path = internalPath(value, pageUrl(file), origin);
      if (path === null || resolves(path, dist.files)) continue;
      const key = `${file}|${what}|${path}`;
      if (!seenRef.has(key)) {
        seenRef.add(key);
        bad(file, 'reference does not resolve', `${what} ${value}`);
      }
    }
  }

  // 2. The head of every page.
  const titles = new Map<string, string[]>();
  const descriptions = new Map<string, string[]>();
  const indexable = new Set<string>();
  const noindex = new Set<string>();
  for (const [file, html] of all) {
    const locale = localeOfPath(file);
    const url = pageUrl(file);
    const robots = robotsOf(html);
    (robots.includes('noindex') ? noindex : indexable).add(file);

    const canonicals = tags(html, 'link').filter((l) => l.rel === 'canonical');
    if (canonicals.length !== 1) bad(file, 'canonical', `expected one, found ${canonicals.length}`);
    else if (canonicals[0].href !== abs(url)) bad(file, 'canonical', `${canonicals[0].href} is not ${abs(url)}`);

    const htmlTag = /<html\b[^>]*>/i.exec(html)?.[0] ?? '';
    const root = attrs(htmlTag.slice(5));
    if (root.lang !== LANG[locale]) bad(file, 'html lang', `${root.lang ?? 'missing'} is not ${LANG[locale]}`);
    if (locale === 'fa' && root.dir !== 'rtl') bad(file, 'html dir', 'a Persian page is dir="rtl"');

    const title = titleOf(html);
    const description = descriptionOf(html);
    if (!title) bad(file, 'title', 'empty');
    if (!description) bad(file, 'description', 'empty');
    titles.set(`${locale}|${title}`, [...(titles.get(`${locale}|${title}`) ?? []), file]);
    descriptions.set(`${locale}|${description}`, [...(descriptions.get(`${locale}|${description}`) ?? []), file]);

    for (const block of jsonLd(html)) {
      try {
        const value = JSON.parse(block);
        if (!value['@context'] || !value['@type']) bad(file, 'JSON-LD', 'needs @context and @type');
      } catch {
        bad(file, 'JSON-LD', 'does not parse');
      }
    }
  }
  for (const [key, files] of [...titles, ...descriptions]) {
    const [, text] = key.split(/\|(.*)/s);
    if (text && files.length > 1) bad(files[0], 'duplicate title or description', `${files.length} pages share "${text.slice(0, 60)}"`);
  }
  for (const file of indexable) {
    const html = all.get(file)!;
    const locale = localeOfPath(file);
    const h1 = (html.match(/<h1[\s>]/g) ?? []).length;
    if (h1 !== 1) bad(file, 'h1', `expected one, found ${h1}`);
    // Length limits are for Latin script; a Chinese title is short and still full.
    if (locale !== 'zh') {
      const t = titleOf(html).length;
      const d = descriptionOf(html).length;
      if (t < 15 || t > 65) bad(file, 'title length', `${t} characters, a result shows 15 to 65`);
      if (d < 50 || d > 170) bad(file, 'description length', `${d} characters, a result shows 50 to 170`);
    }
  }

  // 3. The sitemap offers exactly the pages that ask to be indexed.
  const sitemap = dist.files.has('sitemap.xml') ? new Set(sitemapLocs(dist.read('sitemap.xml'))) : null;
  if (!sitemap) bad('sitemap.xml', 'missing', 'the build wrote no sitemap');
  else {
    for (const file of indexable) if (!sitemap.has(abs(pageUrl(file)))) bad(file, 'sitemap', 'an indexable page is not in sitemap.xml');
    for (const file of noindex) if (sitemap.has(abs(pageUrl(file)))) bad(file, 'sitemap', 'a noindex page is in sitemap.xml');
    for (const loc of sitemap) {
      const path = internalPath(loc, '/', origin);
      if (path === null || !resolves(path, dist.files)) bad('sitemap.xml', 'reference does not resolve', loc);
    }
    if (options.requireLastmod) {
      for (const [, url] of dist.read('sitemap.xml').matchAll(/<url>([\s\S]*?)<\/url>/g)) {
        if (!/<lastmod>[^<]+<\/lastmod>/.test(url)) bad('sitemap.xml', 'lastmod', `${sitemapLocs(url)[0]} has no date (a generated page takes its source's, see source-date.ts)`);
      }
    }
    for (const m of dist.read('sitemap.xml').matchAll(/xhtml:link\b[^>]*href="([^"]+)"/g)) {
      const path = internalPath(decode(m[1]), '/', origin);
      if (path === null || !resolves(path, dist.files)) bad('sitemap.xml', 'reference does not resolve', m[1]);
    }
  }
  if (dist.files.has('robots.txt')) {
    for (const m of dist.read('robots.txt').matchAll(/^Sitemap:\s*(\S+)/gim)) {
      const path = internalPath(m[1], '/', origin);
      if (path === null || !resolves(path, dist.files)) bad('robots.txt', 'reference does not resolve', m[1]);
    }
  }

  // 4. A page that has translations says so: every version names all of them, so dropping hreflang everywhere fails.
  for (const file of indexable) {
    const base = file.replace(/^(?:fa|zh)\//, '');
    const versions = ['', 'fa/', 'zh/'].filter((prefix) => dist.files.has(prefix + base) && !isStub(prefix + base));
    if (versions.length < 2) continue;
    const named = tags(all.get(file)!, 'link').filter((l) => l.rel === 'alternate' && l.hreflang && l.hreflang !== 'x-default').length;
    if (named !== versions.length) bad(file, 'hreflang', `${versions.length} versions exist and ${named} are named`);
  }

  // Translations name each other, and each names the others back.
  const alternates = new Map<string, Map<string, string>>();
  for (const [file, html] of all) {
    const map = new Map<string, string>();
    for (const l of tags(html, 'link')) if (l.rel === 'alternate' && l.hreflang) map.set(l.hreflang, l.href);
    if (map.size) alternates.set(abs(pageUrl(file)), map);
  }
  for (const file of all.keys()) {
    const self = abs(pageUrl(file));
    const map = alternates.get(self);
    if (!map) continue;
    if (map.get(LANG[localeOfPath(file)]) !== self) bad(file, 'hreflang', 'a page lists its own language at its own address');
    if (map.has('en') && !map.has('x-default')) bad(file, 'hreflang', 'x-default is missing');
    for (const [lang, href] of map) {
      if (lang === 'x-default') continue;
      const back = alternates.get(href);
      if (!back) bad(file, 'hreflang', `${lang} ${href} is not a page that names its translations`);
      else if (back.get(LANG[localeOfPath(file)]) !== self) bad(file, 'hreflang', `${href} does not link back`);
    }
  }

  // The sitemap never offers a stub, and every stub sends a reader on at once and says where.
  const checkStub = (file: string, html: string, target: string) => {
    if (sitemap?.has(abs(pageUrl(file)))) bad(file, 'sitemap', 'a redirect stub is in sitemap.xml');
    const canonicals = tags(html, 'link').filter((l) => l.rel === 'canonical').map((l) => l.href);
    if (canonicals.length !== 1 || canonicals[0] !== abs(target)) bad(file, 'stub', `the canonical must be ${abs(target)}`);
    const refresh = tags(html, 'meta').find((m) => m['http-equiv']?.toLowerCase() === 'refresh')?.content;
    if (refresh?.replace(/^\s*0\s*;\s*url=/i, '') !== target) bad(file, 'stub', `the refresh must go to ${target}`);
    if (!tags(html, 'a').some((a) => a.href === target)) bad(file, 'stub', `a plain link to ${target} is missing`);
    if (!resolves(target, dist.files)) bad(file, 'stub', `the page ${target} does not exist`);
  };
  for (const [file, html] of everything) {
    if (!isStub(file)) continue;
    checkStub(file, html, pageUrl(file.replace(/^(?:fa|zh)\//, '')));
    if (!robotsOf(html).includes('noindex')) bad(file, 'stub', 'a redirect stub is noindex');
  }
  // A page that moved keeps its place in search only while its old address does not say noindex (ADR-0309).
  for (const [file, target] of moved) {
    const html = everything.get(file);
    if (html === undefined) {
      bad(file, 'move', `the old address of ${target} has no redirect`);
      continue;
    }
    checkStub(file, html, target);
    if (robotsOf(html).includes('noindex')) bad(file, 'move', 'the redirect of a moved page must not be noindex');
    if (moved.has(moveFile(target))) bad(file, 'move', `${target} has moved too: name its last address`);
  }
  // A decision record that was published keeps answering at its address, as itself or as a redirect.
  for (const name of options.publishedRecords) {
    const file = `reference/adr/${name}.html`;
    if (!dist.files.has(file)) bad(file, 'published address', 'the record was published here and is gone: add its new address to scripts/page-moves.ts');
  }
  for (const file of all.keys()) {
    if (!ENGLISH_ONLY.test(file)) continue;
    for (const prefix of ['fa/', 'zh/']) if (!dist.files.has(prefix + file)) bad(prefix + file, 'stub', 'an English-only page needs a redirect stub in every other language');
  }

  // Every indexable page has a Markdown copy for agents, named in its head; no other page has one (ADR-0276).
  for (const [file, html] of all) {
    const copy = file.replace(/\.html$/, '.md');
    const wanted = indexable.has(file) && !NO_COPY.test(file);
    const links = tags(html, 'link').filter((l) => l.rel === 'alternate' && l.type === 'text/markdown');
    if (!wanted) {
      if (dist.files.has(copy)) bad(copy, 'markdown copy', 'a page that is not indexed, or has no prose, has a copy');
      if (links.length) bad(file, 'markdown copy', 'only a page with a copy names one');
      continue;
    }
    if (links.length !== 1 || links[0].href !== origin + copy) bad(file, 'markdown copy', `the head must name ${origin + copy} once`);
    if (!dist.files.has(copy)) {
      bad(copy, 'markdown copy', 'missing');
      continue;
    }
    const text = dist.read(copy);
    if (!text.startsWith('# ')) bad(copy, 'markdown copy', 'must start with the title as a heading');
    if (!text.includes(`\nSource: ${abs(pageUrl(file))}\n`)) bad(copy, 'markdown copy', 'must name its source page');
    if (/\]\(\/(?!\/)/.test(text)) bad(copy, 'markdown copy', 'a root-relative link is no use outside the site');
  }
  for (const file of dist.files) {
    // The skill that installs Rahdar is for agents, and has no page of its own.
    if (file === 'deploy/SKILL.md') continue;
    if (file.endsWith('.md') && !all.has(file.replace(/\.md$/, '.html'))) bad(file, 'markdown copy', 'has no page');
  }
  for (const prefix of ['', 'fa/', 'zh/']) {
    const index = `${prefix}llms.txt`;
    if (!dist.files.has(index)) {
      bad(index, 'missing', 'every language has an llms.txt');
      continue;
    }
    const text = dist.read(index);
    if (!/^# .+\n\n> .+/.test(text)) bad(index, 'llms.txt', 'must start with a title and a summary quote');
    if (!/^- \[[^\]]+\]\(https?:[^)]+\)/m.test(text)) bad(index, 'llms.txt', 'lists no page');
    for (const m of text.matchAll(/\]\((https?:[^)\s]+)\)/g)) {
      const path = internalPath(m[1], '/', origin);
      if (path !== null && !resolves(path, dist.files)) bad(index, 'reference does not resolve', m[1]);
    }
  }
  if (!dist.files.has('llms-full.txt')) bad('llms-full.txt', 'missing', 'the English guide and blog in one file');

  // 5. The 404 page is not indexed, and the data files are what their readers expect.
  if (!dist.files.has('404.html')) bad('404.html', 'missing', 'the site has no not-found page');
  else if (!robotsOf(dist.read('404.html')).includes('noindex')) bad('404.html', 'robots', 'the not-found page must be noindex');
  checkJson(dist, 'releases.json', options.requireReleases, bad, (v) => v.schema === 1 && Array.isArray(v.releases), 'schema 1 with a releases array');
  checkJson(dist, 'build.json', true, bad, (v) => typeof v.sha === 'string' && v.sha.length >= 7, 'a sha');
  if (!dist.files.has('deploy/SKILL.md')) bad('deploy/SKILL.md', 'missing', 'the home page and the README tell agents to read it');
  for (const feed of ['blog/feed.xml', 'fa/blog/feed.xml', 'zh/blog/feed.xml']) {
    if (!dist.files.has(feed)) bad(feed, 'missing', 'every language has a feed');
    else {
      const xml = dist.read(feed);
      if (!/<feed\b[^>]*Atom/.test(xml) || !/<entry>/.test(xml)) bad(feed, 'feed', 'not an Atom feed with an entry');
      for (const m of xml.matchAll(/<link href="([^"]+)"/g)) {
        const path = internalPath(decode(m[1]), '/', origin);
        if (path !== null && !resolves(path, dist.files)) bad(feed, 'reference does not resolve', m[1]);
      }
    }
  }
  for (const slug of options.problemSlugs) {
    if (!dist.files.has(`problems/${slug}.html`)) bad(`problems/${slug}.html`, 'missing', 'a problem type has no page at its type URI');
  }
  problems.push(...scheduledProblems(dist, options.scheduled ?? []));
  return problems;
}

/**
 * A post that is not out has no file of its own, and nothing the site publishes names it. The reference tree is left
 * out: a release note may say anything, and a link there that does not resolve already fails.
 */
export function scheduledProblems(dist: Dist, scheduled: string[]): string[] {
  if (scheduled.length === 0) return [];
  const slugs = [...new Set(scheduled.map((path) => path.replace(/^.*\//, '').replace(/\.md$/, '')))];
  // An address is `/blog/x`, a page's chunk and its hashmap entry are `blog_x.md`.
  const named = slugs.map((slug) => ({ slug, pattern: new RegExp(`blog[/_]${slug}(?![\\w-])`) }));
  const problems: string[] = [];
  for (const file of dist.files) {
    if (!/\.(?:html|js|json|md|txt|xml)$/.test(file) || /(?:^|\/)reference[/_]/.test(file)) continue;
    const text = dist.read(file);
    for (const { slug, pattern } of named) {
      if (pattern.test(file) || pattern.test(text)) problems.push(`${file}: scheduled post: ${slug} is not out yet`);
    }
  }
  return problems;
}

function checkJson(
  dist: Dist,
  path: string,
  required: boolean,
  bad: (where: string, rule: string, detail: string) => void,
  ok: (value: any) => boolean,
  expects: string,
): void {
  if (!dist.files.has(path)) {
    if (required) bad(path, 'missing', 'the build wrote none');
    return;
  }
  try {
    if (!ok(JSON.parse(dist.read(path)))) bad(path, 'shape', `expected ${expects}`);
  } catch {
    bad(path, 'shape', 'does not parse');
  }
}
