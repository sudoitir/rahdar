# ADR-0262: Rahdar connects only to broker addresses the endpoint policy allows

- **Status**: accepted
- **Date**: 2026-12-16
- **Deciders**: Mahdi Amirabdollahi

## Context

An operator with `clusters:write` types broker URLs, and Rahdar connects to them from inside the deployment. Each
new connection type (Jolokia over HTTP for ActiveMQ Classic, the RabbitMQ management API) is a way to make the
server request an address the operator could not reach themselves: cloud metadata at 169.254.169.254, or an
internal service. Brokers also advertise node addresses Rahdar adopts. Most brokers live on private ranges, so
refusing private addresses by default would refuse most real registrations.

## Decision

1. `platform/broker/EndpointPolicy` checks every broker address before Rahdar connects to it. It resolves the host
   and refuses when any address is link-local (169.254.0.0/16, fe80::/10, IPv4-mapped included) or unspecified,
   unless an allowed range covers it, and refuses any address in a denied range or any host matching a denied
   pattern.
2. Installation settings hold `broker.endpoints.deny-cidrs`, `broker.endpoints.allow-cidrs` and
   `broker.endpoints.deny-hosts` (globs). Private and loopback addresses are allowed by default.
3. It is enforced at registration (check, register, edit), on Artemis seed and derived URLs, on addresses a broker
   advertises, and in the broker gateway before every connect and verify, which resolves the name again. An address
   that cannot be read is always refused. A host that does not resolve is refused where an operator typed it; where
   a broker advertised it or Rahdar is about to dial it, it is let through, because nothing can be dialled at it and
   a broker may advertise a name only its own network resolves.
4. A refusal is the problem `endpoint-refused` (422) naming the field and the rule.

## Consequences

- Cloud metadata and link-local services cannot be reached through a registered cluster out of the box.
- An installation that must forbid internal ranges denies them; one whose brokers sit on link-local addresses
  allows that range.
- The drivers resolve names again themselves, so a name that rebinds between the check and the connect narrows
  the window rather than closing it, as ADR-0227 records for webhooks.

## Alternatives considered

- **Refuse every internal address** (`DestinationPolicy.requirePublic`): most brokers are private.
- **Allow everything, policy opt-in**: leaves cloud metadata reachable by default.
- **Pin the socket to the checked address**: needs a resolver hook in every driver; deferred.
