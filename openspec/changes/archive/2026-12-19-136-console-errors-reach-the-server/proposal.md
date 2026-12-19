## Why

When the console fails in an operator's browser, the error stays in that browser. A route that crashes shows the route error, and an exception in an event handler or a promise shows nothing at all, so the failure reaches no one who can fix it. The operator has to open the developer tools, copy a minified stack and send it by hand. Even then the stack names hashed bundle files and columns, not source lines, and the server log, the support bundle (ADR-0146) and the OpenTelemetry export all stay silent about it.

The console needs a way to tell the server what failed, so that the error lands where every other failure already lands: the server log. Nothing may leave the installation (ADR-0146), no credential may be written (ADR-0133), and the path must not become a way to flood the log.

## What changes

- **A report endpoint**: `POST /api/v1/diagnostics/console-errors`, for any signed-in user, CSRF-checked, answering 202.
  - It writes one `WARN` line per report from the logger `rahdar.console`, with structured fields, through the existing redaction (ADR-0133). The line therefore reaches stdout or JSON, the OpenTelemetry log export, the support bundle's logs (ADR-0146) and `docker logs`, with no new channel.
  - It is bounded: a body over 32 KB answers 413; each field is cut; control characters are removed and the stack is rebuilt one frame per line, so no client text can start a log line.
  - It is rate-limited: 10 reports a minute per session and 120 a minute per replica, held in memory. A report over the limit answers 429, and the dropped reports are summed into one line a minute.
  - It is not audited: a log write changes no state.
  - Two new problem types: `console-error-rate-limited` (429) and `console-error-too-large` (413).
- **A reporter in the console**: it captures route errors, uncaught errors, unhandled rejections and errors React could not catch. It leaves out failed API calls (the server already logged them), held operations, aborts, the benign ResizeObserver loop error and anything on the sign-in page. It sends the path without its query, never retries, folds repeats, sends at most 25 distinct errors per page load, and stops after a 401, 403 or 429.
- **Readable stacks with private maps**: the web build writes hidden source maps. They are moved out of the served files into the jar's `console-sourcemaps/`, never served, and used by the server to map frames of the running build to source files and lines. A frame from another build or a plugin is logged as received, with the reason.
- **Docs**: ADR-0271 "Console errors are reported to the server log", and a section "Errors in the console" in the diagnostics guide, cross-linked from the observability guide.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `diagnostics`: unexpected console errors reach the server log, bounded, redacted, rate-limited, folded and with mapped stacks.

## Impact

- HTTP API: one new endpoint and two new problem types (`docs/problems.json` regenerated). Additive; `Contract.VERSION` is not touched.
- No database change, no new permission, no audit event, no MCP tool.
- Web: a new `kernel/errors/report.ts`, wired in `main.tsx` and `RouteError.tsx`. No screen changes.
- Build: Vite writes hidden source maps and moves them to `web/sourcemaps/`; the Maven `frontend` profile and the `Dockerfile` copy them to the classpath `console-sourcemaps/`. The image grows by the size of the maps (estimated 10 to 20 MB uncompressed; measured in the PR). Nothing a visitor downloads changes.
- Dependencies: none new; Caffeine is already on the classpath.
- ADRs: depends on ADR-0146 (nothing leaves the installation; the in-memory log buffer) and ADR-0133 (redaction at the choke points); adds ADR-0271.
