## Why

Every API error carries a stable `type` URI, `https://rahdar.dev/problems/<slug>`, and none of those addresses
resolved: RFC 9457 asks a type URI to lead to a description, and Search Console reports `/problems/` as a 404. The
slugs were also bare strings at about 170 call sites, so no one could list them, document them or notice a
duplicate.

The documentation site had two more gaps. A deploy replaces every hashed script chunk, so a tab, a cached page or a
CDN edge that still held the previous build rendered the site's 404 over a page that exists. And nothing checked the
built site (links in the head, the sitemap, hreflang, feeds) or the live site after a deploy.

## What Changes

- **BREAKING (API text):** every problem type is declared once as a `ProblemType` (slug, title, the statuses it
  answers with, a description). A problem's `title` is now fixed per type, as RFC 9457 asks; where a slug carried
  several titles, one is chosen and the variable part stays in `detail` and properties. Slugs do not change.
- A test writes `docs/problems.json` from the declared types, CI fails a stale copy, and a guard test fails when a
  slug that existed before the registry disappears.
- ArchUnit rules: a type is declared only in a static initialiser, and only `Problems` and the shared handler build a
  problem document.
- The docs site renders `/problems/` and one page per type at its type URI (type pages are `noindex`; the index is
  indexable and English only).
- The site keeps the previous deploys' hashed assets for 7 days, and a page that exists but rendered "not found" is
  reloaded once.
- CI checks the built site (every reference resolves, one canonical equal to the page's own address, hreflang is
  reciprocal, the sitemap holds exactly the indexable pages, feeds, `releases.json`, `build.json`), and a smoke job
  after each deploy checks the live site.

## Capabilities

### Modified Capabilities
- `public-api`: problem types are declared once, documented, and dereferenceable.
