import assert from 'node:assert/strict';
import { mkdtemp, mkdir, readFile, readdir, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { keepAssets, plan } from './keep-assets.ts';

const day = 86_400_000;
const now = new Date('2026-12-13T00:00:00Z');
const ago = (d: number) => new Date(now.getTime() - d * day).toISOString();

test('plan keeps a young file that left the build, prunes an old one, and refreshes what is in the build', () => {
  const result = plan(['new.js', 'same.js'], { 'same.js': ago(3), 'young.js': ago(6), 'old.js': ago(8) }, now, 7);
  assert.deepEqual(result.keep, ['young.js']);
  assert.deepEqual(result.prune, ['old.js']);
  assert.equal(result.manifest['same.js'], now.toISOString());
  assert.equal(result.manifest['young.js'], ago(6));
  assert.equal(result.manifest['old.js'], undefined);
});

async function site(files: Record<string, string>) {
  const dist = await mkdtemp(join(tmpdir(), 'dist-'));
  await mkdir(join(dist, 'assets'));
  for (const [name, body] of Object.entries(files)) {
    await mkdir(join(dist, 'assets', name.split('/').slice(0, -1).join('/')), { recursive: true });
    await writeFile(join(dist, 'assets', name), body);
  }
  return dist;
}

const walk = async (dir: string, prefix = ''): Promise<string[]> =>
  (
    await Promise.all(
      (await readdir(dir, { withFileTypes: true })).map(async (e) =>
        e.isDirectory() ? walk(join(dir, e.name), prefix + e.name + '/') : [prefix + e.name],
      ),
    )
  )
    .flat()
    .sort();

test('a second build still serves the first build\'s chunks, and a chunk is forgotten after the window', async () => {
  const history = await mkdtemp(join(tmpdir(), 'history-'));
  const first = await site({ 'app.AAA.js': 'one', 'page.BBB.js': 'one' });
  await keepAssets(first, history, 7, new Date(now.getTime() - 2 * day));

  const second = await site({ 'app.CCC.js': 'two', 'page.BBB.js': 'one' });
  const result = await keepAssets(second, history, 7, now);
  assert.equal(result.kept, 1);
  assert.deepEqual((await readdir(join(second, 'assets'))).sort(), ['app.AAA.js', 'app.CCC.js', 'page.BBB.js']);
  assert.equal(await readFile(join(second, 'assets/app.AAA.js'), 'utf8'), 'one');

  const third = await site({ 'app.DDD.js': 'three' });
  const later = await keepAssets(third, history, 7, new Date(now.getTime() + 8 * day));
  assert.equal(later.pruned >= 1, true);
  assert.deepEqual(await readdir(join(third, 'assets')), ['app.DDD.js']);
});

test('chunks in a folder, which is where VitePress puts most of them, are kept too', async () => {
  const history = await mkdtemp(join(tmpdir(), 'history-'));
  const first = await site({ 'app.AAA.js': 'one', 'chunks/framework.OLD.js': 'old framework' });
  await keepAssets(first, history, 7, new Date(now.getTime() - day));
  const second = await site({ 'app.BBB.js': 'two', 'chunks/framework.NEW.js': 'new framework' });
  const result = await keepAssets(second, history, 7, now);
  assert.equal(result.kept, 2);
  assert.deepEqual(await walk(join(second, 'assets')), ['app.AAA.js', 'app.BBB.js', 'chunks/framework.NEW.js', 'chunks/framework.OLD.js']);
  assert.equal(await readFile(join(second, 'assets/chunks/framework.OLD.js'), 'utf8'), 'old framework');
});

test('past the size limit the oldest retained files go first and the deploy is not failed', async () => {
  const history = await mkdtemp(join(tmpdir(), 'history-'));
  await keepAssets(await site({ 'older.js': 'a'.repeat(600) }), history, 7, new Date(now.getTime() - 3 * day));
  await keepAssets(await site({ 'newer.js': 'b'.repeat(600) }), history, 7, new Date(now.getTime() - 1 * day));
  const next = await site({ 'current.js': 'c' });
  const result = await keepAssets(next, history, 7, now, 700);
  assert.equal(result.kept, 1);
  assert.equal(result.pruned, 1);
  assert.deepEqual((await readdir(join(next, 'assets'))).sort(), ['current.js', 'newer.js']);
});

test('a build with no assets is refused rather than keeping only the past', async () => {
  const history = await mkdtemp(join(tmpdir(), 'history-'));
  const empty = await mkdtemp(join(tmpdir(), 'dist-'));
  await assert.rejects(keepAssets(empty, history, 7, now), /no built assets/);
});
