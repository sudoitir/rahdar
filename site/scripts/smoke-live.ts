/**
 * The deployed site answers as it was built (ADR-0259). Run by pages.yml after the deploy:
 *
 *   node smoke-live.ts https://rahdar.dev/ --sha <commit> --built <builtAt of build.json>
 *
 * It waits for `/build.json` to name the build (the CDN may still hold the previous site for a few minutes). The commit
 * alone does not: the daily run builds the same commit again, with the posts whose day has come. Then it
 * checks what a build cannot know: that every sitemap address answers 200, the data files and feeds are served as
 * their readers need, every asset the home and a post load exists, a missing address is a real 404, and the
 * http and www addresses reach the apex.
 */
import { pathToFileURL } from 'node:url';

export type Fetch = (url: string, init?: { redirect?: 'manual' | 'follow' }) => Promise<Response>;

export interface Options {
  origin: string;
  sha: string;
  /** `builtAt` of the build that was deployed. Without it any build of the commit will do. */
  builtAt?: string;
  fetch?: Fetch;
  sleep?: (ms: number) => Promise<void>;
  /** How long to wait for the new build to be the one served. */
  waitMs?: number;
  pollMs?: number;
}

const decode = (s: string): string => s.replace(/&amp;/g, '&');

async function retry<T>(attempts: number, sleep: (ms: number) => Promise<void>, fn: () => Promise<T>, ok: (v: T) => boolean): Promise<T> {
  let last: T | undefined;
  for (let i = 0; i < attempts; i++) {
    try {
      last = await fn();
      if (ok(last)) return last;
    } catch (error) {
      if (i === attempts - 1) throw error;
    }
    await sleep(2000 * (i + 1));
  }
  return last as T;
}

export async function smoke(options: Options): Promise<string[]> {
  const { origin, sha, builtAt } = options;
  const get: Fetch = options.fetch ?? ((url, init) => fetch(url, init));
  const sleep = options.sleep ?? ((ms) => new Promise((r) => setTimeout(r, ms)));
  const problems: string[] = [];
  const bad = (what: string, detail: string) => problems.push(`${what}: ${detail}`);
  const at = (path: string) => new URL(path, origin).href;

  // 1. The new build is the one being served.
  const wanted = builtAt ? `${sha} built at ${builtAt}` : sha;
  // A new query for every build, so no cache answers with the copy an earlier check of this commit asked for.
  const fresh = `v=${encodeURIComponent(builtAt ? `${sha}-${builtAt}` : sha)}`;
  const deadline = Date.now() + (options.waitMs ?? 600_000);
  let served = '';
  for (;;) {
    try {
      const res = await get(at(`build.json?${fresh}`));
      if (res.ok) {
        const build = (await res.json()) as { sha?: string; builtAt?: string };
        served = builtAt ? `${build.sha ?? ''} built at ${build.builtAt ?? ''}` : String(build.sha ?? '');
      } else served = `HTTP ${res.status}`;
    } catch (error) {
      served = String(error);
    }
    if (served === wanted) break;
    if (Date.now() > deadline) {
      bad('build.json', `still serving ${served || 'nothing'}, not ${wanted}`);
      return problems;
    }
    await sleep(options.pollMs ?? 15_000);
  }

  const status = async (url: string): Promise<{ status: number; type: string; body: string }> => {
    const res = await retry(3, sleep, () => get(url), (r) => r.status === 200);
    return { status: res.status, type: res.headers.get('content-type') ?? '', body: await res.text() };
  };

  // 2. Every sitemap address answers 200 with HTML.
  const sitemap = await status(at(`sitemap.xml?${fresh}`));
  const locs = [...sitemap.body.matchAll(/<loc>([^<]+)<\/loc>/g)].map((m) => decode(m[1]));
  if (sitemap.status !== 200 || locs.length === 0) bad('sitemap.xml', 'not served, or empty');
  let next = 0;
  await Promise.all(
    Array.from({ length: 8 }, async () => {
      while (next < locs.length) {
        const url = locs[next++];
        try {
          const res = await status(url);
          if (res.status !== 200) bad(url, `HTTP ${res.status}`);
          else if (!res.type.includes('text/html')) bad(url, `content-type ${res.type}`);
        } catch (error) {
          bad(url, String(error));
        }
      }
    }),
  );

  // 3. The data files, with the header the console's browser check needs.
  try {
    const res = await retry(3, sleep, () => get(at('releases.json')), (r) => r.status === 200);
    const body = (await res.json()) as { schema?: number; releases?: unknown[] };
    if (res.status !== 200 || body.schema !== 1 || !Array.isArray(body.releases)) bad('releases.json', 'not schema 1');
    if (res.headers.get('access-control-allow-origin') !== '*') bad('releases.json', 'no access-control-allow-origin: *');
  } catch (error) {
    bad('releases.json', String(error));
  }
  for (const feed of ['blog/feed.xml', 'fa/blog/feed.xml', 'zh/blog/feed.xml']) {
    try {
      const res = await status(at(feed));
      if (!/<feed\b[^>]*Atom/.test(res.body)) bad(feed, 'not an Atom feed');
    } catch (error) {
      bad(feed, String(error));
    }
  }

  // 4. The API problem types: the index and a few type pages from it.
  try {
    const index = await status(at('problems/'));
    // The index links its types relative to itself (`./csrf`), so resolve each against the page.
    const links = [
      ...new Set(
        [...index.body.matchAll(/<a href="(\.?\/?[a-z0-9-]+)"/g)]
          .map((m) => new URL(m[1], at('problems/')).pathname)
          .filter((p) => /^\/problems\/[a-z0-9-]+$/.test(p)),
      ),
    ];
    if (links.length === 0) bad('problems/', 'lists no type');
    for (const link of links.slice(0, 3)) {
      const res = await status(at(link));
      if (res.status !== 200) bad(link, `HTTP ${res.status}`);
    }
  } catch (error) {
    bad('problems/', String(error));
  }

  // 5. Every asset the home and a post load still exists (the failure a deploy race causes).
  const pagesToRead = [at(''), ...locs.filter((l) => /\/blog\/[^/]+$/.test(l)).slice(0, 1)];
  for (const url of pagesToRead) {
    try {
      const html = (await status(url)).body;
      const assets = new Set([...html.matchAll(/(?:src|href)="(\/assets\/[^"]+)"/g)].map((m) => m[1]));
      for (const asset of assets) {
        const res = await retry(3, sleep, () => get(at(asset)), (r) => r.status === 200);
        if (res.status !== 200) bad(asset, `HTTP ${res.status}, loaded by ${url}`);
      }
    } catch (error) {
      bad(url, String(error));
    }
  }

  // 6. A missing address is a real 404 with the not-found page, and the other addresses of the site reach the apex.
  try {
    const res = await get(at(`this-page-does-not-exist-${sha.slice(0, 7)}`));
    const body = await res.text();
    if (res.status !== 404) bad('a missing address', `HTTP ${res.status}, not 404`);
    else if (!/noindex/.test(body)) bad('a missing address', 'the 404 page is not noindex');
  } catch (error) {
    bad('a missing address', String(error));
  }
  const host = new URL(origin).host;
  for (const from of [`http://${host}/`, `https://www.${host}/`]) {
    try {
      const res = await get(from, { redirect: 'manual' });
      const to = res.headers.get('location');
      if (![301, 308].includes(res.status) || to !== origin) bad(from, `expected a permanent redirect to ${origin}, got ${res.status} ${to ?? ''}`);
    } catch (error) {
      bad(from, String(error));
    }
  }
  return problems;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  const origin = process.argv[2];
  const option = (name: string) => {
    const i = process.argv.indexOf(name);
    return i >= 0 ? process.argv[i + 1] : undefined;
  };
  const sha = option('--sha');
  if (!origin || !sha) throw new Error('usage: smoke-live.ts <origin> --sha <commit> [--built <builtAt>]');
  const builtAt = option('--built');
  // An empty value is a broken workflow, not a wish to skip the check.
  if (process.argv.includes('--built') && !builtAt) throw new Error('--built has no value');
  const problems = await smoke({ origin, sha, builtAt });
  if (problems.length) {
    console.error(`smoke-live failed (${problems.length}):\n  ` + problems.join('\n  '));
    process.exit(1);
  }
  console.log(`smoke-live: ${origin} serves ${sha} and every check holds`);
}
