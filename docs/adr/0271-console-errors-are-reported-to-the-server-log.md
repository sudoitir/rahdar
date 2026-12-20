# ADR-0271: Console errors are reported to the server log

- **Status**: accepted
- **Date**: 2026-12-19
- **Deciders**: Rahdar maintainers

## Context

Today a failure in the console is seen only in the browser that had it.
- The route error page shows the message, but nothing reaches the server.
- With two replicas behind a proxy, there is no trace of who hit a failure, when, or on which build. A failure is
  found only when someone pastes the message.
- The support bundle (ADR-0146) holds the server's recent log lines and nothing from the browser.

The record must stay inside the installation (ADR-0146), and it must work offline. It must leak no secret and no
operator data: the redaction choke points of ADR-0133 apply. A path that any signed-in browser can write to must not
be able to fill the disk or the log.

The bundle is minified, so a raw stack reads like `index-3f9c.js:1:48211`, which only helps someone who holds that
build's source maps.

## Decision

1. **The channel is the server's log.** The browser posts each unexpected error to
   `POST /api/v1/diagnostics/console-errors`.
   - The server writes one `WARN` line, from the logger `rahdar.console`, with its fields in the MDC.
   - From there it reaches stdout (or structured JSON, which carries MDC entries), the OpenTelemetry log export,
     the support bundle's logs and `docker logs`.
   - Nothing is stored in the database, so retention is the logs' own.
2. **What is unexpected.**
   - Reported: a route error, an uncaught exception, an unhandled rejection and an error React did not catch.
   - Not reported: a failed API call (the server already logged it), a held operation, an abort, the benign
     ResizeObserver loop error, warnings, and anything on the sign-in page.
3. **Bounds.**
   - The endpoint needs a signed-in session and the CSRF token.
   - A body over 32 KB is refused with `console-error-too-large`. Fields are cut to fixed lengths, and the stack to 50 frames.
   - Control characters are removed, and the server rebuilds the stack itself, one indented `at` line per frame,
     so no client text can start a log line.
   - The whole line passes `SecretRedactor`.
   - The route is a path with no query or fragment. The user is named by id, never by username.
4. **Rate limit.**
   - 10 reports a minute per session and 120 per replica, as fixed windows in memory.
   - A report over the limit gets `console-error-rate-limited` with `Retry-After`.
   - Dropped reports become one summary line a minute.
   - The browser folds repeats of one error into a count, sends at most 25 distinct errors per page load, and stops
     after a 401, 403 or 429.
5. **Not audited.** "Audit everything" covers calls that change state. A report changes nothing, and auditing it
   would let any signed-in user write to the audit trail at will.
6. **Readable stacks from source maps that are never served.**
   - The build makes hidden source maps, which carry no `sourceMappingURL` comment, and moves them out of the
     served files into the classpath directory `console-sourcemaps/`.
   - The server maps each frame of this build's own `/assets/*.js` to its source file, line and name before it logs.
   - A frame of another build (a stale tab) or of a plugin's remote is logged as it was received, with the reason,
     and never guessed.
   - Maps are parsed when first needed and kept in a bounded cache.
7. **The decoder is our own.** No small, maintained Java source map v3 library was found. Closure Compiler's
   consumer would pull a whole compiler in for one class. `SourceMapV3` decodes Base64 VLQ `mappings`, `sources`
   and `names` (the source map v3 format) and is tested against a real Vite map.

## Consequences

- Whoever runs Rahdar sees console failures in the logs they already collect, with the route, both builds, the
  browser, the user's id and a stack they can read.
- With two replicas, each line is in the log of the replica that served it, and the limits are per replica, so the
  installation's ceiling is twice one replica's.
- The image grows by the size of the source maps. They are not downloaded by any visitor.
- Source maps contain the console's source. That source is public, but the maps are still not served, so an
  installation exposes nothing it did not before.
- A plugin's errors are reported through the same path but are not mapped.
- A source map format change in Vite would need the decoder to follow. The test against a real map catches it.

## Alternatives considered

- **CSP `report-to` and `ReportingObserver`.** They report CSP violations, deprecations and interventions, not
  JavaScript exceptions. Their reports carry no session, so they cannot be limited per user. They may be added later
  for what they do cover.
- **OpenTelemetry browser instrumentation.** A large SDK on the first visit, and a collector path most installations
  do not run. The log line already reaches OpenTelemetry through the logback appender.
- **An external error tracker such as Sentry.** It sends data out of the installation and needs a service.
- **A database table shown in Administration.** A second copy of what the log holds, which any signed-in browser
  could fill. The support bundle already carries the log.
- **Minified stacks with maps attached to the release.** Smaller image, but a stack nobody on call can read without
  fetching the matching maps.
