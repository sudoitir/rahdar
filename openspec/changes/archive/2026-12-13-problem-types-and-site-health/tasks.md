## 1. Problem-type registry

- [x] 1.1 `ProblemType`, `CoreProblems`, `Problems.of(type, ...)`; exceptions take a type
- [x] 1.2 A `<Module>Problems` per module; every call site uses a type; broker kinds by exhaustive switch
- [x] 1.3 `ProblemCatalogueTest` writes `docs/problems.json` and guards the pre-registry slugs
- [x] 1.4 ArchUnit rules in `BoundaryRulesTest`

## 2. Documentation site

- [x] 2.1 `prepare-docs` renders `/problems/` and a page per type; `NOINDEX`, sidebar and language menu updated
- [x] 2.2 `recover.ts`: reload once for a page that exists, redirect translated English-only addresses
- [x] 2.3 `keep-assets.ts` and the cache steps in `pages.yml`
- [x] 2.4 Blog index search titles; API guide links the catalogue (en, fa, zh)

## 3. CI

- [x] 3.1 `check-built-site` in `npm run build` (ci.yml `site` job and `pages.yml`)
- [x] 3.2 `smoke` job after the deploy (`smoke-live.ts`)
- [x] 3.3 ci.yml filter for `*Problems.java`; diff step names the new snapshot

## 4. Records

- [x] 4.1 ADR-0259, ADR-0260 and the ADR index
- [x] 4.2 Archive this change
