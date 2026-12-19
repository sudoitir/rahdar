## MODIFIED Requirements

### Requirement: Every screen states whether it is live and when it last updated

Every authenticated screen SHALL show, in the same place in the header, a mark stating in one word whether its data is live over the stream, updating by periodic refetch only, reconnecting, unable to reach the server, or paused. It SHALL be derived from the queries the screen depends on, so no screen can omit it. The absolute time of the newest data and its age SHALL be available from the mark by pointer and by keyboard, and the mark SHALL show no text that changes while the state holds.

#### Scenario: A screen that polls reports its age

- **WHEN** an operator opens a screen whose data refetches periodically and focuses the freshness mark
- **THEN** the mark's tooltip states the absolute time of the newest data on that screen and how long ago it
  arrived, while the header itself shows only the word "Polling" and does not tick

#### Scenario: A screen that does not poll still reports its age

- **WHEN** an operator opens a screen whose data is fetched once and not refetched
- **THEN** the mark's tooltip reports when that data arrived, rather than omitting the screen

#### Scenario: The absolute time is available

- **WHEN** an operator hovers or focuses the freshness mark
- **THEN** the absolute local time of the last update is shown without navigating away

#### Scenario: Never contradicts itself

- **WHEN** the server does not answer the screen's requests
- **THEN** the mark reads "Offline" and its tooltip says the data shown is from the last update's time, never that it updated just now

### Requirement: State changes are announced, elapsed time is not

The system SHALL announce each change of liveness state to assistive technology politely, once,
in one sentence, and SHALL NOT announce the passing of time or repeat an announcement while the
state holds.

#### Scenario: A transition is announced

- **WHEN** the liveness state changes from connected to unable to reach the server
- **THEN** "Offline." is announced politely, once

#### Scenario: Ticking is silent

- **WHEN** time passes while the state is unchanged, with the mark's tooltip open
- **THEN** nothing is announced

#### Scenario: Recovery is announced

- **WHEN** the state returns from offline to connected
- **THEN** "Data live again." is announced once

## ADDED Requirements

### Requirement: Stale data is stated in a banner under the header

While the data is unable to reach the server, attempting to reconnect for longer than 3 seconds, or paused, the system SHALL show a banner under the header that says so in words, with the time of the data shown and the one action that fits: "Retry now" when offline or reconnecting, "Resume" when paused. It SHALL leave when the state recovers, and SHALL NOT appear on the first paint of a page that loads normally.

#### Scenario: Offline

- **WHEN** a request of the screen gets no response, or a proxy answers for it with a 502, 503 or 504
- **THEN** a banner reads "Offline. Showing data from <time>. Rahdar cannot reach the server and keeps trying." with "Retry now"

#### Scenario: Every request on the page fails

- **WHEN** the server answers, but every request the screen depends on fails
- **THEN** a banner reads "Offline" and says every request on this page is failing, without claiming the server cannot be reached

#### Scenario: One view's own failure is not offline

- **WHEN** one request of the screen fails with a problem from the server while the rest of the page is current
- **THEN** no banner appears, nothing on the page moves, the failure is stated in that view's error state, and the mark keeps its state with a tooltip saying part of the page could not load

#### Scenario: A brief reconnect shows nothing

- **WHEN** the live stream drops and is live again within 3 seconds
- **THEN** no banner appears and nothing on the page moves

#### Scenario: Reconnecting after the grace

- **WHEN** the live stream has been reconnecting for more than 3 seconds
- **THEN** a banner says it is reconnecting to the live stream and when the data was last updated, with "Retry now"

#### Scenario: Retry now

- **WHEN** an operator presses "Retry now"
- **THEN** the screen's data is refetched and every open stream reconnects at once, and the button stays busy and cannot be pressed again until the refetch settles

#### Scenario: Never on a normal load

- **WHEN** an operator opens any page that loads normally, its stream connecting for the first time
- **THEN** no banner appears and the layout shift from navigation start is at most 0.01

#### Scenario: It leaves when the data recovers

- **WHEN** the screen was offline and its queries succeed again
- **THEN** the banner leaves and "Data live again." or "Data updating on an interval." is announced once

#### Scenario: Reduced motion

- **WHEN** the operating system asks for reduced motion and the banner appears or leaves
- **THEN** it does so at once, without a transition

#### Scenario: Resume from the banner

- **WHEN** an operator presses "Resume" on the paused banner
- **THEN** automatic refreshing resumes, the screen's data is refetched, the banner leaves and focus moves to the freshness mark

#### Scenario: New data while paused

- **WHEN** the live stream signals a change while refreshing is paused
- **THEN** the banner reads "Paused. New data is available." and nothing is refetched until the operator resumes

#### Scenario: Paused outranks offline

- **WHEN** refreshing is paused while the server cannot be reached
- **THEN** the banner shows the paused state with "Resume", and the mark still reads "Paused"
