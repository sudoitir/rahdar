# ADR-0276: Every indexable page has a Markdown copy for agents

- **Status**: accepted
- **Date**: 2026-12-21
- **Deciders**: Mahdi Amirabdollahi

## Context

Assistants and AI search read documentation as text. A rendered VitePress page gives them navigation, scripts and
markup around the prose, and a reader who pastes a page into an assistant copies the same noise. The llms.txt
convention (llmstxt.org) answers this: a Markdown copy of a page at its own address with `.md` appended, and an index
at `/llms.txt`. The site is static hosting. It builds with no package beyond VitePress and loads nothing from another
origin, and a blog page's policy allows only same-origin requests ([ADR-0247](0247-the-site-has-a-blog-with-an-atom-feed-and-no-third-party-origins.md),
[ADR-0256](0256-blog-pages-carry-a-content-security-policy.md)).

Search Console also reported 404s for `/fa/reference/...` and `/zh/reference/...`. The reference tree and the API
problem types exist in English only, and an old language switcher linked them in every language
([ADR-0253](0253-the-site-is-indexed-on-purpose-in-three-languages.md)).

## Decision

1. **Every page that asks to be indexed has a Markdown copy** at its source path: `/guide/kafka.md`,
   `/fa/blog/<post>.md`, `/guide/index.md` for an index page. The home pages and the blog indexes, which are a layout
   and a Vue list, and every `noindex` page have none. `config.ts` writes the copies at the end of the build, from the
   Markdown source, with `scripts/agent-markdown.ts` (pure, with its tests): the title, a `Source:` line with the
   canonical address, a post's `Published:` date, then the body without frontmatter or heading anchors, containers and
   components left as written, and every root-relative link or image made absolute. A `## References` list at the end
   names each distinct absolute link of the page, so a copied page carries its sources.
2. **The head names the copy** with `<link rel="alternate" type="text/markdown">` on exactly those pages.
3. **`/llms.txt` and `/llms-full.txt`.** `/llms.txt` (and `/fa/llms.txt`, `/zh/llms.txt`) holds the name, the home
   page's own description, three lines already stated on the site (the minimum release of each system from the supported
   versions page, the licence, the Quickstart), then Guide, Blog (newest first) and Reference sections of links to the
   copies with each page's description, and an Optional section linking the other languages. `/llms-full.txt` joins the
   English guide and blog copies. Nothing is written that a page does not already say. `robots.txt` keeps `Allow: /`
   for every agent and carries a comment pointing to `/llms.txt`, since it has no standard field for it.
4. **A Copy page control** on every page that has a copy: it fetches the same-origin copy and writes it to the clipboard,
   and "View as Markdown" links to it. It is English, Persian and Chinese like the rest of the theme, announces its
   result in an `aria-live` region, and uses the theme's own variables. It needs no icon library and, being
   same-origin, works under a blog page's policy.
5. **English-only pages answer in every language.** For each page of the reference tree and the problem types the build
   writes `fa/<path>.html` and `zh/<path>.html`: a stub that refreshes to the English page, names it canonical, is
   `noindex` and carries a plain link. Stubs are not in the sitemap and are not translations, so hreflang ignores them.
   `ENGLISH_ONLY` moves to `theme/englishOnly.ts` so the language menu, the build and the checks share one pattern.
6. **`check-built-site` demands all of it**: a copy and its head link for every indexable page and for no other, a copy
   that starts with its title, names its source and has no root-relative link, an `llms.txt` per language whose
   links resolve, `llms-full.txt`, and a valid stub for every English-only page in each other language. Each rule has a
   unit that shows it failing.

## Consequences

- An assistant, a crawler or a reader can take a page as clean Markdown with its sources, from a stable address.
- The build writes a few hundred more files. Copies are produced from the source in the same pass as the feeds, so
  they cannot drift from the page.
- The Markdown a page is built from is now part of its public surface: a Vue component that carries prose appears
  in the copy as its tag. Such a page should put its prose in Markdown.
- A stub is an HTML redirect, not an HTTP one, because static hosting offers none. Search engines treat the canonical
  and the instant refresh as a move, and the 404s stop.
- A copy served as `text/markdown` may be downloaded rather than shown by a browser; the Copy page control is the
  reader's route to it.

## Alternatives considered

- **`/llms.txt` only, no per-page copies.** Gives an agent a list of pages it can only read as HTML.
- **A package that generates it.** Rejected: the build takes no new dependency, and the transform is a small pure
  function that is tested here.
- **Fetch the copy from a service.** Rejected: nothing is loaded from another origin.
- **Translate the reference tree.** Out of scope; it is generated from the repository's English documents.
- **Redirect rules for the old addresses.** Static hosting has none; a stub is the one tool it offers.
