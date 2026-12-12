## ADDED Requirements

### Requirement: Admins are told when a newer release is out
For a user who holds `settings:write`, the console SHALL show in the top bar that a newer stable release exists,
naming the newest version and stating in words when a release newer than the running one has breaking changes. It
SHALL link to the upgrade guide and the release notes, and SHALL let the user skip that version in that browser.

#### Scenario: An admin runs an older release
- **WHEN** an admin signs in to 2026.12.4 and the newest stable release is 2026.12.6
- **THEN** the top bar shows 2026.12.6, and its popover says the install is two releases behind and links to the
  upgrade guide

#### Scenario: A skipped release breaks something
- **WHEN** a release between the running one and the newest has a Breaking section in its notes
- **THEN** the chip says "breaking" and the popover counts the releases with breaking changes

#### Scenario: An operator without settings:write
- **WHEN** a user without `settings:write` uses the console
- **THEN** no release check runs and nothing is shown

### Requirement: The release check runs in the browser, at most daily
The check SHALL run in the browser and never on the server, at most once a day, reading the project site's release
list. It SHALL NOT run for a nightly or local build or when the setting `updates.check-for-releases` is off. A
failed check SHALL be remembered like a successful one, so it is not repeated on every page load.

#### Scenario: The list cannot be read
- **WHEN** an admin's browser cannot read the release list
- **THEN** the top bar shows a muted "Can't check for updates" chip whose popover names the cause and offers to try
  again or to hide it for seven days, and Administration → Updates states the cause

#### Scenario: A failure is not retried on every load
- **WHEN** the admin reloads within a day of a failed check
- **THEN** the browser does not ask again until they choose Try again or Check now

#### Scenario: The check is turned off
- **WHEN** an admin turns off the setting Check for new releases
- **THEN** no browser asks either source
