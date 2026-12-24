import assert from 'node:assert/strict';
import { test } from 'node:test';
import { newest, withLastUpdated } from './source-date.ts';

const day = new Date('2026-12-01T10:00:00Z');

test('the date goes into the frontmatter, unquoted, and replaces an older one', () => {
  assert.equal(withLastUpdated('---\ntitle: "x"\n---\n\nText\n', day), '---\ntitle: "x"\nlastUpdated: 2026-12-01T10:00:00.000Z\n---\n\nText\n');
  assert.equal(withLastUpdated('---\nlastUpdated: 2020-01-01\ntitle: x\n---\nText', day), '---\ntitle: x\nlastUpdated: 2026-12-01T10:00:00.000Z\n---\nText');
});

test('an unknown date changes nothing, and a page without frontmatter is refused', () => {
  assert.equal(withLastUpdated('---\ntitle: x\n---\n', undefined), '---\ntitle: x\n---\n');
  assert.throws(() => withLastUpdated('# x\n', day), /needs frontmatter/);
});

test('the newest known date wins', () => {
  assert.deepEqual(newest(undefined, new Date('2026-01-01'), day, new Date('nonsense')), day);
  assert.equal(newest(undefined), undefined);
});
