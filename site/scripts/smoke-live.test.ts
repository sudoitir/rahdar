import assert from 'node:assert/strict';
import { test } from 'node:test';
import { smoke, type Fetch } from './smoke-live.ts';

const ORIGIN = 'https://rahdar.dev/';
const SHA = 'abcdef1234567';
const atom = '<feed xmlns="http://www.w3.org/2005/Atom"><entry/></feed>';
const html = (body = '') => new Response(`<html>${body}</html>`, { headers: { 'content-type': 'text/html; charset=utf-8' } });

function routes(overrides: Record<string, () => Response> = {}): Fetch {
  const table: Record<string, () => Response> = {
    'build.json': () => Response.json({ sha: SHA }),
    'sitemap.xml': () => new Response(`<urlset><url><loc>${ORIGIN}</loc></url><url><loc>${ORIGIN}blog/2026-12-x</loc></url></urlset>`),
    '': () => html('<script src="/assets/app.AAA.js"></script>'),
    'blog/2026-12-x': () => html(),
    'releases.json': () => Response.json({ schema: 1, releases: [] }, { headers: { 'access-control-allow-origin': '*' } }),
    'blog/feed.xml': () => new Response(atom),
    'fa/blog/feed.xml': () => new Response(atom),
    'zh/blog/feed.xml': () => new Response(atom),
    'problems/': () => html('<a href="#VPContent">skip</a><a href="./csrf">csrf</a><a href="https://www.rfc-editor.org/rfc/rfc9457">rfc</a>'),
    'problems/csrf': () => html(),
    'assets/app.AAA.js': () => new Response('x'),
    ['this-page-does-not-exist-' + SHA.slice(0, 7)]: () => new Response('<meta name="robots" content="noindex">', { status: 404 }),
    ...overrides,
  };
  return async (url, init) => {
    const u = new URL(url);
    if (u.protocol === 'http:' || u.host.startsWith('www.')) {
      return new Response(null, { status: 301, headers: { location: ORIGIN } });
    }
    const key = u.pathname.replace(/^\//, '');
    const route = table[key];
    return route ? route() : new Response('nope', { status: 404 });
  };
}

const run = (fetch: Fetch, extra: object = {}) => smoke({ origin: ORIGIN, sha: SHA, fetch, sleep: async () => {}, waitMs: 50, pollMs: 1, ...extra });

test('a site that is as built has no problem', async () => {
  assert.deepEqual(await run(routes()), []);
});

test('it waits for the new build and gives up when the old one stays', async () => {
  const problems = await run(routes({ 'build.json': () => Response.json({ sha: 'old' }) }));
  assert.match(problems.join('\n'), /still serving old/);
});

test('a sitemap address that is gone fails', async () => {
  const problems = await run(routes({ 'blog/2026-12-x': () => new Response('x', { status: 404 }) }));
  assert.match(problems.join('\n'), /blog\/2026-12-x: HTTP 404/);
});

test('an asset the home loads that is gone fails: the deploy race', async () => {
  const problems = await run(routes({ 'assets/app.AAA.js': () => new Response('x', { status: 404 }) }));
  assert.match(problems.join('\n'), /assets\/app.AAA.js: HTTP 404/);
});

test('releases.json must carry the CORS header the console needs', async () => {
  const problems = await run(routes({ 'releases.json': () => Response.json({ schema: 1, releases: [] }) }));
  assert.match(problems.join('\n'), /access-control-allow-origin/);
});

test('a missing address must answer 404 with the noindex page', async () => {
  const gone = 'this-page-does-not-exist-' + SHA.slice(0, 7);
  assert.match((await run(routes({ [gone]: () => html() }))).join('\n'), /HTTP 200, not 404/);
  assert.match((await run(routes({ [gone]: () => new Response('x', { status: 404 }) }))).join('\n'), /not noindex/);
});

test('an index that lists no type fails', async () => {
  const problems = await run(routes({ 'problems/': () => html('<a href="#VPContent">skip</a>') }));
  assert.match(problems.join('\n'), /problems\/: lists no type/);
});

test('a problem type page that is gone fails', async () => {
  const problems = await run(routes({ 'problems/csrf': () => new Response('x', { status: 404 }) }));
  assert.match(problems.join('\n'), /\/problems\/csrf: HTTP 404/);
});
