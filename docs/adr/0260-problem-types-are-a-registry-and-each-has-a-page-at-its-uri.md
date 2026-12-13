# ADR-0260: Problem types are a registry, and each one has a page at its URI

- **Status**: accepted
- **Date**: 2026-12-13
- **Deciders**: Mahdi Amirabdollahi

## Context

Every API error is an RFC 9457 problem whose `type` is `https://rahdar.dev/problems/<slug>` (ADR-0201). The address
answered 404 for every slug, and Search Console reported it. RFC 9457 asks for a `type` URI that leads to a
description. The slugs were also bare strings at about 170 call sites (127 conflicts alone), and some were built from
enums, so no one could list them, a duplicate went unnoticed, and the API guide documented about twenty of nearly a
hundred and eighty. Titles varied by call site, though RFC 9457 §3.1.3 says a title does not change between
occurrences of a type.

## Decision

1. **A type is declared once.** `ProblemType.define(slug, title, description, status…)` is a `public static final`
   constant in the owning module's `<Module>Problems` class (`CoreProblems` for what every module shares).
   `Problems.of(type, detail)` and `Problems.of(type, status, detail)` are the only constructors; the status must be
   one the type declares. Exceptions that carried a slug (`ConflictException`, the refusals) carry a type.
2. **Dynamic slugs are exhaustive switches.** A broker failure kind maps to a type through a `switch` with no default,
   so a new kind cannot compile without one. Framework errors map by status to the shared types.
3. **The title is fixed per type.** What varied (the system's name, a reason phrase) stays in `detail` and in
   properties such as `system`.
4. **Slugs never change.** `src/test/resources/problems/pre-registry-slugs.txt` lists every slug that existed before
   the registry, and `ProblemCatalogueTest` fails when one is missing. Clients switch on them.
5. **The catalogue is generated and committed.** `ProblemCatalogueTest` writes `docs/problems.json` (slug, title,
   statuses, description, module); CI's `git diff --exit-code` after the backend tests fails a stale copy.
6. **ArchUnit holds the shape.** A type is declared only in a static initialiser, and only `Problems` and
   `ApiExceptionHandler` build a problem document or set its `type`.
7. **Every type URI serves a page.** `prepare-docs` renders `/problems/` and `/problems/<slug>` from the catalogue.
   Type pages are `noindex, follow` and out of the sitemap, like decision records (ADR-0253): they are for a client
   that follows a URI, not for search. The index is indexable. English only; the language menu offers no
   translation. `check-built-site` fails a type without a page.

## Consequences

- An undocumented or duplicated type cannot be merged, and the catalogue cannot drift from the code.
- **A problem's `title` text changes** where a slug had several (the console shows it). The commit is marked
  breaking and lists them.
- A new module declares its types in its own `*Problems` class; the site and the guide need no edit.
- Plugins build their own problems with Spring's `ProblemDetail` and are not part of the catalogue.

## Alternatives considered

- **A hand-written catalogue page:** drifts at once.
- **Generating the catalogue by scanning source for string literals:** misses the dynamic slugs, which is a false
  guarantee.
- **One page per type, indexable:** about 180 thin pages that dilute the index for no reader.
- **Keeping per-call titles:** contradicts RFC 9457 and makes the page's title a lie for half the callers.
