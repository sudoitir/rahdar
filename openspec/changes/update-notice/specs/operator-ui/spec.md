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
The check SHALL run in the browser and never on the server, at most once a day, reading GitHub's releases and, when
GitHub refuses, the project site's release list. It SHALL NOT run for a nightly or local build or when the setting
`updates.check-for-releases` is off. A failed check SHALL NOT appear in the top bar.

#### Scenario: GitHub refuses
- **WHEN** GitHub answers 403 or 429, or cannot be reached
- **THEN** the browser reads the release list from the project site and says which source answered

#### Scenario: Neither source answers
- **WHEN** neither source can be reached
- **THEN** the top bar shows nothing, and Administration → Updates states both causes

#### Scenario: The check is turned off
- **WHEN** an admin turns off Settings → Updates → Check for new releases
- **THEN** no browser asks either source
