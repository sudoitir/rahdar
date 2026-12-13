## MODIFIED Requirements

### Requirement: Every error is problem+json with a stable type
Every error response from `/api/v1` SHALL be `application/problem+json` with a stable `type` under `https://rahdar.dev/problems/`. This SHALL hold for authentication and authorization failures, framework-level request errors, unknown routes and unexpected server errors. An unexpected server error SHALL NOT expose internal detail. The document SHALL describe the problem schema for every operation. Every type SHALL be declared once with its slug, a title that is the same in every response of that type, the statuses it answers with and a description (ADR-0260), and the address of every type SHALL serve a page that describes it.

#### Scenario: Error shape
- **WHEN** any endpoint fails
- **THEN** the body is problem+json with a stable type

#### Scenario: Unauthenticated
- **WHEN** a request without credentials, or with an invalid bearer token, reaches `/api/v1`
- **THEN** the response is 401 with type `unauthenticated`

#### Scenario: A type is followed
- **WHEN** a client requests the URI in a problem's `type`
- **THEN** the response is 200 and describes the type: its title, the statuses it answers with and what to do

#### Scenario: A title does not vary
- **WHEN** a type is returned for two different causes
- **THEN** both responses carry the same `title`, and the cause is in `detail`

#### Scenario: A slug is never lost
- **WHEN** a release removes or renames the slug of a type a previous release returned
- **THEN** the build fails
