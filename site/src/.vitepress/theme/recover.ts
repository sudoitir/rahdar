/**
 * What to do when VitePress shows its not-found page (ADR-0259). Pure, so it is tested without a browser.
 *
 * A deploy replaces the whole site, and the hashed script chunks of the previous build go with it. A tab that was
 * open, a page the browser cached, or an HTML copy a CDN edge still holds (GitHub Pages sends max-age=600) then asks
 * for a chunk that is gone. VitePress retries once against `/hashmap.json`, which can be just as stale, and when
 * that fails it quietly renders its 404 over a page that exists. A page that is in the page-to-hash map exists:
 * one reload fetches the current HTML and chunks. The reload is limited to one a minute per address, so a page
 * that really cannot load never loops (5e22fe82 fixed the same trap for the blog).
 */
export type Recovery = { reload: true } | { replace: string } | null;

/** How long one address is left alone after a reload. */
export const RELOAD_WINDOW_MS = 60_000;

/** The language trees that hold only the guide and the blog: the reference and the API problem types are English. */
const ENGLISH_ONLY_UNDER_LOCALE = /^\/(?:fa|zh)\/((?:reference|problems)(?:\/.*)?)$/;

/** VitePress's key for a path in `__VP_HASH_MAP__`: `/fa/blog/x` is `fa_blog_x.md`, `/` is `index.md`. */
export function hashKey(pathname: string): string {
  let decoded = pathname;
  try {
    decoded = decodeURI(pathname);
  } catch {
    // An address that is not valid UTF-8 is looked up as written.
  }
  // VitePress lowercases the path it looks up, and the map's keys are lowercase.
  const path = decoded.replace(/\.html$/, '').replace(/^\//, '').toLowerCase();
  const page = path === '' || path.endsWith('/') ? path + 'index' : path;
  return page.replace(/\//g, '_') + '.md';
}

export function decide(input: {
  pathname: string;
  hashMap: Record<string, string> | undefined;
  now: number;
  /** When this address was last reloaded in this tab, if it was. */
  lastReload?: number;
}): Recovery {
  const { pathname, hashMap, now, lastReload } = input;
  if (hashMap && Object.prototype.hasOwnProperty.call(hashMap, hashKey(pathname))) {
    return lastReload !== undefined && now - lastReload < RELOAD_WINDOW_MS ? null : { reload: true };
  }
  // Only a reader is sent on: a crawler still gets the 404 the server answers for an address that is not a page.
  const english = ENGLISH_ONLY_UNDER_LOCALE.exec(pathname);
  return english ? { replace: '/' + english[1] } : null;
}
