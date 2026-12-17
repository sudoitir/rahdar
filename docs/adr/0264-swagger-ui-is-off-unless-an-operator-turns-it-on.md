# ADR-0264: Swagger UI is off unless an operator turns it on

- **Status**: accepted
- **Date**: 2026-12-17
- **Deciders**: Mahdi Amirabdollahi
- **Amends**: [ADR-0019](0019-openapi-generated-frontend-types.md)

## Context

ADR-0019 generates the frontend's types from the OpenAPI document that springdoc serves, and accepted that its
Swagger UI is served in every environment, "fine while the tool is internal and unauthenticated; revisit when auth
lands". Rahdar now has sign-in, roles and an approval gate, and is deployed by operators who did not choose to
publish an interactive API console. An interactive console on a management product is surface a deployment did not
ask for.

## Decision

- Swagger UI is **off by default**: `springdoc.swagger-ui.enabled` is `${RAHDAR_SWAGGER_UI_ENABLED:false}`.
  Setting `RAHDAR_SWAGGER_UI_ENABLED=true` serves it at `/swagger-ui.html`.
- The OpenAPI document at `/v3/api-docs` is unchanged and served either way: the frontend's type generation, each
  release's attached document and generated clients rely on it.

## Consequences

- A fresh install exposes no Swagger UI. An operator who wants it sets one variable; the configuration and REST API
  guides say so.
- ADR-0019's consequence "Swagger UI is served in all environments" no longer holds; its decision (generate the
  types from the document) stands.

## Alternatives considered

- **Leave it on and rely on sign-in.** The page still advertises every endpoint to anyone who can reach the port.
- **Remove springdoc's UI dependency.** The starter bundles the UI with the document; a switch is smaller than
  splitting the dependency, and keeps the UI one variable away for those who want it.
