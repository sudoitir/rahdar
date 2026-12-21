import assert from 'node:assert/strict';
import { test } from 'node:test';
import { redirectStub } from './redirect-stub.ts';

test('a stub redirects to the English page, names it canonical and stays out of search', () => {
  const html = redirectStub('https://rahdar.dev/', '/reference/architecture');
  assert.match(html, /<meta http-equiv="refresh" content="0; url=\/reference\/architecture">/);
  assert.match(html, /<link rel="canonical" href="https:\/\/rahdar\.dev\/reference\/architecture">/);
  assert.match(html, /<meta name="robots" content="noindex">/);
  assert.match(html, /<a href="\/reference\/architecture">/);
});

test('an address with a quote cannot break out of an attribute', () => {
  assert.ok(!redirectStub('https://rahdar.dev/', '/a"><b').includes('"><b'));
});
