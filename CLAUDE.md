# Rahdar — project instructions

Cluster-wide management and observability for Apache Kafka, RabbitMQ, Apache ActiveMQ Classic and Apache ActiveMQ
Artemis. One instance, many clusters: topology, cross-node resource views, safe message operations, and
first-class request-reply tracing. Open source, Apache-2.0.

The design is explained in `docs/architecture.md`. `docs/adr/` and `openspec/specs/` are reference: they say what was
decided and why at the time, and they do not bind new work. Planned work is tracked outside this repo.

## Layout: kernel, platform, features (ADR-0069)

Rahdar is a modular monolith with the same module ids on both sides:

- **Backend** `io.github.sudoitir.rahdar`: `kernel.*` defines contracts and never imports a
  platform or feature type; `platform.*` is what features build on; `feature.*` is one module
  per capability; `system.*` is one module per broker system, for what only that system has.
  `app/RahdarFeatures` is the one list of modules. Boundaries are checked by `ModularityTest`
  (Spring Modulith) and `BoundaryRulesTest` (ArchUnit); `docs/modules/` is generated from the same model.
- **Frontend** `web/src`: `kernel/` (contract, manifest, slots, nav groups, routing
  roots, api, stream, auth, shell), `ui/` (shared presentational components),
  `features/<id>/`, `app/` (the composition root: `features.ts`, `router.ts`).
  Oxlint enforces the edges listed in `web/lint/boundaries.ts` (ADR-0074, ADR-0277).

**Where a new feature goes.** A backend module `feature/<id>/` with `package-info.java`
(`@ApplicationModule(allowedDependencies)`), an `<Id>Module` holding its
`FeatureDescriptor`, an `<Id>Feature` carrying `@FeatureModule("<id>")`, its tables in
`db/changelog/feature/<id>/` (included from the master changelog), and an
`@ApplicationModuleTest`; registered in `app/RahdarFeatures`. A frontend folder
`web/src/features/<id>/` with `feature.ts` (`defineFeature`: routes, nav, palette,
topics, slots) and `api.ts`, listed in `web/src/app/features.ts`; its id added to
`FEATURE_IDS`. Cross-feature needs are a slot or a named public export on an allowed
edge, never a reach into another module's internals.

**Runtime plugins are a different thing** (ADR-0099..0104): a third party's jar, uploaded
in Administration → Plugins and run in its own child context, class loader, schema and pool.
Their host is `kernel.plugin.internal`, their admin API
`feature/plugins`, their UI loader `web/src/kernel/plugins/`, the SDK surface
`web/src/sdk/` (published as `@rahdar/plugin-sdk` from `web/packages/plugin-sdk`),
and the author's starting point `examples/plugin-template/`. Only `@PluginApi` types
are the supported Java API. A class that JVM-wide caches may key by a plugin type gets
an eviction in `PluginClassloaderCaches`; `PluginUnloadIntegrationTest` fails with a heap dump when
one is missing.

## Stack

What Rahdar runs on today. Replace a part when a clearly better one exists, and say why in the pull request.

- **Backend**: Java 25, Spring Boot 4.2.1, Maven. Package root
  `io.github.sudoitir.rahdar`. groupId `io.github.sudoitir`.
- **Persistence**: JPA (Hibernate) entities mapped to the Liquibase-owned schema,
  `spring.jpa.hibernate.ddl-auto=validate` (ADR-0011). **Lombok** for entity /
  component boilerplate and **MapStruct** for entity↔domain↔DTO mapping (ADR-0014).
- **Database**: PostgreSQL. Schema via **Liquibase** — XML master changelog
  (`src/main/resources/db/changelog/db.changelog-master.xml`) including one changelog
  per module, with one SQL changeset file per concern under that module's `changes/`. Boot runs migrations on startup; the
  `liquibase-maven-plugin` (`just db-*`) is for humans. Postgres owns config,
  users, and audit; broker-derived tables (`subscription_snapshot`, `metric_sample`) are
  a disposable cache.
- **Java formatting**: Palantir Java Format via Spotless, applied at
  `process-sources` (every `mvn compile`) and checked at `verify`.
- **Web formatting**: Prettier (`web/.prettierrc.json`, 120 columns like the Java),
  checked by CI's frontend job (`npm run format:check`); `just fmt` applies it
  (ADR-0131).
- **Frontend**: React 19 + Vite + TypeScript + **Mantine 9** (no Tailwind, no shadcn).
  TanStack Router/Query/Virtual, `@mantine/charts`, `@xyflow/react` for the flow and routing diagrams (ADR-0268: the topology is plain React).
  Lint is Oxlint. The API types come from a tool with its own TypeScript 5, in `web/tools/openapi`.
- **Broker access**: the OpenBroker SDK (`io.github.sudoitir:openbroker-*`, released versions
  only), one `ClusterConnection` per cluster through `platform.broker`'s gateway (ADR-0203). A driver's
  own types appear only in that system's `system.<id>` module. Of the broker clients, only Kafka's types
  appear, in `system.kafka`; Jolokia, ActiveMQ and JMS types appear nowhere (`BoundaryRulesTest`). The
  Artemis driver uses Jolokia for management and Core for messages and notifications. No JMX.
- **Realtime**: SSE only. `GET /api/v1/stream`. Commands are ordinary POSTs.
- **Packaging**: one container image, run with the Compose files in `deploy/compose/` or the Helm chart in `deploy/helm/rahdar`, which `.github/ci/chart-check.sh` checks in seconds and `chart-e2e.sh` upgrades on kind. Renaming a chart value is a breaking change.

## Defaults

Code comments cite these as "non-negotiable #N", so keep the numbers. Two are fixed: every release upgrades an
existing database in place without losing data (7), and secrets, message bodies and payloads never reach a log, an
error or an audit field. The rest are the current design; change one with a
reason, everywhere it applies, never for one screen.

1. **Broker-friendly by construction.** Batched Jolokia reads (one POST per node,
   not per queue), tiered polling, a per-node rate limiter. Rahdar must never be
   the reason a broker falls over.
2. **Safe by default.** Every destructive operation takes `?dryRun=true` and returns
   the affected count without acting. Purge/delete are confirmed in the UI by pressing and holding a button (ADR-0186).
3. **Audit everything.** Every mutating call commits an `audit_event` before the broker
   call and updates it with the outcome, each in its own transaction (ADR-0078).
4. **Never trust config for HA state.** Poll `Active` on every node to learn who is
   live. Two live in a pair = split-brain = critical alert.
5. **Honest capability gating.** A feature the connected cluster cannot do is not shown, anywhere; the
   cluster's Supported features lists it with the reason and, where one exists, how to turn it on: a release to
   upgrade to, a configuration snippet, a broker plugin or the account's rights. One stored ledger per cluster
   (ADR-0258) says so, for the screen, the API and MCP alike. A missing permission, and what the broker refuses the
   connection's account (ADR-0294), stay visible and disabled with the reason; unknown is shown.
6. **Tokens, three layers.** `web/src/theme.ts` (primitive) → `web/src/theme.css`
   semantic vars (`--as-*`) → components. No raw hex or colour literals in components.
7. **Schema conventions.** Columns ordered to minimise Postgres row padding:
   8-byte-aligned types (timestamptz, bigint, double precision) first, then 4-byte
   (integer, text, jsonb, bytea, inet), then uuid and boolean last, so the PK is not
   first, on purpose. The baseline is frozen and every release upgrades the database in place, safe for a
   rolling upgrade: a change is a new changeset, expand then contract (ADR-0254). Keys, indexes, storage
   parameters and the checks are in `.claude/rules/30-database.md`. Each module owns its tables and
   its changelog under `db/changelog/<layer>/<id>/`; a cross-module foreign key follows
   an allowed dependency.
8. **Logical CSS properties** (`inline-start`, `block-end`), never `left`/`right`.
9. **State has one owner.** Server state via TanStack Query; navigable state in the
   URL; local state stays local. No global store for what a URL can hold.
10. **Every API error is a declared problem type** (ADR-0260). Add a `ProblemType` constant (slug, fixed title,
   statuses, description for an API client) to the module's `*Problems` class (`CoreProblems` for shared ones) and
   raise it with `Problems.of(type, detail)`; never build a problem from a string or `ProblemDetail.forStatus*`.
   A slug never changes or disappears (clients switch on it; `pre-registry-slugs.txt` guards it) and a title is the
   same in every response of its type; variable text goes in `detail` or a property. `ProblemCatalogueTest`
   regenerates `docs/problems.json`: commit it. The site publishes a page at each type's URI from it.
11. **The product name lives in two files.** `Branding.java` and `web/src/branding.ts`.
   Never hard-code "Rahdar" anywhere else. See ADR-0001 and ADR-0263 for why.

## Process

- **Decide, then record what would surprise a later reader.** An ADR (`docs/adr/`, next number) is for that, not for
  every change. A new one may overturn an old one; mark the old one superseded.
- **Library facts come from current docs, not memory** (`npx ctx7@latest library "<name>" "<query>"`, then `docs`).
- **Reuse before writing**: the token file, the nearest screen, the existing helper.
- **Portable shell.** Scripts and recipes run on bash 3.2 (macOS) and Linux bash, with BSD and GNU tools:
  no `mapfile`, `${v,,}`, `declare -A`, `timeout`, `sed -i` without a suffix, `grep -P` or `date -d`.
  `scripts/lib/signin.sh` also sources cleanly from zsh, so it avoids `path`, `status` and `options`.
- **Report what ran.** If you didn't run it, say so. If a test fails, show the output.

## Commands

```bash
just                 # menu of all tasks, grouped
just up / just down  # HA stack from the published image: 2 Rahdar replicas + HAProxy + Postgres (runs `just setup`: .env + version pin)
just up-single / down-single  # the one-replica compose.prod.yaml stack
just dev-up / dev-down  # full dev stack: postgres + artemis primary/backup + rahdar, built locally
just dev             # backend :8080 + vite :5173 (proxied), together
just verify          # everything CI runs: verify-api + verify-web
just fmt             # Palantir (Spotless) + Prettier + oxlint --fix
just db-status / db-sql / db-rollback [n] / db-shell

./mvnw verify                  # backend: format-check, Liquibase vs Testcontainers PG, tests
./mvnw -Pfrontend package      # full jar with the SPA baked in
```

`./mvnw verify` needs Docker (Testcontainers). The frontend build is behind the
`frontend` Maven profile so day-to-day `./mvnw test` stays fast. Compose files
live in `deploy/compose/`: `compose.prod.yaml` and `compose.ha.yaml` for operators, everything for
development, demos and tests in `deploy/compose/dev/`.

Pull requests carry the verification, as parallel, path-filtered jobs behind the one required `ci-ok` check; `main`
does not re-test. Merging is in `.claude/rules/00-workflow.md`, commit messages (which are the release notes) in
`.claude/rules/05-commits.md`, and releases in `.claude/rules/10-release.md` and the `rahdar-release` skill.

## Trademark

"Artemis" and "ActiveMQ" are Apache Software Foundation marks and name only the brokers, as nominative use
(ADR-0263). Keep the disclaimer (`NOTICE`, README, About dialog) intact.
