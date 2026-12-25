# ADR-0313: Two generations of MCP share one address and one gate

- **Status**: accepted
- **Date**: 2026-12-25
- **Deciders**: Mahdi Amirabdollahi

## Context

Protocol version 2026-07-28 drops the `initialize` handshake: every request names its version, method and client itself, and
a server describes itself through `server/discover`. Current clients ask for it first. Many installed ones still speak the
versions up to 2025-11-25. The Java SDK has a separate server and transport for each generation, and every rule about who
may call what lives in `McpGate`, which wraps the older one (ADR-0137).

## Decision

1. **Both on `/mcp`.** A request that carries `Mcp-Method`, or a version that does not start with a handshake, goes to the
   new server. Everything else goes to the older one, unchanged.
2. **The new server has no tools of its own.** It forwards each method to the handler `McpGate` wraps and converts the
   answer. A refusal, an audit row or a plugin's tool therefore cannot differ between versions.
3. **Lists come in a fixed order and may be kept for a minute, by the caller they were given to.** What a key is offered
   depends on its grants. A resource is a live reading and may not be kept.
4. **A request from a web page must come from Rahdar's own address**, in both generations. An `Origin` of another site is
   refused with 403; no `Origin`, or one with an application's own scheme, passes. With `RAHDAR_PUBLIC_URL` set, only that
   address is its own; without it, the address the request was sent to is.
5. **An unknown path under `/.well-known/` is a 404**, not the console's page, because clients look there for how to sign in.

## Consequences

- A plugin's tools appear in both generations with no change to the plugin.
- The older transport can be removed later without touching the gate.
- A page that a developer serves from another address, such as a tool on `localhost`, cannot call `/mcp` from the browser.

## Alternatives considered

- **Register every tool with both servers.** Two registrations of 60 tools, and two places where the gate could be missing.
- **A second address for the new version.** Clients try both generations at one address, so it would need a second setting in
  every client.
