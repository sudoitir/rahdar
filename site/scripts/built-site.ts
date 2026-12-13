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
  /** A build with no network has no release list; CI must. */
  requireReleases: boolean;
}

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
  const all = pages(dist);

  // 1. Every reference resolves.
  const seenRef = new Set<string>();
  for (const [file, html] of all) {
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
    const versions = ['', 'fa/', 'zh/'].filter((prefix) => dist.files.has(prefix + base));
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

  // 5. The 404 page is not indexed, and the data files are what their readers expect.
  if (!dist.files.has('404.html')) bad('404.html', 'missing', 'the site has no not-found page');
  else if (!robotsOf(dist.read('404.html')).includes('noindex')) bad('404.html', 'robots', 'the not-found page must be noindex');
  checkJson(dist, 'releases.json', options.requireReleases, bad, (v) => v.schema === 1 && Array.isArray(v.releases), 'schema 1 with a releases array');
  checkJson(dist, 'build.json', true, bad, (v) => typeof v.sha === 'string' && v.sha.length >= 7, 'a sha');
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
