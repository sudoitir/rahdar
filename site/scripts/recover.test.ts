import assert from 'node:assert/strict';
import { test } from 'node:test';
import { RELOAD_WINDOW_MS, decide, hashKey } from '../src/.vitepress/theme/recover.ts';

const map = {
  'index.md': 'a',
  'guide_index.md': 'b',
  'fa_blog_2026-12-x.md': 'c',
  'guide_kafka.md': 'd',
};

test('hashKey follows VitePress: slashes become underscores, a directory is its index', () => {
  assert.equal(hashKey('/'), 'index.md');
  assert.equal(hashKey('/guide/'), 'guide_index.md');
  assert.equal(hashKey('/guide/kafka'), 'guide_kafka.md');
  assert.equal(hashKey('/guide/kafka.html'), 'guide_kafka.md');
  assert.equal(hashKey('/fa/blog/2026-12-x'), 'fa_blog_2026-12-x.md');
  assert.equal(hashKey('/Guide/Kafka'), 'guide_kafka.md');
  assert.equal(hashKey('/guide/%6Bafka'), 'guide_kafka.md');
});

test('a page in the hash map that rendered not found is reloaded once', () => {
  assert.deepEqual(decide({ pathname: '/fa/blog/2026-12-x', hashMap: map, now: 1_000_000 }), { reload: true });
  assert.deepEqual(decide({ pathname: '/', hashMap: map, now: 1 }), { reload: true });
});

test('a page reloaded a moment ago is not reloaded again, so a page that cannot load never loops', () => {
  const now = 5_000_000;
  assert.equal(decide({ pathname: '/guide/kafka', hashMap: map, now, lastReload: now - 1000 }), null);
  assert.deepEqual(decide({ pathname: '/guide/kafka', hashMap: map, now, lastReload: now - RELOAD_WINDOW_MS - 1 }), {
    reload: true,
  });
});

test('a genuine 404 stays a 404 and never reloads', () => {
  assert.equal(decide({ pathname: '/no/such/page', hashMap: map, now: 1 }), null);
  assert.equal(decide({ pathname: '/blog/', hashMap: map, now: 1 }), null);
  assert.equal(decide({ pathname: '/guide/kafka', hashMap: undefined, now: 1 }), null);
});

test('a translated address of an English-only page goes to the page', () => {
  assert.deepEqual(decide({ pathname: '/fa/reference/sizing', hashMap: map, now: 1 }), { replace: '/reference/sizing' });
  assert.deepEqual(decide({ pathname: '/zh/problems/stale-preview', hashMap: map, now: 1 }), {
    replace: '/problems/stale-preview',
  });
  assert.deepEqual(decide({ pathname: '/zh/reference/adr/', hashMap: map, now: 1 }), { replace: '/reference/adr/' });
});

test('a translated guide page that does not exist is not redirected to English', () => {
  assert.equal(decide({ pathname: '/fa/guide/nope', hashMap: map, now: 1 }), null);
});
