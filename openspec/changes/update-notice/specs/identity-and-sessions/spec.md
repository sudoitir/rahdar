## MODIFIED Requirements

### Requirement: Rahdar sends a Content-Security-Policy

Every response SHALL carry a Content-Security-Policy that allows scripts only from Rahdar's origin, forbids plugins and framing, and restricts connections to Rahdar's origin plus the two read-only release sources of the update check, `https://api.github.com` and `https://rahdar.dev` (ADR-0257). Plugin SVG assets SHALL carry `Content-Security-Policy: sandbox`.

#### Scenario: Rahdar cannot be framed
- **WHEN** a page from another origin frames Rahdar
- **THEN** the browser refuses, because of `frame-ancestors 'none'`

#### Scenario: A plugin SVG cannot run script
- **WHEN** a plugin's SVG asset is opened directly
- **THEN** the response carries `Content-Security-Policy: sandbox`

#### Scenario: A script reaches another origin
- **WHEN** a script in the console opens a connection to an origin other than Rahdar's, `api.github.com` or `rahdar.dev`
- **THEN** the browser refuses it, because of `connect-src`
