## 1. The crash fix (no spec delta)

- [x] 1.1 Read a node whose broker reported its management address, with `BrokerNodeEntityTest` as the regression test (committed as `fix(clusters): read a node whose broker reported its management address`)

## 2. Decisions and specs

- [x] 2.1 Write the OpenSpec change `136-console-errors-reach-the-server` (proposal, design, the `diagnostics` delta, tasks)
- [x] 2.2 Write ADR-0271 "Console errors are reported to the server log": the channel, the bounds and rate limit, no audit (and why "audit everything" is about mutations), source maps that are kept but never served, the decoder choice. Renumber if another change takes 0271 first
- [x] 2.3 Run `openspec validate 136-console-errors-reach-the-server --strict` and commit the change and the ADR (`docs(diagnostics): …`)

## 3. Server endpoint

- [x] 3.1 Test first: `ConsoleErrorControllerTest` (MockMvc, `feature/diagnostics/web`), with a list appender on `rahdar.console`:
  - 202 and one `WARN` line with route, message, user id (not the username), builds, `Firefox 140` from a Firefox `User-Agent`, replica id and the MDC fields;
  - the query and fragment dropped from `route`;
  - `Authorization: Bearer abc.def.ghi` in the message logged as `[redacted]`;
  - an unknown member (`formValues`) not logged;
  - a message with `\n` and `\r` gives one message line, and every later line starts with `    at `;
  - more than 50 frames cut to 50, a 600-character frame cut to 500, a 2 000-character message cut to 1 000;
  - the stale-tab note when `clientBuild` differs from the server's, none when either is unknown;
  - 401 without a principal, 403 `csrf` without the token, 400 `validation` for a missing `message` or an unknown `kind`;
  - 413 `console-error-too-large` for a 40 KB body with a `Content-Length` and for a chunked one;
  - the 11th report from one session in a window answers 429 `console-error-rate-limited` with `Retry-After`; the 121st on the replica from distinct sessions too; nothing logged for either;
  - the summary tick logs `Dropped <N> console error reports in the last minute (rate limit)` once, and nothing in a minute with no drops (drive the limiter with a fixed `Clock`);
  - no `audit_event` written.
- [x] 3.2 Add `DiagnosticsProblems` (`console-error-rate-limited` 429, `console-error-too-large` 413), `ConsoleErrorReport`, `ConsoleErrorReports` (parse, sanitise, frame grammar, browser parser, line builder), `ConsoleErrorLimiter` (Caffeine per-session windows, the replica window, the dropped counter and its `@Scheduled` summary), `ConsoleErrorLog` (the `rahdar.console` logger, MDC fields, `SecretRedactor`) and the controller handler with the bounded body read. Add `kernel.replica` to the module's allowed dependencies if `ModularityTest` asks
- [x] 3.3 Confirm with `ctx7` that Boot's structured JSON and the OpenTelemetry logback appender carry MDC entries; if one does not, add the fields through its customiser
- [x] 3.4 Run `ProblemCatalogueTest` to regenerate `docs/problems.json`, and commit it
- [x] 3.5 Check: `./mvnw -Dtest='ConsoleErrorControllerTest,ProblemCatalogueTest' test`

## 4. Source maps

- [x] 4.1 `web/vite.config.ts`: `build.sourcemap: 'hidden'` and the local `moveSourceMaps` plugin (`closeBundle`, build only) moving every `dist/**/*.map` to `web/sourcemaps/`; add `sourcemaps/` to `web/.gitignore` and `web/sourcemaps/` to `.gitignore`. Confirm after `npm run build` that `dist/` holds no `.map` and no file contains `sourceMappingURL`, and that `npm run check:bundle` passes unchanged
- [x] 4.2 `pom.xml` `frontend` profile: the `copy-sourcemaps` execution to `console-sourcemaps/`, and `**/*.map` excluded from `copy-frontend`. `Dockerfile`: `COPY --from=web /web/sourcemaps/ ./src/main/resources/console-sourcemaps/`
- [x] 4.3 Look for a small maintained Java source map v3 library with `ctx7`; use it if it has no transitive dependencies, else write `SourceMapV3` (Base64 VLQ, `mappings`, `sources`, `names`). Record the outcome in ADR-0271
- [x] 4.4 `ConsoleStacks`: the origin and `/assets/<name>.js` rule, the classpath lookup, the lazy Caffeine cache (64 MB by weight, 30 minutes after access), the source path cleanup and the three `[not mapped: …]` reasons; the controller maps before it logs
- [x] 4.5 Tests: `ConsoleStacksTest` against a small real Vite map fixture (built once from a two-file source and committed under `src/test/resources/console-sourcemaps/assets/`): a V8 frame and a Firefox frame mapped to `src/…` with line, column and name; a frame of an unknown hashed file gives `[not mapped: another build]`; another origin and a plugin remote left as received; a position before the first segment gives `[not mapped: no mapping at this position]`; a broken map gives `[not mapped: unreadable map]`; a `../` name is never resolved. In `ConsoleErrorControllerTest`, `GET /assets/fixture.js.map` and `GET /console-sourcemaps/assets/fixture.js.map` are 404
- [x] 4.6 Check: `./mvnw -Dtest='ConsoleStacksTest,ConsoleErrorControllerTest' test`

## 5. Web reporter

- [x] 5.1 Test first: `web/src/kernel/errors/report.test.ts` with a stubbed `fetch`:
  - a window `error`, an `unhandledrejection` and `reportConsoleError('ROUTE', …)` each send one report with the declared fields only, `keepalive`, the CSRF header and `route` without query or hash;
  - `ApiError`, `OperationHeldError`, an `AbortError`, a `ResizeObserver loop …` message and an `error` event without an error object send nothing;
  - nothing is sent while `location.pathname` is `/login`;
  - one error object passed twice sends once;
  - 40 occurrences in one window send one report, then `pagehide` sends one with `repeats: 39`; an occurrence after the 5-minute window (fake timers) carries the count;
  - 30 distinct errors send 25;
  - after a 401, a 403 or a 429 nothing more is sent; a rejected `fetch` and a 413 are swallowed and never retried; an error thrown inside the reporter is not reported;
  - `installConsoleErrorReporter` called twice adds one listener of each kind.
- [x] 5.2 Write `kernel/errors/report.ts` (`installConsoleErrorReporter`, `reportConsoleError`) as in the design
- [x] 5.3 Wire it: `main.tsx` installs it with `clientBuild` from the cached manifest's `productVersion` and passes `onUncaughtError` to `createRoot` (reporting, then `console.error`); `RouteError.tsx` reports in an effect
- [x] 5.4 Extend `web/src/kernel/shell/RouteError.test.tsx`: a route error is reported once, including under a re-render; an `ApiError` is not reported; the rendered output is unchanged
- [x] 5.5 Check: `npx vitest run src/kernel/errors/report.test.ts src/kernel/shell/RouteError.test.tsx` and `npx eslint` on the changed files

## 6. Generated types and docs

- [x] 6.1 Regenerate `web/src/kernel/api/schema.d.ts` (the new endpoint, and the enum value added by the crash fix)
- [x] 6.2 `site/src/guide/diagnostics.md`: a section "Errors in the console": what is logged and what never is (no query, no username, no form or message content; messages as the browser wrote them, redacted), where to find it (logger `rahdar.console`, the support bundle's logs, the OpenTelemetry export), the limits (32 KB, 10 a minute per session, 120 per replica, doubled with two replicas), the dropped-report line, and that source maps ship inside the image and are never served. Cross-link it from `site/src/guide/observability.md`
- [x] 6.3 Narrow checks: `./mvnw -Dtest='BrokerNodeEntityTest,ConsoleErrorControllerTest,ConsoleStacksTest,ProblemCatalogueTest' test`, the vitest files above, `npm run lint` on the changed files
- [x] 6.4 Manual end-to-end check on a private compose project and port (not `rahdar-dev`), after `df -h / /tmp`: throw from the devtools console and trigger an unhandled rejection; see one `rahdar.console` line each with a mapped stack and no query string; post 11 reports quickly and see the 429; `/assets/*.map` is 404; measure the image growth from the maps for the PR; take the stack down

## 7. Finish

- [x] 7.1 Privacy grep of the diff and commit messages; archive the change (`openspec archive 136-console-errors-reach-the-server`), merging the delta into `openspec/specs/diagnostics/spec.md`
- [x] 7.2 Rebase on `main`, open the PR (flows run, image growth, decoder choice), have a `reviewer` review it, fix blocking findings, merge once `ci-ok` is green and Sonar shows no new bug or vulnerability, then clean up the worktree and branches
