import { test } from 'node:test';
import assert from 'node:assert/strict';
import { chartIndex, chartVersion } from './chart-index.ts';

const DIGEST = 'a'.repeat(64);
const release = (tag: string, digest: string | null = `sha256:${DIGEST}`) => ({
  tag_name: tag,
  published_at: '2027-01-02T03:04:05Z',
  assets: [
    { name: `rahdar-${tag}.jar`, browser_download_url: 'https://x/jar', digest: `sha256:${DIGEST}` },
    { name: `rahdar-chart-${tag}.tgz`, browser_download_url: `https://x/${tag}.tgz`, digest },
  ],
});
const index = (releases: Parameters<typeof chartIndex>[0]) => chartIndex(releases, 'rahdar', 'A console', 'https://rahdar.dev');

test('a chart version is SemVer: no leading zero', () => {
  assert.equal(chartVersion('2027.01.3'), '2027.1.3');
  assert.equal(chartVersion('2026.12.33'), '2026.12.33');
});

test('an entry points at the release file and carries its digest', () => {
  const [entry] = index([release('2027.01.3')]).entries.rahdar;
  assert.equal(entry.version, '2027.1.3');
  assert.equal(entry.appVersion, '2027.01.3');
  assert.equal(entry.digest, DIGEST);
  assert.deepEqual(entry.urls, ['https://x/2027.01.3.tgz']);
});

test('a release without a chart, or without a digest, is left out', () => {
  assert.deepEqual(index([{ tag_name: '2026.12.1', published_at: null }, release('2027.01.4', null)]).entries, {});
});
