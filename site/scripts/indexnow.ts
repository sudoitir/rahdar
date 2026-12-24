/**
 * Tells the search engines that take part in IndexNow (Bing and others, not Google) which pages changed (ADR-0309).
 * Run by pages.yml after the smoke job:
 *
 *   node indexnow.ts https://rahdar.dev/ --previous previous-sitemap.xml [--dry-run]
 *
 * `--previous` is the sitemap that was live before this deploy. Only an address whose `lastmod` is new or different is
 * sent, and nothing when the previous sitemap is not known: sending every page every day is what gets a site ignored.
 * Whatever goes wrong is printed and the exit code stays 0, because the deploy is already done.
 */
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

/** Public by design: the engines read it back from `/<key>.txt` (src/public/) to see that the site sent the list. */
export const KEY = '6b71092f60a1fe939346e1f57e4c23d6';
export const ENDPOINT = 'https://api.indexnow.org/indexnow';
/** The protocol's limit for one request. */
const MOST = 10_000;

const decode = (s: string): string => s.replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&amp;/g, '&');

/** Each address of a sitemap with its `lastmod`, or an empty string when it has none. */
export function lastmods(xml: string): Map<string, string> {
  const out = new Map<string, string>();
  for (const [, url] of xml.matchAll(/<url>([\s\S]*?)<\/url>/g)) {
    const loc = /<loc>([^<]+)<\/loc>/.exec(url)?.[1];
    if (loc) out.set(decode(loc.trim()), /<lastmod>([^<]+)<\/lastmod>/.exec(url)?.[1].trim() ?? '');
  }
  return out;
}

/** The addresses of this site that are new, or whose `lastmod` is not the one published before. */
export function changedUrls(previous: string, current: string, origin: string): string[] {
  const before = lastmods(previous);
  if (before.size === 0) return [];
  return [...lastmods(current)]
    .filter(([url, date]) => date !== '' && date !== before.get(url) && url.startsWith(origin))
    .map(([url]) => url)
    .slice(0, MOST);
}

export type Fetch = (url: string, init?: RequestInit) => Promise<Response>;

/** Sends the changed addresses and says what happened. Never throws. */
export async function submit(options: { origin: string; previous: string; fetch?: Fetch; dryRun?: boolean }): Promise<string> {
  const { origin, previous } = options;
  const get: Fetch = options.fetch ?? ((url, init) => fetch(url, init));
  const signal = () => AbortSignal.timeout(30_000);
  try {
    const live = await get(new URL('sitemap.xml', origin).href, { signal: signal() });
    if (!live.ok) return `nothing sent: sitemap.xml answered HTTP ${live.status}`;
    const urlList = changedUrls(previous, await live.text(), origin);
    if (urlList.length === 0) return 'nothing sent: no page changed, or the previous sitemap is not known';
    const list = urlList.map((u) => '\n  ' + u).join('');
    if (options.dryRun) return `would send ${urlList.length}:${list}`;
    const res = await get(ENDPOINT, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json; charset=utf-8' },
      body: JSON.stringify({ host: new URL(origin).host, key: KEY, keyLocation: `${origin}${KEY}.txt`, urlList }),
      signal: signal(),
    });
    return res.ok ? `sent ${urlList.length}, HTTP ${res.status}:${list}` : `refused with HTTP ${res.status}, ${urlList.length} not sent:${list}`;
  } catch (error) {
    return `nothing sent: ${String(error)}`;
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [origin, ...rest] = process.argv.slice(2);
  const at = rest.indexOf('--previous');
  let previous = '';
  try {
    previous = readFileSync(rest[at + 1], 'utf8');
  } catch {
    // The previous sitemap could not be saved: `changedUrls` then sends nothing.
  }
  console.log('indexnow: ' + (await submit({ origin, previous, dryRun: rest.includes('--dry-run') })));
}
