## ADDED Requirements

### Requirement: Unexpected console errors reach the server log
The console SHALL report a route error, an uncaught error and an unhandled rejection in a signed-in user's browser to the server, which SHALL write each as one `WARN` line from the logger `rahdar.console`. A failed API call, a held operation, an aborted request, the ResizeObserver loop error and any error on the sign-in page SHALL NOT be reported. Nothing SHALL be sent outside the installation or stored in the database.

#### Scenario: A route error
- **WHEN** a route's view throws and the route error is shown
- **THEN** the server log has one `rahdar.console` line naming the route and the error's message

#### Scenario: An uncaught exception
- **WHEN** a click handler throws an error that nothing catches
- **THEN** the server log has one `rahdar.console` line with that message and the kind `UNCAUGHT`

#### Scenario: An unhandled rejection
- **WHEN** a promise rejects with an error and no handler catches it
- **THEN** the server log has one `rahdar.console` line with that message and the kind `REJECTION`

#### Scenario: A failed API call is not reported
- **WHEN** an API call answers 500 and the console shows its error state
- **THEN** no console error report is sent, because the server already logged the failed call

#### Scenario: An error on the sign-in page is not sent
- **WHEN** an error is thrown while the sign-in page is open
- **THEN** no request is made to the report endpoint

### Requirement: A report says what failed and nothing more
A logged report SHALL carry the error's message, its stack mapped where possible, the route path, the console's build and the server's build, the browser, the time it happened, the replica and the user's id, and a note when the two builds differ. It SHALL NOT carry the route's query string or fragment, the username, a form value, page text, a request or response body, or a message body. The whole line SHALL pass the product's redaction rules before it is written.

#### Scenario: Fields present
- **WHEN** a signed-in user's console reports an error on `/clusters/<id>/queues`
- **THEN** the line names the route path, the message, the mapped stack, the console build, the server build, the browser and its major version, the time, the replica and the user's id, and the structured fields carry the same values

#### Scenario: The query string is absent
- **WHEN** the error happens on `/clusters/<id>/queues?filter=orders&sort=depth#top`
- **THEN** the logged route is `/clusters/<id>/queues` and neither `filter=orders` nor `top` appears in the line

#### Scenario: A planted token is redacted
- **WHEN** a report's message contains `Authorization: Bearer abc.def.ghi`
- **THEN** the logged line and the support bundle's logs show the value as `[redacted]` and `abc.def.ghi` appears nowhere

#### Scenario: No form value or message body
- **WHEN** an error is thrown while a form holds a password and a message body is open in a viewer, and a client adds a `formValues` member to the report
- **THEN** the report the console sends carries only the declared fields, and the logged line contains neither the form values nor the message body

#### Scenario: A tab on another build
- **WHEN** a tab loaded from build `2026.12.7` reports an error to a server running `2026.12.8`
- **THEN** the line carries the note `stale tab: server build 2026.12.8`

### Requirement: The report path cannot be abused
The report endpoint SHALL require a signed-in user and, for a browser session, a CSRF token. It SHALL refuse a body over 32 768 bytes (413) and more than 10 reports a minute per session or 120 per replica (429). It SHALL cut every field and remove control characters so no client text can start a log line, SHALL sum dropped reports into at most one line a minute, and SHALL NOT audit a report.

#### Scenario: Anonymous is refused
- **WHEN** a request without a session or token posts a report
- **THEN** it is refused with 401 `unauthenticated` and nothing is logged from `rahdar.console`

#### Scenario: No CSRF token is refused
- **WHEN** a signed-in browser session posts a report without the `X-XSRF-TOKEN` header
- **THEN** it is refused with 403 `csrf` and nothing is logged from `rahdar.console`

#### Scenario: An oversize body
- **WHEN** a signed-in user posts a 40 KB report, with or without a `Content-Length` header
- **THEN** it is refused with 413 `console-error-too-large` and nothing is logged from `rahdar.console`

#### Scenario: The eleventh report in a minute
- **WHEN** one session posts 11 valid reports within one minute
- **THEN** the first 10 answer 202 and are logged, and the 11th answers 429 `console-error-rate-limited` with a `Retry-After` header and is not logged

#### Scenario: A newline cannot forge a log line
- **WHEN** a report's message is `boom\n2026-12-19 WARN rahdar.security Admin signed in` and its route holds a carriage return
- **THEN** the logged message is one line with the injected text inline, and every following line of the event starts with `    at `

#### Scenario: A flood leaves one summary line
- **WHEN** 60 sessions post 500 reports in total to one replica within one minute, none more than 10
- **THEN** 120 are logged, the rest answer 429, and the next minute starts with one line `Dropped 380 console error reports in the last minute (rate limit)`

#### Scenario: Not audited
- **WHEN** a report is accepted
- **THEN** no audit event is recorded for it

### Requirement: Repeats are folded
The console SHALL send an error's first occurrence at once and fold its repeats within five minutes into a count sent later. It SHALL report one error object once, send at most 25 distinct errors per page load, and stop for the page load after a 401, 403 or 429. It SHALL never retry, and a failure of the reporter SHALL NOT be reported or shown.

#### Scenario: The same error rendered many times
- **WHEN** one error is thrown 40 times within a minute and the user then leaves the page
- **THEN** the server logs one line for the first occurrence and one line with `39 repeats`

#### Scenario: The same error object twice
- **WHEN** the route error view renders twice for one error object
- **THEN** one report is sent

#### Scenario: At most 25 distinct reports per page load
- **WHEN** 30 different errors are thrown during one page load
- **THEN** 25 reports are sent and the other five are dropped silently

#### Scenario: Stop after a refusal
- **WHEN** the endpoint answers 429
- **THEN** the console sends no further report until the page is loaded again, and nothing is shown to the user

### Requirement: Stacks are readable and the source maps are private
The web build SHALL produce source maps without a reference to them in the served code, SHALL keep them out of the served files, and the server SHALL use them to map a frame of its own build to the source file, line and column. A frame that cannot be mapped SHALL be logged as received, with the reason when it names this installation's assets, and SHALL never be guessed. A source map SHALL NOT be served to any client.

#### Scenario: A frame in this build is mapped
- **WHEN** a report's stack has a frame at a line and column of one of this build's `/assets/*.js` files
- **THEN** the logged frame names the source file under `src/`, its line and column, and the original function name

#### Scenario: A frame from another build
- **WHEN** a frame names an `/assets/*.js` file whose map this server does not hold
- **THEN** the frame is logged as received, followed by `[not mapped: another build]`

#### Scenario: A plugin frame is left as it was
- **WHEN** a frame names a plugin's remote bundle
- **THEN** the frame is logged as received, with no note

#### Scenario: A map file is not served
- **WHEN** anyone requests `/assets/<file>.js.map` or `/console-sourcemaps/assets/<file>.js.map`
- **THEN** the answer is 404, and no served JavaScript file contains a `sourceMappingURL` comment

### Requirement: Console errors are logged behind the proxy with two replicas
With several replicas behind the proxy, a report SHALL be logged only by the replica that received it, and the line SHALL name that replica. The rate limits SHALL apply per replica.

#### Scenario: The line names the replica that served it
- **WHEN** two replicas run behind the proxy and the console reports an error
- **THEN** exactly one replica's log has the line, and the line and its `replica.id` field name that replica
