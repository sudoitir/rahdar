# ADR-0279: An operation can be run by its type

- Status: accepted
- Date: 2026-12-22

## Context

Every change has an endpoint of its own, with its own preview, its own confirmation key and its own answer. A script, an
assistant or a file that applies several kinds of change has to know each of them. The gate already sees all of them in
one form: a type, its parameters, its effect and a replay.

## Decision

A `PublishedOperation` bean makes a gated operation available at `/api/v1/operations/types/{type}`, where `preview` and
`run` work the same for every type. `GET /api/v1/operations/types` lists the types, each with the JSON Schema of its input.

- **The input is not the parameters.** The parameters hold what the server worked out: the state it saw, and whether the
  change destroys anything, which policies select on. A caller sends a separate, smaller record, and `resolve` turns it
  into parameters.
- **`resolve` checks the permission first.** Several operations rely on their endpoint for that and estimate without
  asking again, so a type is available only once someone wrote its `resolve`. It is never derived from the gated
  operation.
- **One key pins the request and the state it was read against**: a hash of the resolved parameters and the effect's
  state key. Running resolves and estimates again and refuses another key. As on the screens, the key of a queue is its
  identity, not how many messages it holds: a busy queue would never match. The bulk limit bounds that instead.
- **What a cluster cannot do is refused here too.** Requests to a cluster's address are checked before their controller;
  an operation by type names its cluster in its input, so its `resolve` asks the same guard.
- **It passes the same gate**, so it is held, recorded and audited like the same change made from its screen.
- An operation that its requester completes returns a secret and cannot be published. A type that is not published
  answers exactly like one that does not exist.
- Input is read strictly. An unknown field is refused, and an error names the field but not its value.

The endpoints of the features stay: they answer with what their screens show, such as every partition's offset.

## Consequences

A new kind of change is available to scripts and assistants once it has a `resolve`, without another endpoint. Running
estimates twice, once for the caller's preview and once for the run, and a third time when approvals are on.
