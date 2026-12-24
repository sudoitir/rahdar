# The documentation site (rahdar.dev)

VitePress, deployed by `pages.yml` (ADR-0061, ADR-0253, ADR-0259). Every guide page and blog post exists in en, fa and zh
(`scripts/check-locales.ts`); the reference tree, the API problem types and `privacy.md` are English only.

- **Generated, never committed** (`.gitignore`): `src/reference/`, `src/problems/` (from `docs/problems.json`, written by the
  backend's `ProblemCatalogueTest`), `src/public/releases.json`, `build.json`, `img/`, `brand/`. Run `npm run prepare-docs` first.
- **`npm run build` is the gate** (the PR's `site` job and the deploy): script tests, `check-home`, `check-locales`,
  `vitepress build`, `check-built-origins` (blog loads nothing foreign), `check-built-site` (every reference resolves, one
  canonical, hreflang reciprocal, sitemap = the pages that are not `noindex`, feeds and data files). A new page kind joins
  `NOINDEX` in `config.ts` only if it should stay out of search; a new language-only tree joins `ENGLISH_ONLY` in
  `theme/englishOnly.ts`, which also writes their redirect stubs under `fa/` and `zh/` (ADR-0276).
- **A published address keeps answering** (ADR-0309): a page that moves gets a line in `scripts/page-moves.ts`. The build reads
  from the history of `main` which decision records were published, and fails when one is gone without a redirect.
- **`privacy.md` states facts about the theme** (storage keys, requests to other origins). Change it with them.
- **A post with a future `date` (UTC) is scheduled**: no page, list, feed, sitemap or copy names it until that day's `pages.yml` run (`scripts/schedule.ts`).
  `npm run build` builds all posts, then today's; `SITE_TODAY=2026-12-29` or `all` sets the day. Never link to a post that comes out later.
- **After a deploy** the `smoke` job runs `scripts/smoke-live.ts` against the live site. Hashed assets of the last 7 days are
  carried forward (`scripts/keep-assets.ts`); `theme/recover.ts` reloads once a page that exists but rendered "not found".
  Then `scripts/indexnow.ts` sends the addresses whose `lastmod` changed; it never fails the run.
- Rules are pure modules with `node --test` units beside them (`built-site.ts`, `recover.ts`, `keep-assets.ts`); prove a new rule fails.
- Every indexable page also has a Markdown copy at `<path>.md`, plus `llms.txt` and `llms-full.txt` (`scripts/agent-markdown.ts`, ADR-0276).
- **Persian posts are written, not translated**: take the facts from the English post and tell them as an engineer tells colleagues. Open with a
  situation or a fact; uneven sentences; no staged hook, "not X but Y", group of three or closing moral. Written verb forms («می‌شود», «را»).
  Everyday words in Persian letters (کافکا، تاپیک، پارتیشن، آفست، بروکر); product names, consumer group, commit, lag, dead letter queue in Latin.
  No calques («ردپای audit», «عملیات مخرب»). Titles use the words people type. Heading count, anchors, commands, numbers and limits match English.
- Posts and translated pages: no em dash, en dash or middle dot. A blog post loads nothing from another origin (ADR-0256).
