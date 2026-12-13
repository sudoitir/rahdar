import assert from 'node:assert/strict';
import { test } from 'node:test';
import { checkBuiltSite, internalPath, pageUrl, resolves, type Dist } from './built-site.ts';

const ORIGIN = 'https://rahdar.dev/';

function page(opts: {
  url: string;
  lang?: string;
  dir?: string;
  title?: string;
  description?: string;
  robots?: string;
  canonical?: string | null;
  extraHead?: string;
  body?: string;
  h1?: number;
  alternates?: Record<string, string>;
}): string {
  const title = opts.title ?? 'A page title long enough to read in results';
  const description = opts.description ?? 'A description that is long enough to be shown whole in a search result, no more.';
  const alternates = Object.entries(opts.alternates ?? {})
    .map(([l, h]) => `<link rel="alternate" hreflang="${l}" href="${h}">`)
    .join('');
  return `<!DOCTYPE html><html lang="${opts.lang ?? 'en'}"${opts.dir ? ` dir="${opts.dir}"` : ''}><head>
<title>${title}</title><meta name="description" content="${description}">
<meta name="robots" content="${opts.robots ?? 'max-image-preview:large'}">
${opts.canonical === null ? '' : `<link rel="canonical" href="${opts.canonical ?? ORIGIN + opts.url.replace(/^\//, '')}">`}
${alternates}${opts.extraHead ?? ''}</head><body>${'<h1>Title</h1>'.repeat(opts.h1 ?? 1)}${opts.body ?? ''}</body></html>`;
}

const atom = '<feed xmlns="http://www.w3.org/2005/Atom"><entry><title>x</title></entry></feed>';

/** A small site that satisfies every rule; each test breaks one thing. */
function site(overrides: Record<string, string | null> = {}): Dist {
  const home = ORIGIN;
  const faHome = ORIGIN + 'fa/';
  const files: Record<string, string> = {
    'index.html': page({
      url: '/',
      body: '<a href="/guide/kafka">k</a><a href="https://example.com/x">x</a><a href="#top">t</a>',
      alternates: { en: home, fa: faHome, 'x-default': home },
    }),
    'fa/index.html': page({
      url: '/fa/',
      lang: 'fa',
      dir: 'rtl',
      title: 'یک عنوان فارسی که به اندازه کافی بلند است',
      description: 'یک توضیح فارسی که به اندازه کافی بلند است تا در نتیجه جست‌وجو کامل دیده شود و بیشتر نباشد.',
      alternates: { en: home, fa: faHome, 'x-default': home },
    }),
    'guide/kafka.html': page({
      url: '/guide/kafka',
      title: 'Kafka guide: what Rahdar shows for a cluster',
      description: 'What the Kafka pages of Rahdar show for one cluster, and what each number means, in plain words.',
      extraHead: '<link rel="icon" href="/favicon.svg"><script type="application/ld+json">{"@context":"https://schema.org","@type":"TechArticle"}</script>',
    }),
    'reference/adr/0001-x.html': page({ url: '/reference/adr/0001-x', robots: 'noindex, follow', title: 'ADR 1: a decision', description: 'The first decision, recorded.', h1: 0 }),
    'problems/stale-preview.html': page({ url: '/problems/stale-preview', robots: 'noindex, follow', title: 'stale-preview: The preview is stale', description: 'The preview no longer matches the cluster.' }),
    '404.html': page({ url: '/404', robots: 'noindex', canonical: null }),
    'favicon.svg': '<svg/>',
    'blog/feed.xml': atom,
    'fa/blog/feed.xml': atom,
    'zh/blog/feed.xml': atom,
    'releases.json': JSON.stringify({ schema: 1, releases: [] }),
    'build.json': JSON.stringify({ sha: 'abcdef1234' }),
    'robots.txt': 'User-agent: *\nSitemap: https://rahdar.dev/sitemap.xml\n',
    'sitemap.xml': `<urlset><url><loc>${home}</loc></url><url><loc>${faHome}</loc></url><url><loc>${ORIGIN}guide/kafka</loc></url></urlset>`,
  };
  for (const [k, v] of Object.entries(overrides)) {
    if (v === null) delete files[k];
    else files[k] = v;
  }
  return { files: new Set(Object.keys(files)), read: (p) => files[p] };
}

const run = (d: Dist, over: Partial<{ slugs: string[]; releases: boolean }> = {}) =>
  checkBuiltSite(d, { origin: ORIGIN, problemSlugs: over.slugs ?? ['stale-preview'], requireReleases: over.releases ?? true });
const has = (problems: string[], text: RegExp) => assert.ok(problems.some((p) => text.test(p)), problems.join('\n') || 'no problems');

test('a site that satisfies every rule has no problem', () => {
  assert.deepEqual(run(site()), []);
});

test('pageUrl and resolves follow GitHub Pages with clean URLs', () => {
  assert.equal(pageUrl('index.html'), '/');
  assert.equal(pageUrl('guide/index.html'), '/guide/');
  assert.equal(pageUrl('fa/blog/x.html'), '/fa/blog/x');
  const files = new Set(['guide/kafka.html', 'guide/index.html', 'a.js']);
  assert.ok(resolves('/guide/kafka', files) && resolves('/guide/', files) && resolves('/guide', files) && resolves('/a.js', files));
  assert.ok(!resolves('/guide/kafka/', files) && !resolves('/nope', files));
});

test('internalPath keeps this origin only', () => {
  assert.equal(internalPath('https://rahdar.dev/a#b', '/', ORIGIN), '/a');
  assert.equal(internalPath('../x', '/guide/y', ORIGIN), '/x');
  assert.equal(internalPath('https://example.com/a', '/', ORIGIN), null);
  assert.equal(internalPath('mailto:a@b.c', '/', ORIGIN), null);
  assert.equal(internalPath('#top', '/', ORIGIN), null);
});

test('a link to a page that does not exist fails', () => {
  has(run(site({ 'guide/kafka.html': page({ url: '/guide/kafka', title: 'Kafka guide: what Rahdar shows for a cluster', description: 'What the Kafka pages of Rahdar show for one cluster, and what each number means, in plain words.', body: '<a href="/guide/nope">x</a>' }) })), /guide\/nope/);
});

test('an og:image that does not resolve fails', () => {
  has(run(site({ 'guide/kafka.html': page({ url: '/guide/kafka', title: 'Kafka guide: what Rahdar shows for a cluster', description: 'What the Kafka pages of Rahdar show for one cluster, and what each number means, in plain words.', extraHead: '<meta property="og:image" content="https://rahdar.dev/img/gone.png">' }) })), /og:image/);
});

test('the canonical must be one, and the page\'s own', () => {
  const kafka = (extra: { canonical?: string | null }) => page({ url: '/guide/kafka', title: 'Kafka guide: what Rahdar shows for a cluster', description: 'What the Kafka pages of Rahdar show for one cluster, and what each number means, in plain words.', ...extra });
  has(run(site({ 'guide/kafka.html': kafka({ canonical: ORIGIN + 'guide/other' }) })), /canonical.*is not/);
  has(run(site({ 'guide/kafka.html': kafka({ canonical: null }) })), /canonical.*found 0/);
});

test('html lang and dir follow the locale', () => {
  has(run(site({ 'fa/index.html': page({ url: '/fa/', lang: 'en', dir: 'rtl', alternates: { en: ORIGIN, fa: ORIGIN + 'fa/', 'x-default': ORIGIN } }) })), /html lang/);
});

test('an indexable page needs exactly one h1 and a title and description of a readable length', () => {
  const kafka = (o: object) => page({ url: '/guide/kafka', ...o });
  has(run(site({ 'guide/kafka.html': kafka({ h1: 2 }) })), /h1/);
  has(run(site({ 'guide/kafka.html': kafka({ title: 'Blog | Rahdar' }) })), /title length/);
  has(run(site({ 'guide/kafka.html': kafka({ description: 'Too short.' }) })), /description length/);
});

test('two pages of a language must not share a title', () => {
  has(run(site({ 'guide/kafka.html': page({ url: '/guide/kafka', title: 'A page title long enough to read in results' }) })), /duplicate/);
});

test('JSON-LD must parse and name its type', () => {
  const kafka = (ld: string) => page({ url: '/guide/kafka', title: 'Kafka guide: what Rahdar shows for a cluster', description: 'What the Kafka pages of Rahdar show for one cluster, and what each number means, in plain words.', extraHead: `<script type="application/ld+json">${ld}</script>` });
  has(run(site({ 'guide/kafka.html': kafka('{oops') })), /JSON-LD.*parse/);
  has(run(site({ 'guide/kafka.html': kafka('{"@type":"X"}') })), /JSON-LD.*@context/);
});

test('the sitemap offers every indexable page and no noindex page', () => {
  has(run(site({ 'sitemap.xml': `<urlset><url><loc>${ORIGIN}</loc></url><url><loc>${ORIGIN}fa/</loc></url></urlset>` })), /not in sitemap/);
  has(run(site({ 'sitemap.xml': `<urlset><url><loc>${ORIGIN}</loc></url><url><loc>${ORIGIN}fa/</loc></url><url><loc>${ORIGIN}guide/kafka</loc></url><url><loc>${ORIGIN}problems/stale-preview</loc></url></urlset>` })), /noindex page is in sitemap/);
  has(run(site({ 'sitemap.xml': null })), /sitemap.xml: missing/);
});

test('a sitemap entry that does not resolve fails', () => {
  has(run(site({ 'sitemap.xml': `<urlset><url><loc>${ORIGIN}</loc></url><url><loc>${ORIGIN}fa/</loc></url><url><loc>${ORIGIN}guide/kafka</loc></url><url><loc>${ORIGIN}gone</loc></url></urlset>` })), /gone/);
});

test('hreflang must be reciprocal and name x-default', () => {
  has(run(site({ 'fa/index.html': page({ url: '/fa/', lang: 'fa', dir: 'rtl', title: 'یک عنوان فارسی که به اندازه کافی بلند است', description: 'یک توضیح فارسی که به اندازه کافی بلند است تا در نتیجه جست‌وجو کامل دیده شود و بیشتر نباشد.', alternates: { fa: ORIGIN + 'fa/' } }) })), /does not link back/);
  has(run(site({ 'index.html': page({ url: '/', alternates: { en: ORIGIN, fa: ORIGIN + 'fa/' } }) })), /x-default/);
  has(run(site({ 'index.html': page({ url: '/', alternates: { en: ORIGIN, fa: ORIGIN + 'fa/gone', 'x-default': ORIGIN } }) })), /fa\/gone/);
});

test('a page that has translations must name them, so dropping hreflang everywhere fails', () => {
  const homeWithout = page({ url: '/' });
  has(run(site({ 'index.html': homeWithout })), /versions exist and 0 are named/);
});

test('the 404 page is noindex', () => {
  has(run(site({ '404.html': page({ url: '/404', canonical: null }) })), /404.html.*noindex/);
});

test('releases.json, build.json and the feeds are what their readers expect', () => {
  has(run(site({ 'releases.json': '{"schema":2}' })), /releases.json.*shape/);
  assert.deepEqual(run(site({ 'releases.json': null }), { releases: false }), []);
  has(run(site({ 'releases.json': null })), /releases.json.*missing/);
  has(run(site({ 'build.json': '{}' })), /build.json/);
  has(run(site({ 'fa/blog/feed.xml': null })), /fa\/blog\/feed.xml.*missing/);
  has(run(site({ 'zh/blog/feed.xml': '<html/>' })), /not an Atom feed/);
});

test('every problem type has a page at its type URI', () => {
  has(run(site(), { slugs: ['stale-preview', 'csrf'] }), /problems\/csrf.html.*missing/);
});
