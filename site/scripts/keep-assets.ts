/**
 * Keep the previous deploys' hashed assets in the new site (ADR-0259).
 *
 * A deploy replaces the whole site, so the chunks of the build before it disappear while a tab, a cached page or a
 * CDN edge still points at them. Every file under `assets/` carries a content hash, so an old one can sit beside the
 * new ones without ever colliding: this copies the ones last seen in the previous `--days` days into the build,
 * and forgets the rest. Only `assets/` is kept; HTML, the hash map, the feeds and the sitemap are always the new
 * build's.
 *
 *   node keep-assets.ts --dist src/.vitepress/dist --history .asset-history --days 7
 */
import { cp, mkdir, readFile, readdir, rm, stat, writeFile } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { pathToFileURL } from 'node:url';

export type Manifest = Record<string, string>;

export interface Plan {
  /** In the history and not in this build, still young enough: copy into the build. */
  keep: string[];
  /** Older than the window and not in this build: delete from the history. */
  prune: string[];
  /** The manifest to write: everything in this build as seen now, plus what is kept. */
  manifest: Manifest;
}

const DAY = 86_400_000;

/** What to keep and forget, from the files of this build, the history's manifest and the clock. */
export function plan(current: string[], manifest: Manifest, now: Date, days: number): Plan {
  const inBuild = new Set(current);
  const next: Manifest = Object.fromEntries(current.map((f) => [f, now.toISOString()]));
  const keep: string[] = [];
  const prune: string[] = [];
  for (const [file, seen] of Object.entries(manifest)) {
    if (inBuild.has(file)) continue;
    if (now.getTime() - new Date(seen).getTime() <= days * DAY) {
      keep.push(file);
      next[file] = seen;
    } else {
      prune.push(file);
    }
  }
  return { keep: keep.sort(), prune: prune.sort(), manifest: next };
}

/** Every file under `dir`, relative with forward slashes (`chunks/framework.AbC.js`): VitePress puts most chunks in a folder. */
async function list(dir: string, prefix = ''): Promise<string[]> {
  if (!existsSync(dir)) return [];
  const out: string[] = [];
  for (const name of await readdir(dir)) {
    if (name.startsWith('.')) continue;
    const path = join(dir, name);
    if ((await stat(path)).isDirectory()) out.push(...(await list(path, prefix + name + '/')));
    else out.push(prefix + name);
  }
  return out;
}

async function copy(from: string, to: string, force: boolean): Promise<void> {
  await mkdir(dirname(to), { recursive: true });
  await cp(from, to, { force, errorOnExist: false });
}

async function size(dir: string, files: string[]): Promise<number> {
  let total = 0;
  for (const f of files) total += (await readFile(join(dir, f))).byteLength;
  return total;
}

export const MAX_RETAINED_BYTES = 50 * 1024 * 1024;

export async function keepAssets(
  dist: string,
  history: string,
  days: number,
  now = new Date(),
  maxBytes = MAX_RETAINED_BYTES,
) {
  const built = join(dist, 'assets');
  const kept = join(history, 'assets');
  const manifestFile = join(history, 'manifest.json');
  await mkdir(kept, { recursive: true });
  const manifest: Manifest = existsSync(manifestFile) ? JSON.parse(await readFile(manifestFile, 'utf8')) : {};
  const current = await list(built);
  if (current.length === 0) throw new Error(`no built assets under ${built}`);

  const { keep: young, prune, manifest: next } = plan(current, manifest, now, days);
  for (const f of current) await copy(join(built, f), join(kept, f), true);

  // Retention is a convenience, never a reason to fail a deploy: past the size limit the oldest files go first.
  const newestFirst = [...young].sort((a, b) => next[b].localeCompare(next[a]));
  const keep: string[] = [];
  let retained = 0;
  for (const f of newestFirst) {
    if (!existsSync(join(kept, f))) {
      delete next[f];
      continue;
    }
    const bytes = await size(kept, [f]);
    if (retained + bytes > maxBytes) {
      prune.push(f);
      delete next[f];
      continue;
    }
    retained += bytes;
    keep.push(f);
    await copy(join(kept, f), join(built, f), false);
  }
  for (const f of prune) await rm(join(kept, f), { force: true });
  await writeFile(manifestFile, JSON.stringify(next, null, 2) + '\n');
  return { current: current.length, kept: keep.length, pruned: prune.length, retainedBytes: retained };
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  const arg = (name: string, fallback?: string): string => {
    const i = process.argv.indexOf(`--${name}`);
    const v = i >= 0 ? process.argv[i + 1] : fallback;
    if (v === undefined) throw new Error(`missing --${name}`);
    return v;
  };
  const result = await keepAssets(arg('dist'), arg('history'), Number(arg('days', '7')));
  console.log(
    `keep-assets: ${result.current} assets in this build, kept ${result.kept} from earlier deploys ` +
      `(${(result.retainedBytes / 1024).toFixed(0)} KiB), pruned ${result.pruned}`,
  );
}
