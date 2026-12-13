# ADR-0259: The site survives its own deploys and is checked before and after each

- **Status**: accepted
- **Date**: 2026-12-13
- **Deciders**: Mahdi Amirabdollahi

## Context

On 2026-12-13 a reader reported a 404 on a blog page that answers 200 and renders in a fresh browser. The cause is
the deploy, not the page. GitHub Pages replaces the whole artifact, so the hashed script chunks of the previous
build disappear (there were seven deploys on 2026-12-12). Pages serves HTML and `hashmap.json` with
`max-age=600` through a CDN, so an open tab, a cached page or an edge copy can still ask for a chunk that is gone.
VitePress retries once against `/hashmap.json`, which can be equally stale, and then renders its not-found page over
a page that exists.

Nothing guarded the rest of the site either. VitePress fails a build on a dead link in Markdown, but not on the
canonical, hreflang, Open Graph, feed or sitemap addresses the theme and the head add. ADR-0253's rules (one
canonical, translations that name each other, noindex pages out of the sitemap) held only because they were checked
by hand. Nothing looked at the live site after a deploy.

## Decision

1. **Assets of the last seven days ride along.** After each build, `keep-assets.ts` copies the hashed files of earlier
   builds into `dist/assets/` and forgets any not seen for seven days. The history lives in the Actions cache
   (`pages.yml`); the daily run keeps it alive. HTML, `hashmap.json`, the sitemap and the feeds are never kept: they
   always name the newest build, and a hashed name cannot collide with another.
2. **A page that exists but rendered not found is reloaded once.** `recover.ts` decides from `__VP_HASH_MAP__`: if
   the address is a page of the site, reload, at most once a minute per address in a tab, so a page that cannot load
   never loops. An address that is not a page is a 404 and stays one. A translated address of an English-only
   section (`/fa/reference/…`, `/zh/problems/…`) sends a reader to the page itself; a crawler still gets the 404
   the server answers.
3. **The built site is checked before it ships.** `check-built-site` runs in `npm run build`, so in the pull
   request's `site` job and in `pages.yml`: every reference resolves under GitHub Pages' rules; each indexable page
   has one canonical equal to its own address, one `h1`, a title and description of a length a result shows (Latin
   script only), and JSON-LD that parses; translations link each other back; the sitemap holds exactly the pages
   that do not say `noindex`; the feeds, `releases.json` and `build.json` have their shape; the 404 page is
   `noindex`.
4. **The live site is checked after each deploy.** `smoke-live.ts` waits until `/build.json` names the commit, then
   checks that every sitemap address answers 200, the data files and feeds are served (`releases.json` with its CORS
   header), the assets the home and a post load exist, a missing address is a real 404 with the noindex page, and the
   http and www addresses redirect to the apex. It is a job after `deploy`, so a red run is a deploy to look at; it
   does not gate a pull request.
5. **No `x/index.html` stubs for trailing slashes.** `/x/` is a 404 on Pages, and the browser recovers it; a stub would
   sit beside the blog's image folders and fail the blog's Content-Security-Policy check.

## Consequences

- A deploy no longer breaks an open tab or a cached page for a week, at the cost of up to 50 MB of old assets in the
  site (past that the oldest go first; retention never fails a deploy). `assets/` is walked recursively, because
  VitePress puts most chunks in `assets/chunks/`.
- A reference the theme adds that does not resolve fails the build instead of shipping.
- The cache is best effort: if it is lost, the next deploy keeps nothing older, and decision 2 still recovers.
- The smoke job needs the network and the CDN; a retry loop covers propagation, and a persistent failure is the signal.

## Alternatives considered

- **Reload on every failed chunk:** hides the cause and loops when the page cannot load.
- **A service worker:** a second cache to get wrong, for a documentation site.
- **Deploying to a host with immutable assets:** a larger change for the same effect as keeping the files.
- **Smoke tests as a required pull-request check:** they test production, which a pull request has not changed.
