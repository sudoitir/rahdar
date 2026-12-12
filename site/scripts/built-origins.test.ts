/** The rendered-HTML cases of the post-build origin check (ADR-0255). */
import { test } from 'node:test';
import assert from 'node:assert/strict';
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

test('a foreign link, a relative src and an allowed origin pass', () => {
  assert.deepEqual(problems('<a href="https://example.org/docs">docs</a>'), []);
  assert.deepEqual(problems('<img src="/assets/x.webp">'), []);
  assert.deepEqual(problems('<img src="https://rahdar.dev/x.webp">'), []);
  assert.deepEqual(problems('<style>.a{background:url(/x.png)}</style>'), []);
});
