# ADR-0253: The site is indexed on purpose, in three languages

- **Status**: accepted
- **Date**: 2026-12-07
- **Deciders**: Mahdi Amirabdollahi

## Context

Search Console's coverage report for rahdar.dev (2026-12-07) shows 61 pages indexed and 397 not. 256 are
"Discovered, currently not indexed": 171 per-release changelog pages and 65 decision records among them. 11 return
404, all of them Persian or Chinese guide pages that the Persian and Chinese sidebars once linked and that never
existed. The pages themselves gave a crawler little to tell them apart:

- every changelog page had the title "Rahdar" and the site's own description, so a crawler saw 171 copies of one page;
- no page named its canonical address, and no page said which of its translations was which (no `hreflang`);
- the Open Graph tags were the same on every page (site name and image), and there was no structured data;
- the Persian and Chinese sites had two pages each and sent readers to English for everything else, and the blog was
  English only ([ADR-0247](0247-the-site-has-a-blog-with-an-atom-feed-and-no-third-party-origins.md));
- a guide page's title was its sidebar label ("Flow | Rahdar"), which says nothing to someone searching, and 15 of 25
  descriptions were longer than a result shows; the home's title ended in "| Rahdar" twice.

## Decision

1. **Every page states its own metadata.** `config.ts` builds the head of every page from its frontmatter: an
   absolute `canonical` (the address that answers 200), `og:title`, `og:description`, `og:url`, `og:image` (a
   post's `image`, else the site's), `og:locale` with its alternates, the Twitter equivalents, and the feed of the
   page's own language. A guide page may carry `seoTitle`, the whole `<title>` a search result shows, while `title`
   stays the short sidebar label.
2. **Translations name each other.** A page that exists in more than one language links each version with
   `hreflang` (`en`, `fa`, `zh-Hans`, plus `x-default` for English), in the head and in the sitemap. Only versions
   that exist are named, so an alternate never points at a 404.
3. **Structured data, inline.** JSON-LD in the page itself, from no other origin: `WebSite` and `SoftwareApplication`
   on the homes, `TechArticle` and `BreadcrumbList` on guide pages, `BlogPosting` and `BreadcrumbList` on posts.
4. **Records are read, not ranked.** One page per release (`reference/changelog/<version>`) and per decision record
   (`reference/adr/<NNNN-…>`) is `noindex, follow` and absent from the sitemap. Both indexes stay indexable. Every
   generated reference page still gets its own title and description from `prepare-docs.ts`, so even an unindexed
   page is not a duplicate.
5. **Three languages, every page.** The whole guide and every blog post exist in English, Persian and Chinese, and
   each language's blog has its own index and Atom feed (`/fa/blog/feed.xml`, `/zh/blog/feed.xml`). This supersedes
   "in English only" in decision 1 of ADR-0247; the rest of ADR-0247 stands. A translated heading keeps the English
   anchor (`{#id}`), so a link with a fragment works in every language. The reference stays English.
6. **The build enforces it.** `scripts/check-locales.ts` runs in `npm run build` and fails when an English guide
   page or post has no Persian or Chinese counterpart, when a page lacks a title or a description of a length a
   result shows whole, when a translated page links the English guide, when a translated heading has no anchor, or
   when a post or translated page contains an em dash, an en dash or a middle dot. `check-home.ts` checks the
   origins of every language's posts.
7. **A post ends with one invitation.** The layout closes every post with the same short box in the post's language:
   run Rahdar from the quickstart, and star the repository if the post helped. It is a plain link; no badge, counter
   or script from another origin.

## Consequences

- A change to an English guide page is a change to three pages. The build says when a counterpart is missing but
  not when it is stale, so a reviewer of a guide change asks for the translations in the same pull request.
- Search engines can tell the guide, the posts and their translations apart, and spend their crawl on them instead
  of on 236 release and decision pages. A release or a decision is still one link away from an indexed index page.
- The JSON-LD and the head are built in one function in `config.ts`; a new kind of page gets its type there.
- Changing what a page says in a search result is a frontmatter edit.

## Alternatives considered

- **Leave the reference pages indexable with better titles.** Rejected: hundreds of short, similar pages are what
  kept the guide waiting in "Discovered, not indexed".
- **Machine translation at build time, or a translation service.** Rejected: it brings a third-party origin and reads
  as translated. The pages are written for native readers and reviewed by language.
- **Translate a core set of pages and link English for the rest.** Rejected: that is what left the 404s behind, and
  a reader who changes language mid-guide leaves.
- **A sitemap and head plugin.** Rejected: VitePress already writes the sitemap with `hreflang`; the rest is one
  function and no dependency.
