# ADR-0266: The Kafka Connect endpoint is checked under the endpoint policy

- **Status**: accepted
- **Date**: 2026-12-17
- **Deciders**: Mahdi Amirabdollahi

## Context

A Kafka cluster can have a Kafka Connect REST API beside it. Registering its URL is one more way to make Rahdar
request an address the operator typed, the case [ADR-0262](0262-rahdar-connects-only-to-broker-addresses-the-endpoint-policy-allows.md)
covers for brokers. While reading it, the schema registry URL turned out to be checked only at registration, so a name
that resolved to an allowed address then and to a refused one later was dialled anyway.

## Decision

1. **The endpoint is two columns of `kafka_connection`**: `connect_url` and a sealed `connect_secret`, both
   nullable (an expand-only changeset). The URL is http or https and carries no user information; the credential is
   `user:password`, sealed with its own additional authenticated data and rotated with the other secrets. An edit that
   omits the fields keeps both, an empty URL clears them, and pointing the cluster at another URL asks for the
   credential again, as the registry does.
2. **The URL is an endpoint like any other at registration.** `KafkaRegistrar.endpoints()` lists it, so the
   registration runs `EndpointPolicy.require` on it.
3. **It is checked again before every call.** `ConnectionOptions.dialedUrls` names the URLs a driver dials from a
   cluster's spec (the registry URL and the Connect URL), and the broker gateway runs `requireAtConnect` on each before
   it connects or reconfigures, so a refusal reads as an unreachable node with the policy as its cause. The Connect
   service also checks the stored URL before each facet call, so a name that now resolves to a refused address gets no
   request, and a list answers `reachable: false` with the rule.
4. **The registry URL gets the same check**, which closes the gap above.
5. **A name that re-resolves between the check and the driver's dial** is a residual risk, as in ADR-0262.

## Consequences

- A Connect URL that points at cloud metadata or a denied range is refused at registration and later.
- The gateway names the URLs a system dials, so another system with an HTTP side channel adds its own.
- A refused Connect endpoint shows on the page as not reachable, not as a broken page.

## Alternatives considered

- **Checking only in the Connect service.** Rejected: the driver dials the URL on its own when it assesses the
  capability, so the gateway has to check it too.
- **Letting the driver check.** Rejected: the policy is installation settings, which the driver does not know.
