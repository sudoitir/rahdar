## Context

- `web/src/kernel/shell/RouteError.tsx` renders a route's failure and keeps it in the browser. `window` `error` and `unhandledrejection` are not listened to anywhere, and `main.tsx` calls `createRoot` with no error options.
- `feature/diagnostics` already owns `DiagnosticsController` (`GET /api/v1/diagnostics/summary` for any signed-in user, the admin bundle calls) and `LogRingBuffer`, the Logback appender whose last 5 000 redacted lines feed the support bundle (ADR-0146).
- `kernel.core.SecretRedactor` masks credentials; `RedactingLogging` masks `%m` and the stack words, and `RedactingJsonMembers` masks the string members of Boot's structured JSON (ADR-0133).
- `kernel.replica.ReplicaRegistry.id()` names the replica; `kernel.plugin.RahdarVersion.current()` gives the running CalVer, empty for a nightly or local build. The manifest (`GET /api/v1/manifest`) carries the same value as `productVersion`, read once per page load.
- The CSRF token is the `XSRF-TOKEN` cookie sent back as `X-XSRF-TOKEN` (`kernel/api/request.ts`, `csrfToken()`); a missing token is the `csrf` problem (403); no session is `unauthenticated` (401).
- The image is built by the `Dockerfile`, which builds `web/dist` in its own stage and copies it to `src/main/resources/static/` without the `frontend` profile. The `frontend` profile (CI, local jars) copies `web/dist` to `static/` in `copy-frontend`. **Both paths must keep maps out of `static/`**, which is why the maps leave `dist/` during the Vite build rather than in one of the two copies.
- Caffeine is a dependency already (`pom.xml`).

## API contract

`POST /api/v1/diagnostics/console-errors`, in `feature/diagnostics/web/DiagnosticsController`.

- **Who**: any signed-in user, by session or API token. No permission beyond being signed in. Spring Security's default CSRF check applies (a browser session must send `X-XSRF-TOKEN`).
- **Request**: `Content-Type: application/json`, at most 32 768 bytes.

  ```json
  {
    "kind": "ROUTE",
    "message": "TypeError: x is undefined",
    "stack": "TypeError: x is undefined\n    at Ab (https://rahdar.example/assets/index-3f9c1a.js:1:48213)\n…",
    "route": "/clusters/0193…/queues",
    "clientBuild": "2026.12.8",
    "occurredAt": "2026-12-19T14:03:11.402Z",
    "repeats": 3
  }
  ```

  | Field | Type | Required | Rule |
  | --- | --- | --- | --- |
  | `kind` | enum `ROUTE`, `UNCAUGHT`, `REJECTION` | yes | an unknown value is `validation` (400) |
  | `message` | string | yes | cut to 1 000 characters |
  | `stack` | string or null | no | at most 50 frames, each cut to 500 characters |
  | `route` | string or null | no | a path only; anything from the first `?` or `#` is dropped; cut to 512 |
  | `clientBuild` | string or null | no | the manifest's `productVersion` at page load; cut to 64 |
  | `occurredAt` | ISO-8601 instant or null | no | the browser's clock; logged as given |
  | `repeats` | integer or null | no | clamped to 0..10 000; null is 0 |

  Unknown members are ignored and never logged. The browser sends no user agent; the server reads the `User-Agent` header (cut to 256).
- **Response**: `202 Accepted` with no body. The server answers as soon as the line is written; mapping runs before the write and is bounded (see source maps).
- **Refusals** (each a declared problem, `application/problem+json`):

  | Status | Slug | Title | When |
  | --- | --- | --- | --- |
  | 401 | `unauthenticated` (existing) | | no session or token |
  | 403 | `csrf` (existing) | | a session request without a valid CSRF token |
  | 400 | `validation` (existing) | | missing `kind` or `message`, unknown `kind`, a body that is not JSON |
  | 413 | `console-error-too-large` (new) | `Console error report too large` | the body exceeds 32 768 bytes; detail: "A console error report may be at most 32768 bytes." |
  | 429 | `console-error-rate-limited` (new) | `Too many console error reports` | over the session's or the replica's limit; detail names which; a `Retry-After` header gives the seconds to the end of the window |

  The two new types are declared in a new `feature/diagnostics/DiagnosticsProblems` (the `*Problems` pattern, `ProblemType.define`, raised with `Problems.of`), each with a description for an API client. `ProblemCatalogueTest` regenerates `docs/problems.json`.
- **Order of checks**: authentication and CSRF (the filter chain), then the rate limit (every request counts, so a flood of oversize or invalid bodies is bounded too), then size, then parsing and validation.
- **Size enforcement**: the controller reads the body itself from the request input stream through a stream capped at 32 769 bytes, so a chunked body with no `Content-Length` is bounded as well; a `Content-Length` over the limit is refused before reading. It then parses with the application's `ObjectMapper`.
- **Not audited**, no MCP tool, not in the plugin API. The OpenAPI document lists it; `schema.d.ts` is regenerated.

## UI contract

There is no UI change: no screen, panel, dialog, toast or copy is added or changed, and no `ui-designer` or `ux-reviewer` pass is needed. The reporter is invisible by design.

- It never shows anything to the user, never blocks or delays a render, and never logs to the browser console beyond what the browser already logs.
- `RouteError` renders exactly as today; it only also calls `reportConsoleError`.

## The log line

One event per accepted report, level `WARN`, logger `rahdar.console` (a fixed name operators filter on), on the replica that received it.

Message, one line:

```
Console error in <route>: <message> (user <userId>, build <clientBuild>, <browser>, replica <replicaId>[, <n> repeats][, stale tab: server build <serverBuild>])
```

- `<route>` is the sanitised path, or `unknown route`.
- `<browser>` is the family and major version parsed from `User-Agent` (`Firefox 140`, `Chrome 142`, `Edge 142`, `Safari 26`), or `unknown browser`. The parser recognises those four (Edge before Chrome, Chrome before Safari); anything else is `unknown browser`.
- `<clientBuild>` is `unknown` when absent.
- `, <n> repeats` appears only when `repeats` is above 0.
- `, stale tab: server build <serverBuild>` appears only when both builds are known and differ.
- The user is the principal's id, a uuid; never the username.

The stack follows in the same event, with no throwable attached: the message carries a newline and then one line per frame, each built by the server:

```
    at QueueTable (src/features/resources/QueueTable.tsx:88:14)
    at Ab (https://rahdar.example/assets/index-1d2e3f.js:1:48213) [not mapped: another build]
    at notesView (https://rahdar.example/api/v1/plugins/acme-notes/web/remote.js:2:917)
```

Structured fields, set in the MDC for the one call (`MDC.putCloseable`) and removed after it, so Boot's structured JSON and the OpenTelemetry appender carry them:

| Key | Value |
| --- | --- |
| `console.kind` | `ROUTE`, `UNCAUGHT` or `REJECTION` |
| `console.route` | the sanitised path |
| `console.user` | the user id |
| `console.clientBuild` | as sent, or absent |
| `console.serverBuild` | `RahdarVersion.current()`, or absent |
| `console.browser` | the parsed browser |
| `console.userAgent` | the cut `User-Agent` |
| `console.repeats` | the clamped count |
| `console.occurredAt` | as sent, or absent |
| `console.staleTab` | `true` when the builds differ |
| `replica.id` | `ReplicaRegistry.id()` |

The whole formatted message passes `SecretRedactor.redact` before it is logged, and each MDC value too; the logging layer's own redaction (ADR-0133) runs again over the pattern words and the JSON members. `LogRingBuffer` therefore holds the line, so the support bundle's `logs` carries it.

## Sanitising

`ConsoleErrorReport` (a record) is built from the parsed body by `ConsoleErrorReports.sanitise`:

1. Every string field: remove every character in Unicode category `Cc` (control, CR and LF included) and the line and paragraph separators U+2028 and U+2029; in `message`, replace them with a space rather than removing them, so words stay apart. Then cut to the field's bound, by code point, without splitting a surrogate pair, and append `…` when cut.
2. `route`: drop from the first `?` or `#`, then sanitise.
3. `stack`: split on `\n`, parse each line as a frame (below), keep at most 50 frames, and rebuild each as four spaces, `at `, then the frame text. A line that is not a frame (the leading `TypeError: …` line, blank lines) is dropped. A line that looks like a frame but does not parse is kept as `at <sanitised line, cut to 500>`.
4. The message and every frame are built from sanitised parts only, so the only newlines in the logged message are the ones the server put before each `    at`.

Frame grammar (both engine shapes):

- V8: `at <fn> (<url>:<line>:<col>)` or `at <url>:<line>:<col>`;
- SpiderMonkey and JavaScriptCore: `<fn>@<url>:<line>:<col>` or `@<url>:<line>:<col>`.

## Rate limit and the dropped line

`ConsoleErrorLimiter`, one bean per replica:

- Fixed windows of one minute, aligned to the wall clock minute.
- Per session: 10 reports. The key is the HTTP session id; a request with no session (an API token) is keyed by the user id.
- Per replica: 120 reports.
- The per-key counters live in a Caffeine cache, `maximumSize` 10 000, `expireAfterAccess` 2 minutes; the replica counter is one `AtomicInteger` pair (window, count).
- A request over either limit is refused with `console-error-rate-limited` and adds 1 to a dropped counter.
- A `@Scheduled` tick at the start of each minute logs, when the counter is above 0, one `WARN` line from `rahdar.console`: `Dropped <N> console error reports in the last minute (rate limit)`, then resets it. A minute with no drops logs nothing.
- With two replicas behind the proxy the effective ceiling is 240 a minute and 20 per session; the guide says so.

## The reporter

`web/src/kernel/errors/report.ts`, new; no React, no dependency beyond `kernel/api/request.ts` (`csrfToken`).

```ts
export type ConsoleErrorKind = 'ROUTE' | 'UNCAUGHT' | 'REJECTION';
export function installConsoleErrorReporter(options: { clientBuild: () => string | null }): void;
export function reportConsoleError(kind: ConsoleErrorKind, error: unknown): void;
```

**Wiring**

- `main.tsx` calls `installConsoleErrorReporter({ clientBuild: () => queryClient.getQueryData<ManifestView>(manifestKey)?.productVersion ?? null })` before `createRoot`, which adds the `window` `error` and `unhandledrejection` listeners once (a second call is a no-op).
- `createRoot(root, { onUncaughtError: (error, info) => { reportConsoleError('UNCAUGHT', error); console.error(error, info.componentStack); } })`, so the browser console keeps showing it.
- `RouteError` calls `reportConsoleError('ROUTE', error)` in an effect.

**What is captured**

- a route error (`ROUTE`);
- a `window` `error` event that carries an `error` object (`UNCAUGHT`);
- an `unhandledrejection` (`REJECTION`); a reason that is not an `Error` is reported with `String(reason)`, cut to 1 000, as the message and no stack;
- `onUncaughtError` (`UNCAUGHT`).

**What is never sent**

- `ApiError`, `OperationHeldError` and any error named `AbortError`;
- a message starting with `ResizeObserver loop`;
- an `error` event with no `error` object (a cross-origin `Script error.`);
- anything while `location.pathname` is `/login` or starts with `/login/`;
- warnings and `console.error` calls; nothing patches `console`.

**Once per error object**: a module-level `WeakSet<object>` records every error object passed to `reportConsoleError`; the same object is never reported twice, whatever path brings it (StrictMode's double effects, a re-render of `RouteError`, React rethrowing to `window`).

**What a report carries**: `kind`; `message` (`error.name + ': ' + error.message` for an `Error`, cut to 1 000); `stack` (`error.stack`, cut to 16 000 characters); `route` (`location.pathname` only); `clientBuild`; `occurredAt` (`new Date().toISOString()`); `repeats`. Nothing else: no DOM text, no form value, no query or hash, no request or response body, no user agent.

**Folding repeats**

- The fingerprint is `kind`, `message` and the first stack line that starts with `at ` or contains `@`, joined with `\u0000`.
- The first occurrence of a fingerprint is sent at once with `repeats: 0`, and opens a 5-minute window for it.
- Further occurrences inside the window are counted, and the latest is kept.
- The count travels with the next occurrence after the window closes: that occurrence is sent with `repeats` = the count, and opens a new window. On `pagehide`, every fingerprint with a count above 0 sends its latest folded occurrence with `repeats` = the count; that line stands for the folded occurrences only. So 40 occurrences in one window and then leaving the page give two lines: one with no repeats, one with `39 repeats`.
- A page load sends at most 25 distinct fingerprints; a 26th distinct fingerprint is dropped silently. Repeat reports of the first 25 still go.

**It can never cause trouble**

- `fetch('/api/v1/diagnostics/console-errors', { method: 'POST', keepalive: true, credentials: 'same-origin', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': <token> } })`; no `request()` wrapper, so a failure never reaches the app's error handling or the session-ended redirect.
- No retry. A rejected `fetch` or a 413 drops that report.
- After a 401, 403 or 429 the reporter stops for the rest of the page load.
- The whole send path is wrapped in `try`/`catch` that swallows; a flag set while the reporter runs makes any error raised inside it unreportable.
- Plugin errors use the same path; nothing plugin-specific is added.

## Source maps

- **Build**: `vite.config.ts` sets `build.sourcemap: 'hidden'` (maps written, no `//# sourceMappingURL` comment). A small local Vite plugin, `moveSourceMaps`, runs in `closeBundle` (build only): it moves every `*.map` under `dist/` to `web/sourcemaps/`, keeping relative paths (`dist/assets/index-3f9c1a.js.map` → `sourcemaps/assets/index-3f9c1a.js.map`), after clearing `web/sourcemaps/`. `dist/` holds no map afterwards, so `npm run check:bundle` and everything a visitor downloads are unchanged. `web/sourcemaps/` is git-ignored.
- **Packaging**:
  - `pom.xml`, `frontend` profile: a second `copy-resources` execution, `copy-sourcemaps`, copies `web/sourcemaps` to `${project.build.outputDirectory}/console-sourcemaps`; `copy-frontend` also excludes `**/*.map` as a backstop.
  - `Dockerfile`: after the existing `COPY --from=web /web/dist/ ./src/main/resources/static/`, add `COPY --from=web /web/sourcemaps/ ./src/main/resources/console-sourcemaps/`.
- **Never served**: `console-sourcemaps/` is outside `static/`, and no resource handler names it. A test puts a fixture map at `console-sourcemaps/assets/fixture.js.map` on the test classpath and asserts that `GET /assets/fixture.js.map` and `GET /console-sourcemaps/assets/fixture.js.map` are both 404.
- **Mapping** (`feature/diagnostics/ConsoleStacks`):
  - A frame is mappable when its URL's origin equals the request's `Origin` header (browsers send it on a same-origin `POST`) and its path is `/assets/<name>.js` with `<name>` matching `[A-Za-z0-9._-]+` (no traversal). Without an `Origin` header, the path rule alone decides.
  - The map is `classpath:console-sourcemaps/assets/<name>.js.map`. Missing: the frame is kept as received with ` [not mapped: another build]`.
  - Present: the frame's line and column (1-based in browser stacks) are converted to 0-based and looked up in the decoded mappings (the last segment at or before the column on that line); the original line and column are printed 1-based. Found: `at <name> (<source>:<line>:<column>)`, where `<name>` is the map's `names` entry for the segment, else the frame's own function name, else `<anonymous>`, and `<source>` is the `sources` entry with any leading `../`, `./`, `webpack://` or `/` removed, so a console source reads `src/…`. Not found: kept as received with ` [not mapped: no mapping at this position]`.
  - Any other frame (another origin, a plugin's remote under `/api/v1/plugins/`, a browser extension) is kept as received, with no note.
  - A map that fails to parse is logged once at `DEBUG` and treated as missing (`[not mapped: unreadable map]`).
- **Decoder**: `ConsoleStacks` uses a hand-written source map v3 decoder (`SourceMapV3`, about 150 lines: Base64 VLQ, the `mappings` string, `sources`, `names`; `sections` (index maps) are not supported and read as unreadable). Before writing it, the implementer looks for a small, maintained Java library through `ctx7`; if one exists with no transitive dependencies, it is used instead, and ADR-0271 records which. Closure Compiler's consumer is rejected as too large.
- **Cache**: decoded maps in a Caffeine cache, `maximumWeight` 64 MB weighed by the map file's byte size, `expireAfterAccess` 30 minutes, loaded lazily on first use. A report maps at most its 50 frames; a frame's file is read at most once per cache lifetime.

## Classes

`feature/diagnostics/`:

- `DiagnosticsProblems` (new): the two problem types.
- `ConsoleErrorReport` (new record) and `ConsoleErrorReports` (new: parse, sanitise, the browser parser, the line builder).
- `ConsoleErrorLimiter` (new): the windows, the dropped counter and the scheduled summary.
- `ConsoleStacks` and `SourceMapV3` (new): mapping and decoding.
- `ConsoleErrorLog` (new): writes the line with the MDC fields through the `rahdar.console` logger.
- `web/DiagnosticsController`: the new handler. The module's `allowedDependencies` gain `kernel.replica` if not already allowed (checked by `ModularityTest`).

## Decisions

1. **An authenticated same-origin endpoint that writes a log line.** It works offline and behind the proxy, nothing leaves the installation (ADR-0146), and it reuses the redaction choke point (ADR-0133).
   - Rejected: CSP `report-to` and `ReportingObserver`. They cover CSP violations, deprecations and interventions, not JavaScript exceptions, and their reports carry no session, so they cannot be limited per user. Kept as a possible follow-up.
   - Rejected: OpenTelemetry browser instrumentation. A large SDK on the first-visit budget and a collector path most installations do not run; the log line already reaches OpenTelemetry through the logback appender.
   - Rejected: a hosted error tracker. It sends data out of the installation.
2. **A log line, not a table.** Retention, shipping and search are the logs'. No database change and nothing to purge.
   - Rejected: a `console_error` table with a screen. A second store for the same fact, and a write path anyone signed in could fill.
3. **Not audited.** A log write changes no state, and auditing it would let any user flood the audit trail. ADR-0271 records this exception to "audit everything", which is about mutations.
4. **Limits per replica, in memory.** Bounded and dependency-free; the ceiling doubles with two replicas, which is documented.
   - Rejected: a shared limit in the database or a distributed cache. Not justified for a log line.
5. **Maps leave `dist/` in the Vite build.** The image and the `frontend` profile copy `dist` by two different paths; moving the maps at the source keeps both safe with one rule, and keeps `check:bundle` untouched.
   - Rejected: excluding maps only in `copy-frontend`. The `Dockerfile` does not use the profile, so the image would serve them.
   - Rejected: `sourcemap: true`. The comment tells every browser where the map is, and the map exposes all source.
6. **Map on the server, lazily.** The browser sends the raw stack it has; the server holds the maps it built, so a stale tab is detected and never mis-mapped.
7. **A hand-written decoder unless a small library exists** (checked with `ctx7` at implementation time; the ADR names the outcome).

## Risks

- The image grows by the maps (an estimated 10 to 20 MB uncompressed). Measured and stated in the PR.
- An error message can itself contain data the app put into it (a parse error quoting text). The redactor masks credentials; the guide states that messages are logged as the browser wrote them, and the reporter sends no other text.
- A nightly or local build has no `productVersion`, so the stale-tab note cannot appear there; the map lookup still refuses another build's frames.
- Whether Boot's structured JSON formats and the OpenTelemetry appender carry MDC entries is to be confirmed by the implementer with `ctx7` (it could not be checked while planning); if one does not, the fields are added through that format's customiser instead, and the plain-text line is unchanged either way.
