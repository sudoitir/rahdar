import assert from 'node:assert/strict';
import { test } from 'node:test';
import { checkBuiltSite, internalPath, isStub, pageUrl, resolves, scheduledProblems, type Dist } from './built-site.ts';
import { moveStub, redirectStub } from './redirect-stub.ts';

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

const llms = `# Rahdar\n\n> One console.\n\n## Guide\n\n- [Kafka](${ORIGIN}guide/kafka.md): About Kafka.\n`;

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
      extraHead: `<link rel="icon" href="/favicon.svg"><link rel="alternate" type="text/markdown" href="${ORIGIN}guide/kafka.md"><script type="application/ld+json">{"@context":"https://schema.org","@type":"TechArticle"}</script>`,
    }),
    'guide/kafka.md': `# Kafka\n\nSource: ${ORIGIN}guide/kafka\n\nSee [Quickstart](${ORIGIN}guide/quickstart).\n`,
    'llms.txt': llms,
    'fa/llms.txt': llms,
    'zh/llms.txt': llms,
    'llms-full.txt': '# Rahdar\n',
    'deploy/SKILL.md': '---\nname: deploy-rahdar\n---\n',
    'fa/reference/adr/0001-x.html': redirectStub(ORIGIN, '/reference/adr/0001-x'),
    'zh/reference/adr/0001-x.html': redirectStub(ORIGIN, '/reference/adr/0001-x'),
    'fa/problems/stale-preview.html': redirectStub(ORIGIN, '/problems/stale-preview'),
    'zh/problems/stale-preview.html': redirectStub(ORIGIN, '/problems/stale-preview'),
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

const run = (d: Dist, over: Partial<{ slugs: string[]; releases: boolean; lastmod: boolean; moves: Record<string, string>; records: string[] }> = {}) =>
  checkBuiltSite(d, {
    origin: ORIGIN,
    problemSlugs: over.slugs ?? ['stale-preview'],
    requireReleases: over.releases ?? true,
    requireLastmod: over.lastmod ?? false,
    moves: over.moves ?? {},
    publishedRecords: over.records ?? ['0001-x'],
  });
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

test('an indexable page needs its Markdown copy, named in its head', () => {
  has(run(site({ 'guide/kafka.md': null })), /guide\/kafka.md.*markdown copy.*missing/);
  const bare = page({ url: '/guide/kafka', title: 'Kafka guide: what Rahdar shows for a cluster', description: 'What the Kafka pages of Rahdar show for one cluster, and what each number means, in plain words.' });
  has(run(site({ 'guide/kafka.html': bare })), /markdown copy.*head must name/);
});

test('a Markdown copy starts with its title, names its source and links nothing root-relative', () => {
  has(run(site({ 'guide/kafka.md': 'Kafka\n\nSource: ' + ORIGIN + 'guide/kafka\n' })), /must start with the title/);
  has(run(site({ 'guide/kafka.md': '# Kafka\n\nSource: elsewhere\n' })), /must name its source/);
  has(run(site({ 'guide/kafka.md': '# Kafka\n\nSource: ' + ORIGIN + 'guide/kafka\n\n[q](/guide/quickstart)\n' })), /root-relative/);
});

test('the skill for coding agents is there, although it has no page', () => {
  has(run(site({ 'deploy/SKILL.md': null })), /deploy\/SKILL.md.*missing/);
});

test('a noindex page, the home and an orphan have no Markdown copy', () => {
  has(run(site({ 'reference/adr/0001-x.md': '# x\n' })), /reference\/adr\/0001-x.md.*has a copy/);
  has(run(site({ 'index.md': '# x\n' })), /index.md.*has a copy/);
  has(run(site({ 'nowhere.md': '# x\n' })), /nowhere.md.*has no page/);
});

test('every language has an llms.txt that lists pages that exist, and the English site has llms-full.txt', () => {
  has(run(site({ 'fa/llms.txt': null })), /fa\/llms.txt.*missing/);
  has(run(site({ 'llms.txt': '# Rahdar\n\n> x\n\n- [Gone](' + ORIGIN + 'guide/gone.md)\n' })), /guide\/gone.md/);
  has(run(site({ 'zh/llms.txt': 'nothing' })), /llms.txt.*title and a summary/);
  has(run(site({ 'llms-full.txt': null })), /llms-full.txt.*missing/);
});

test('an English-only page needs a stub in each language, and a stub must redirect, name its canonical and stay noindex', () => {
  assert.ok(isStub('fa/reference/sizing.html') && isStub('zh/problems/x.html') && !isStub('fa/guide/kafka.html'));
  has(run(site({ 'zh/problems/stale-preview.html': null })), /zh\/problems\/stale-preview.html.*stub/);
  const stub = (f: (s: string) => string) => site({ 'fa/reference/adr/0001-x.html': f(redirectStub(ORIGIN, '/reference/adr/0001-x')) });
  has(run(stub((s) => s.replace(/<meta http-equiv[^>]*>/, ''))), /the refresh must go to/);
  has(run(stub((s) => s.replace('<meta name="robots" content="noindex">', ''))), /stub is noindex/);
  has(run(stub((s) => s.replace(/<link rel="canonical"[^>]*>/, ''))), /canonical must be/);
  has(run(stub((s) => s.replace(/<a href[^>]*>/, '<a>'))), /plain link/);
  has(run(stub((s) => s.split('/reference/adr/0001-x').join('/reference/nowhere'))), /does not resolve|does not exist/);
});

test('a stub in the sitemap fails', () => {
  const d = site();
  const xml = d.read('sitemap.xml').replace('</urlset>', '<url><loc>' + ORIGIN + 'fa/problems/stale-preview</loc></url></urlset>');
  has(run(site({ 'sitemap.xml': xml })), /redirect stub is in sitemap/);
});

test('a published decision record that is gone fails until its old address redirects', () => {
  const records = ['0001-x', '0002-old'];
  has(run(site(), { records }), /0002-old.html: published address/);
  const moves = { '/reference/adr/0002-old': '/reference/adr/0001-x' };
  has(run(site(), { records, moves }), /0002-old.html: move: .*has no redirect/);
  const moved = site({ 'reference/adr/0002-old.html': moveStub(ORIGIN, '/reference/adr/0001-x') });
  assert.deepEqual(run(moved, { records, moves }), []);
});

test('the redirect of a moved page goes to the page at once, is not noindex and is not in the sitemap', () => {
  const moves = { '/reference/': '/guide/kafka' };
  const with_ = (html: string, over: Record<string, string> = {}) => run(site({ 'reference/index.html': html, ...over }), { moves });
  const good = moveStub(ORIGIN, '/guide/kafka');
  assert.deepEqual(with_(good), []);
  has(with_(redirectStub(ORIGIN, '/guide/kafka')), /must not be noindex/);
  has(with_(good.replace('content="0;', 'content="5;')), /the refresh must go to/);
  has(with_(moveStub(ORIGIN, '/guide/gone')), /canonical must be/);
  has(run(site({ 'reference/index.html': moveStub(ORIGIN, '/guide/gone') }), { moves: { '/reference/': '/guide/gone' } }), /page \/guide\/gone does not exist/);
  const listed = site().read('sitemap.xml').replace('</urlset>', `<url><loc>${ORIGIN}reference/</loc></url></urlset>`);
  has(with_(good, { 'sitemap.xml': listed }), /reference\/index.html: sitemap/);
  const chain = site({ 'reference/index.html': moveStub(ORIGIN, '/old'), 'old.html': good });
  has(run(chain, { moves: { '/reference/': '/old', '/old': '/guide/kafka' } }), /has moved too/);
});

test('every address in the sitemap has a date once dates are required', () => {
  has(run(site(), { lastmod: true }), /sitemap.xml: lastmod: https:\/\/rahdar.dev\/guide\/kafka/);
  const dated = site().read('sitemap.xml').replaceAll('</loc>', '</loc><lastmod>2026-12-01T00:00:00.000Z</lastmod>');
  assert.deepEqual(run(site({ 'sitemap.xml': dated }), { lastmod: true }), []);
});

test('a post that is not out may be named nowhere: page, copy, list, feed, sitemap, llms.txt or script', () => {
  const scheduled = ['blog/kafka-lag.md', 'fa/blog/kafka-lag.md'];
  assert.deepEqual(scheduledProblems(site(), scheduled), []);
  const named: Record<string, string> = {
    'blog/kafka-lag.html': 'x',
    'fa/blog/kafka-lag.md': 'x',
    'blog/index.html': '<a href="/blog/kafka-lag">x</a>',
    'blog/feed.xml': `<link href="${ORIGIN}blog/kafka-lag"/>`,
    'sitemap.xml': `<loc>${ORIGIN}fa/blog/kafka-lag</loc>`,
    'llms-full.txt': `Source: ${ORIGIN}blog/kafka-lag`,
    'hashmap.json': '{"blog_kafka-lag.md":"abc"}',
    'assets/chunks/@localSearchIndexroot.abc.js': '{"0":"/blog/kafka-lag#why"}',
  };
  for (const [file, text] of Object.entries(named)) {
    assert.deepEqual(scheduledProblems(site({ [file]: text }), scheduled), [`${file}: scheduled post: kafka-lag is not out yet`]);
  }
});

test('another post whose name starts the same, and a release note, do not count as naming it', () => {
  const dist = site({ 'blog/index.html': '<a href="/blog/kafka-lag-is-an-estimate">x</a>', 'reference/changelog/1.html': '/blog/kafka-lag' });
  assert.deepEqual(scheduledProblems(dist, ['blog/kafka-lag.md']), []);
});
