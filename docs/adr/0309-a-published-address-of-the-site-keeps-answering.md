# ADR-0309: A published address of the site keeps answering

- **Status**: accepted
- **Date**: 2026-12-24
- **Deciders**: Mahdi Amirabdollahi

## Context

A decision record's address holds its number and title, so renaming one after it was published leaves a 404 in search
results and other people's links. Nothing in the build noticed. `/reference/`, the folder of the pages under "Reference",
has always been a 404.

The history of `main` was compared with today's records: none that reached `main` has been renamed since. Records
renumbered on a branch before their merge were never published, so their old numbers owe nobody a redirect.

Three smaller things sent search engines the wrong picture. The index of decision records was offered for indexing and
listed beside every guide, though it is written for contributors. The generated pages had no date in the sitemap. And
only Google was told about changes, through the sitemap it chooses to read.

## Decision

1. **A page that moves leaves a redirect.** `site/scripts/page-moves.ts` maps old addresses to new ones. Each gets a page
   with an instant refresh and the new address as its canonical, and no `noindex`: search engines read that as a permanent
   move. The stubs of ADR-0276 stay `noindex`, because they were never pages.
2. **The history of `main` is the list of published records.** Every push to `main` is deployed, so `check-built-site`
   reads from git every record `main` has held and fails when one has neither a page nor a redirect. It reads `main` up to
   where the checkout left it, so a branch that is behind does not fail over newer records.
3. **The index of decision records is `noindex`** and leaves the sidebar; the architecture page links it (amends ADR-0253).
4. **A generated page carries the date of its source** as `lastUpdated`; the changelog's is its newest release. In CI every
   address in the sitemap must have a date.
5. **Changed pages are announced through IndexNow** after the smoke job: only addresses whose date differs from the
   sitemap that was live before the deploy, and nothing when that one is unknown. It cannot fail a deploy.

## Consequences

- Renaming a published record needs one line in `page-moves.ts`; the build says so.
- The build needs the full history of `main` and refuses a shallow clone.
- A commit that touches a page without changing its meaning still changes its date, and announces it.
- The IndexNow key is public by design: the engines read it from the site.

## Alternatives considered

- **A committed list of published records.** Every new record would add a line at the end of the same file, a merge
  conflict for each pair of open branches, and a forgotten line would leave its record unprotected.
- **Redirects for the numbers used on branches.** Those addresses never answered.
- **Comparing with the live sitemap in the build.** Records are not in it, and a build would depend on the network.
