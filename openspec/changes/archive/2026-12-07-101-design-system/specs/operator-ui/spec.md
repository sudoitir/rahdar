## MODIFIED Requirements

### Requirement: Content that moves on its own can be paused and honours reduced motion

A view that animates without operator input for longer than five seconds SHALL offer a
visible, keyboard-reachable control that pauses the animation, SHALL stop the animation
while the operator's system requests reduced motion, and SHALL stop it while the view is not
visible. Whatever the animation conveys SHALL also be conveyed without motion, so pausing
removes no information. Pausing an animation SHALL NOT pause data refresh; pausing data
refresh remains its own control.

#### Scenario: Pause keeps information

- **WHEN** an operator pauses an animated view
- **THEN** the movement stops and every value it conveyed is still shown as text or shape

#### Scenario: Reduced motion is honoured

- **WHEN** the operator's system requests reduced motion
- **THEN** the view opens without movement and offers no way for it to start on its own

#### Scenario: Hidden view stops moving

- **WHEN** the browser tab showing an animated view is hidden
- **THEN** the animation stops and resumes, unless paused, when the tab is shown again

#### Scenario: Press feedback and the navigation indicator follow reduced motion
- **WHEN** the operator's system requests reduced motion
- **THEN** a pressed control does not scale and the navigation indicator does not slide

### Requirement: A health verdict is carried in words, with colour as redundant emphasis

A view presenting a derived verdict SHALL state it as a word. Colour SHALL NOT be the only
carrier of the verdict, and SHALL be applied only where something is wrong, so a healthy
view stays near-monochrome.

#### Scenario: A verdict is legible without colour perception

- **WHEN** a ranked health view is rendered
- **THEN** each row's verdict is readable as text, and removing colour removes no
  information

#### Scenario: A healthy cluster is quiet

- **WHEN** every subscription in a cluster is healthy
- **THEN** the view carries no warning or danger colour

#### Scenario: An uncomputed verdict is distinguishable from a healthy one

- **WHEN** a subscription's verdict could not be computed
- **THEN** the row states that, and is visually distinct from a row reporting health

#### Scenario: Status colour comes from named tones
- **WHEN** a notice, badge or error line shows a warning, danger or informational state
- **THEN** its text, background and border come from that tone's tokens, and no state is shown in green

### Requirement: Every page states what it is with one heading

Every page SHALL have exactly one top-level heading that names the view, and its section headings SHALL follow it without skipping a level. The cluster a page belongs to SHALL be stated next to that heading, not as a second top-level heading.

#### Scenario: A cluster page has one top-level heading
- **WHEN** an operator opens the subscriptions page of an Artemis cluster
- **THEN** the page's only top-level heading is "Subscriptions", and the cluster's name and environment are shown beside it

#### Scenario: A Kafka subscriptions page is headed by the kind label
- **WHEN** an operator opens the subscriptions page of a Kafka cluster
- **THEN** the page's only top-level heading is "Groups on topics"

#### Scenario: The breadcrumb sits with the heading
- **WHEN** an operator opens any page
- **THEN** the breadcrumb is part of the page header, above its one top-level heading

## ADDED Requirements

### Requirement: The design system is documented and shown in the product
The design system SHALL be documented in the repository (principles, every token, each part's contract, and what changed and why) and SHALL be shown in the product at `/design-system`, open to every signed-in user. The page SHALL show every shared part in every state it can reach, make no API request, and hold the part and the state in its address.

#### Scenario: Every part is shown
- **WHEN** a signed-in user opens the design-system page
- **THEN** every shared part appears with its loading, empty, error and other states, and the page needs no data permission

#### Scenario: A view is shareable
- **WHEN** a user shares the address of a part in a state
- **THEN** the recipient sees that part in that state

### Requirement: Every shared part passes the visual sweep in every state
The visual sweep SHALL read the design-system page's list of parts and capture each part in each state, in light and dark, at the supported widths and at zoom, running the accessibility, overflow and layout-shift checks. A shared part that is missing from the list SHALL fail the sweep.

#### Scenario: A new part without an entry
- **WHEN** a shared part is exported without an entry in the list
- **THEN** the sweep fails and names the part

### Requirement: Text and controls meet AA contrast in both schemes
Text SHALL meet 4.5:1 and non-text marks 3:1 against the surface they sit on, measured separately in the light and the dark scheme, including every status tone and every chart colour. The primary fill SHALL carry its label at 4.5:1.

#### Scenario: A tone is measured
- **WHEN** a status tone is added or changed
- **THEN** the contrast test measures it in both schemes and fails below the floor

### Requirement: The accent stays apart from every status and chart colour
The accent SHALL be perceptibly different (an OKLab distance of at least 0.12) from every status tone and every chart colour in both schemes, so the accent never reads as a state.

#### Scenario: A chart colour drifts toward the accent
- **WHEN** a chart colour is within the minimum distance of the accent
- **THEN** the contrast test fails and names the pair

### Requirement: Plugins receive the design system through the SDK
The plugin SDK SHALL export the theme, its variable resolver, the icon sizes and a typed map of the token names, and SHALL ship the token stylesheet, so a plugin's view renders like a host page. A misspelt token name SHALL fail to compile. The SDK SHALL be published whenever a shared part or the theme changes. No prop of an exported part SHALL be removed or renamed without raising the plugin contract.

#### Scenario: A plugin uses a token
- **WHEN** a plugin author references a token through the SDK
- **THEN** it type-checks, and a misspelt name does not

#### Scenario: A part changes
- **WHEN** a shared part or the theme changes
- **THEN** the release publishes a new SDK version

### Requirement: Components use tokens, not raw values
Colour, type (size, weight and tracking), spacing, radius, border width, icon size, elevation and motion SHALL come from the semantic token layer or the theme's keys. A raw colour literal, a raw length, a numeric font weight, a numeric icon size or a Mantine colour name SHALL NOT appear in a component, and a loading, empty, error or unavailable state SHALL be the shared part, not a local copy.

#### Scenario: A raw value fails the build
- **WHEN** a component adds a hex colour, a pixel length, a numeric font weight, a numeric icon size or a Mantine colour name
- **THEN** the design-system check fails and names the file and the rule

### Requirement: Exemptions from the design-system check state a reason and expire
A permanent check SHALL enforce the previous requirement. A file exempt from a rule SHALL be listed with the reason, and the check SHALL fail once the file no longer breaks the rule.

#### Scenario: An exemption states its reason and expires
- **WHEN** a file is exempt from a rule
- **THEN** the exemption states why, and the check fails once the file no longer breaks the rule

### Requirement: The console's type has one hierarchy and a legible typeface
The console's text SHALL keep the hierarchy its type tokens define: display, strong, medium and regular weights, and an eyebrow style for group headings, table headers and statistic labels. Its typeface SHALL tell `0` from `O`, `1` from `l` and `I`, and `rn` from `m`.

#### Scenario: Identifiers stay legible
- **WHEN** a column of identifiers is shown at 1280 pixels
- **THEN** each character of an identifier is distinguishable from its look-alikes

### Requirement: The sidebar and the section list share one indicator
The sidebar's open row SHALL use the same accent bar and `aria-current="page"` as the section list, so the two read as one family.

#### Scenario: Both mark the open row alike
- **WHEN** a row is open in the sidebar and in a section list
- **THEN** both mark it with the same accent bar
