/** The rendered-HTML cases of the post-build origin check (ADR-0255). */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { BLOG_CSP, hasBlogCsp, withBlogCsp } from './blog-csp.ts';
import { builtOriginProblems } from './built-origins.ts';

const ALLOWED = /^https:\/\/rahdar\.dev(\/|$)/;
const EVIL = 'https://cdn.evil.example/p.png';
const problems = (html: string) => builtOriginProblems(html, ALLOWED);

test('a foreign SVG image, use, feImage and xlink:href are refused', () => {
  assert.equal(problems('<svg><image href="' + EVIL + '"/></svg>').length, 1);
  assert.equal(problems('<svg><use xlink:href="' + EVIL + '#a"/></svg>').length, 1);
  assert.equal(problems('<svg><feImage href="' + EVIL + '"/></svg>').length, 1);
});

test('a foreign url() in a style attribute or a style element is refused', () => {
  assert.equal(problems('<div style="background:url(' + EVIL + ')"></div>').length, 1);
  assert.equal(problems('<style>.a{background:url("' + EVIL + '")}</style>').length, 1);
});

test('a foreign script src, srcset and a quoted > before the URL are refused', () => {
  assert.equal(problems('<script src="' + EVIL + '"></script>').length, 1);
  assert.equal(problems('<img srcset="/a.png 1x, ' + EVIL + ' 2x">').length, 1);
  assert.equal(problems('<img title="`>" src="' + EVIL + '">').length, 1);
});

test('image-set(), CSS escapes and a URL-looking CSS string are refused', () => {
  const set = (arg: string) => '<div style="background-image:image-set(' + arg + ' 1x)"></div>';
  assert.equal(problems(set("'" + EVIL + "'")).length, 1);
  assert.equal(problems(set('&quot;' + EVIL + '&quot;')).length, 1);
  assert.equal(problems(set('url(' + EVIL + ')')).length, 1);
  assert.equal(problems('<div style="background-image:-webkit-image-set(&quot;//cdn.evil.example/f.png&quot; 1x)"></div>').length, 1);
  assert.equal(problems('<div style="background:url(https:\\2f\\2f cdn.evil.example/p.png)"></div>').length, 1);
  assert.equal(problems('<div style="background:url(https:\\/\\/cdn.evil.example/p.png)"></div>').length, 1);
  assert.equal(problems('<style>@import "' + EVIL + '"; .a{content:"//cdn.evil.example/x"}</style>').length, 2);
  assert.deepEqual(problems('<div style="content:\'a // b\'"></div>'), []);
});

test('meta refresh, action, formaction, ping, background, cite, manifest and any URL-valued attribute are refused', () => {
  assert.equal(problems('<meta http-equiv="refresh" content="0;url=' + EVIL + '">').length, 1);
  assert.equal(problems('<meta http-equiv="refresh" content="0; URL=\'' + EVIL + '\'">').length, 1);
  assert.deepEqual(problems('<meta property="og:url" content="https://rahdar.dev/blog/x">'), []);
  for (const a of ['action', 'formaction', 'background', 'cite', 'manifest', 'data-x', 'longdesc']) {
    assert.equal(problems('<div ' + a + '="' + EVIL + '"></div>').length, 1, a);
  }
  assert.equal(problems('<a href="/x" ping="/ok ' + EVIL + '">x</a>').length, 1);
  assert.equal(problems('<a href="/x" data-x="' + EVIL + '">x</a>').length, 1);
  assert.equal(problems('<img src="&#x2F;&#x2F;cdn.evil.example/p.png">').length, 1);
  assert.equal(problems('<img src="\\\\cdn.evil.example/p.png">').length, 1);
  assert.deepEqual(problems('<svg xmlns="http://www.w3.org/2000/svg"></svg>'), []);
});

test('a foreign link, a relative src and an allowed origin pass', () => {
  assert.deepEqual(problems('<a href="https://example.org/docs">docs</a>'), []);
  assert.deepEqual(problems('<img src="/assets/x.webp">'), []);
  assert.deepEqual(problems('<img src="https://rahdar.dev/x.webp">'), []);
  assert.deepEqual(problems('<style>.a{background:url(/x.png)}</style>'), []);
});

test('a built blog page needs the Content-Security-Policy meta, with the exact policy', () => {
  const meta = (content: string) => '<head><meta http-equiv="Content-Security-Policy" content="' + content + '"></head>';
  assert.equal(hasBlogCsp(meta(BLOG_CSP)), true);
  assert.equal(hasBlogCsp(meta(BLOG_CSP.replace(/'/g, '&#39;'))), true);
  assert.equal(hasBlogCsp('<head><title>x</title></head>'), false);
  assert.equal(hasBlogCsp(meta("default-src *")), false);
  assert.equal(hasBlogCsp(meta(BLOG_CSP.replace("script-src 'self' 'unsafe-inline'", 'script-src *'))), false);
  assert.equal(hasBlogCsp('<meta name="Content-Security-Policy" content="' + BLOG_CSP + '">'), false);
});

test('the policy must be first in the head, right after the charset', () => {
  const csp = '<meta http-equiv="Content-Security-Policy" content="' + BLOG_CSP + '">';
  const page = (head: string) => '<!DOCTYPE html><html><head>' + head + '</head></html>';
  assert.equal(hasBlogCsp(page('<meta charset="utf-8">\n  ' + csp)), true);
  assert.equal(hasBlogCsp(page('<meta charset="utf-8"><meta name="viewport" content="x">' + csp)), false);
  assert.equal(hasBlogCsp(page('<meta charset="utf-8"><script>1</script>' + csp)), false);
  assert.equal(hasBlogCsp(page('<script>1</script>' + csp)), false);
});

test('withBlogCsp puts the policy right after the charset, before anything else', () => {
  const html = '<!DOCTYPE html><html><head>\n  <meta charset="utf-8">\n  <title>x</title><script>a</script></head></html>';
  const out = withBlogCsp(html);
  assert.equal(hasBlogCsp(out), true);
  assert.ok(out.indexOf('Content-Security-Policy') < out.indexOf('<title>'));
  assert.equal(hasBlogCsp(withBlogCsp('<html><head><title>x</title></head></html>')), true);
});

test('a URL hidden behind character references, control characters or a missing slash is refused', () => {
  for (const v of ['&#1;https:&#47;&#47;evil.example', 'http:evil.example', '&#1;https:\\\\evil.example', 'ht&Tab;tps&colon;&sol;&sol;evil.example', '\u0001//evil.example', 'wss://evil.example/s']) {
    assert.equal(problems('<img src="' + v + '">').length, 1, v);
    if (!v.includes('\\')) assert.equal(problems('<div style="background:url(\'' + v + '\')"></div>').length, 1, v); // in CSS a backslash is an escape
  }
  assert.equal(problems('<img srcset="/a.png 1x, &#1;http:evil.example 2x">').length, 1);
  assert.deepEqual(problems('<img src="https:/assets/x.png">'), []);
  assert.deepEqual(problems('<img src="https://rahdar.dev:443/x.png">'), []);
  assert.equal(problems('<img src="https://rahdar.dev:444/x.png">').length, 1);
});

test('a javascript: URL is refused in any attribute, an <a> included', () => {
  assert.equal(problems('<iframe src="java&Tab;script:alert(1)"></iframe>').length, 1);
  assert.equal(problems('<a href="&#1;javascript:alert(1)">x</a>').length, 1);
  assert.deepEqual(problems('<img src="data:image/png;base64,AAAA">'), []);
});

test('a link that preconnects, prefetches or preloads off-origin is refused and named', () => {
  for (const rel of ['preconnect', 'dns-prefetch', 'prefetch', 'preload', 'modulepreload', 'prerender', 'stylesheet preload']) {
    const out = problems('<link rel="' + rel + '" href="&#1;https:&#47;&#47;evil.example">');
    assert.equal(out.length, 1, rel);
    assert.match(out[0], /<link rel=\S+ href> loads https:\/\/evil\.example\//, rel);
  }
  assert.deepEqual(problems('<link rel="preload" href="/assets/a.woff2" as="font">'), []);
});
