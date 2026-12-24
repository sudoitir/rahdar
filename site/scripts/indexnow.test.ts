import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { ENDPOINT, KEY, changedUrls, submit, type Fetch } from './indexnow.ts';

const ORIGIN = 'https://rahdar.dev/';
const sitemap = (pages: Record<string, string | null>) =>
  `<urlset>${Object.entries(pages)
    .map(([p, d]) => `<url><loc>${ORIGIN}${p}</loc>${d ? `<lastmod>${d}</lastmod>` : ''}<xhtml:link rel="alternate" hreflang="fa" href="${ORIGIN}fa/${p}"/></url>`)
    .join('')}</urlset>`;
const BEFORE = sitemap({ 'guide/kafka': '2026-12-01', 'guide/mcp': '2026-12-01', problems: null });

/** Answers the live sitemap, and records what is posted; it never reaches the network. */
function server(current: string, status = 200) {
  const posts: Array<{ url: string; body: Record<string, unknown> }> = [];
  const fetch: Fetch = async (url, init) => {
    if (init?.method !== 'POST') return new Response(current);
    posts.push({ url, body: JSON.parse(String(init.body)) });
    return new Response('', { status });
  };
  return { posts, fetch };
}

test('only a new page and a page with another date are sent', () => {
  const now = sitemap({ 'guide/kafka': '2026-12-02', 'guide/mcp': '2026-12-01', privacy: '2026-12-02', problems: null });
  assert.deepEqual(changedUrls(BEFORE, now, ORIGIN), [ORIGIN + 'guide/kafka', ORIGIN + 'privacy']);
});

test('nothing is sent when the previous sitemap is not known, or names another site', () => {
  assert.deepEqual(changedUrls('', BEFORE, ORIGIN), []);
  assert.deepEqual(changedUrls('<html>502</html>', BEFORE, ORIGIN), []);
  assert.deepEqual(changedUrls(BEFORE, BEFORE.replaceAll(ORIGIN, 'https://example.com/'), ORIGIN), []);
});

test('the request carries the host, the key and where the key is', async () => {
  const { posts, fetch } = server(sitemap({ 'guide/kafka': '2026-12-02' }));
  assert.match(await submit({ origin: ORIGIN, previous: BEFORE, fetch }), /^sent 1, HTTP 200/);
  assert.deepEqual(posts, [
    { url: ENDPOINT, body: { host: 'rahdar.dev', key: KEY, keyLocation: `${ORIGIN}${KEY}.txt`, urlList: [ORIGIN + 'guide/kafka'] } },
  ]);
});

test('an unchanged site and a dry run post nothing', async () => {
  const same = server(BEFORE);
  assert.match(await submit({ origin: ORIGIN, previous: BEFORE, fetch: same.fetch }), /^nothing sent/);
  const dry = server(sitemap({ 'guide/kafka': '2026-12-02' }));
  assert.match(await submit({ origin: ORIGIN, previous: BEFORE, fetch: dry.fetch, dryRun: true }), /^would send 1/);
  assert.equal(same.posts.length + dry.posts.length, 0);
});

test('a refusal and a network failure are reported, never thrown', async () => {
  const refused = server(sitemap({ 'guide/kafka': '2026-12-02' }), 403);
  assert.match(await submit({ origin: ORIGIN, previous: BEFORE, fetch: refused.fetch }), /refused with HTTP 403/);
  const down: Fetch = async () => {
    throw new Error('offline');
  };
  assert.match(await submit({ origin: ORIGIN, previous: BEFORE, fetch: down }), /nothing sent: Error: offline/);
});

test('the key file is published and holds the key', () => {
  assert.match(KEY, /^[a-f0-9]{32}$/);
  assert.equal(readFileSync(new URL(`../src/public/${KEY}.txt`, import.meta.url), 'utf8').trim(), KEY);
});
