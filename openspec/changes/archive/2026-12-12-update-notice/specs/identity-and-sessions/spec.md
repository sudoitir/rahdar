## MODIFIED Requirements

### Requirement: Rahdar sends a Content-Security-Policy

Every response SHALL carry a Content-Security-Policy that allows scripts only from Rahdar's origin, forbids plugins and framing, and restricts connections to Rahdar's origin plus `https://rahdar.dev`, the static release list of the update check, which accepts no writes (ADR-0257). Plugin SVG assets SHALL carry `Content-Security-Policy: sandbox`.

#### Scenario: Rahdar cannot be framed
- **WHEN** a page from another origin frames Rahdar
- **THEN** the browser refuses, because of `frame-ancestors 'none'`

#### Scenario: A plugin SVG cannot run script
- **WHEN** a plugin's SVG asset is opened directly
- **THEN** the response carries `Content-Security-Policy: sandbox`

#### Scenario: A script reaches another origin
- **WHEN** a script in the console opens a connection to an origin other than Rahdar's or `rahdar.dev`, such as `api.github.com`
- **THEN** the browser refuses it, because of `connect-src`
