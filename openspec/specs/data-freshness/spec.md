# data-freshness Specification

## Purpose
How every screen tells the operator whether its data is live and when it last updated, keeps stream health apart from data health, and lets the operator pause automatic refreshing.

## Requirements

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

### Requirement: The liveness state distinguishes stream health from data health

The system SHALL report the live stream being unavailable separately from data
being unavailable. A screen whose stream is down but whose periodic refetch is
succeeding SHALL NOT be reported as offline.

#### Scenario: Stream down, queries succeeding

- **WHEN** the live stream cannot connect but the screen's queries return
  successfully
- **THEN** the indicator reports that updates are arriving by periodic refetch,
  not that the application is offline

#### Scenario: Queries failing

- **WHEN** the queries the current screen depends on are failing
- **THEN** the indicator reports that the server cannot be reached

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

### Requirement: An operator can pause automatic refreshing

The system SHALL provide a control that suspends automatic refetching, SHALL report
the paused state in the same indicator on every screen, and SHALL report when data
is known to have changed while paused. Pausing SHALL NOT persist across a reload.

Automatic refetching means every refetch the operator did not ask for: periodic
refetching, refetching triggered by the live stream, and refetching triggered by a
view being opened. A query that has never resolved SHALL still be fetched when it is
first observed, since suspending it would present an operator with an empty screen
rather than a held one.

Pausing SHALL apply to every periodic refetch on the screen, whoever declared it,
including a runtime plugin's, with nothing required of the query's author. No periodic
refetch SHALL start after the operator pauses. Resuming SHALL refetch the data the
current screen depends on.

The paused state SHALL be distinguishable in the control itself and not only in
assistive-technology state, and SHALL NOT be carried by colour alone.

#### Scenario: Paused screens stop refetching

- **WHEN** an operator pauses automatic refreshing
- **THEN** periodic refetching stops and the indicator reports the paused state on
  every screen

#### Scenario: Pause covers a query that did not opt in

- **WHEN** a screen shows data from a query declared with a plain refetch interval,
  such as a plugin's, and the operator pauses
- **THEN** that query is not refetched until the operator resumes

#### Scenario: Pause takes effect at once

- **WHEN** an operator pauses while an interval is armed
- **THEN** no periodic refetch starts after the pause

#### Scenario: Resuming refetches the screen

- **WHEN** an operator resumes automatic refreshing
- **THEN** the current screen's data is refetched and periodic refetching starts again

#### Scenario: Navigating while paused stays paused

- **WHEN** an operator pauses automatic refreshing and then opens a different view
  whose data is already held
- **THEN** that data is not refetched, and the indicator continues to report the
  paused state

#### Scenario: A view with no data at all still loads while paused

- **WHEN** an operator pauses automatic refreshing and then opens a view whose data
  has never been fetched
- **THEN** that data is fetched once, so the view is not presented as empty

#### Scenario: The paused control is visibly paused

- **WHEN** automatic refreshing is paused
- **THEN** the control renders differently from its running state, by more than
  colour alone

#### Scenario: Change arrives while paused

- **WHEN** the live stream signals that data has changed while refreshing is paused
- **THEN** the indicator reports that new data is available, and the data is not
  refetched until the operator resumes

#### Scenario: Pause does not survive a reload

- **WHEN** an operator pauses automatic refreshing and then reloads the
  application
- **THEN** automatic refreshing is active again

### Requirement: The Dashboard states its freshness and each cluster's
The Dashboard SHALL state when its data was last updated and how many clusters are current, stale or unavailable, beside the global freshness indicator and not in place of it. Each cluster SHALL state whether its figures are live, stale (with their age) or unavailable (with the reason). The Dashboard SHALL pause refreshing while the tab is hidden, and SHALL refresh when it is shown again. A failed read SHALL say that the figures shown are from the last good read.

#### Scenario: The page's own age
- **WHEN** the Dashboard has been open for a while
- **THEN** it states how long ago its data was updated

#### Scenario: A hidden tab does not poll
- **WHEN** the Dashboard's tab is hidden
- **THEN** no overview request is made until it is shown again

#### Scenario: A failed read keeps the last figures
- **WHEN** a refresh fails after an earlier success
- **THEN** the Dashboard says the latest read failed, shows the age of the figures it keeps and offers a retry

#### Scenario: Pause is global
- **WHEN** refreshing is paused
- **THEN** the Dashboard says refreshing is paused and neither request refetches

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
