## MODIFIED Requirements

### Requirement: Sign-in with a second factor

When a local account has an enrolled factor, a correct password SHALL NOT complete sign-in; the session SHALL become authenticated only after the factor, a recovery code, or a trusted device is verified. A locked account SHALL answer a correct password exactly as a wrong one. The second step SHALL say it is step 2 of 2, SHALL submit a code only when the person submits it, and SHALL keep the screen's card at least as tall as the first step's.

#### Scenario: Password stolen

- **WHEN** someone has only the password of an MFA account
- **THEN** sign-in does not complete

#### Scenario: Locked account with the right password

- **WHEN** a locked account is signed in to with the correct password and no trusted device
- **THEN** the response is identical to a wrong password and no second-factor step is offered

#### Scenario: The step is stated

- **WHEN** a person with a second factor enters the right password
- **THEN** the screen is titled "Two-step verification" with "Step 2 of 2", focus is in the code field, and the card is no shorter than the password step

#### Scenario: A code is not sent before it is submitted

- **WHEN** a person types the sixth digit of a code
- **THEN** nothing is sent until they press Enter or Verify

#### Scenario: A refused code

- **WHEN** a person submits a wrong code
- **THEN** a danger notice "Code not accepted" states what happened and what to do, and the code field keeps focus

#### Scenario: A step-up never offers to trust the device

- **WHEN** a signed-in person is asked for their second factor before a sensitive action
- **THEN** the step offers no option to trust the device

## ADDED Requirements

### Requirement: The sign-in screens share one public layout

Sign-in, the second factor, changing the password and enrolling a second factor SHALL share one layout outside the console: a card anchored near the top of the window with the product's mark and name, the screen's one heading, and notices and failures as the console's shared notice in words. The card SHALL NOT shrink while the screen is open.

#### Scenario: The four screens look alike

- **WHEN** a person opens sign-in, the second factor, the forced password change and second-factor enrolment
- **THEN** each shows the product's mark and name, one heading, and its form in the same card

#### Scenario: Session ended

- **WHEN** a person is sent to sign-in because their session ended
- **THEN** an information notice "You were signed out" says why and to sign in again

#### Scenario: A failure never names the wrong credential

- **WHEN** a person submits a wrong username, a wrong password, or the right password of a locked account
- **THEN** the same danger notice reads "Sign-in failed" and "Invalid username or password. Check both and try again."

#### Scenario: Throttled

- **WHEN** a sign-in is refused with 429
- **THEN** a warning notice "Too many attempts" says to wait a minute, then try again

#### Scenario: No way to sign in

- **WHEN** the installation has no credential provider and no redirect provider
- **THEN** a warning notice says no way to sign in is configured and that an administrator needs to enable one

#### Scenario: Back from the second step

- **WHEN** a person goes back from the second step to the password
- **THEN** the card keeps its height, the username is kept, and focus is in the password field

#### Scenario: A voluntary password change can be left

- **WHEN** a signed-in person who is not required to change their password opens the change-password screen
- **THEN** a "Back to your account" link leads to the account page, and the forced change offers no such link
