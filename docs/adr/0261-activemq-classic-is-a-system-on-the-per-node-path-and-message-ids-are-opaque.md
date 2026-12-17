# ADR-0261: ActiveMQ Classic is a system on the per-node path, and message ids are opaque

- **Status**: accepted
- **Date**: 2026-12-16
- **Deciders**: Mahdi Amirabdollahi

## Context

OpenBroker's ActiveMQ Classic driver manages a declared shared-store group: Jolokia for management on each node,
OpenWire for messages. Rahdar runs Artemis on per-node queue paths, and Kafka and RabbitMQ "read as one", where a
listing answers for the whole cluster and only by-id send and purge are wired. Rahdar's queue path reaches drivers
neutrally, but it held a message position as a `long`. Classic's message id is a JMS message id, a string such as
`ID:host-1234-1:1:1:1:7`. Only Artemis provided the transfer staging and acceptance extensions.

## Decision

1. ActiveMQ Classic is the system `activemq`, in its own module `system/activemq`. It registers from declared
   nodes, each with an OpenWire URL and a Jolokia URL (required, because the live broker is found by asking every
   node), through a `ClusterRegistrar`, and runs on the per-node queue path like Artemis.
2. A message id is an opaque string through the platform, every feature, the HTTP API, MCP and the web. A module
   that needs an Artemis number (`sql`, `rr`) parses it at its own edge.
3. `transfer_copied` gains `message_ref text` (expand only; the primary key stays). `message_id` keeps the number,
   or a 64-bit hash of a non-numeric id (the first 8 bytes of its SHA-256); `message_ref` holds the id. A read
   uses `message_ref`, falling back to `message_id`, and a write that hits an existing key checks that the row holds
   the same id, so a hash collision stops the run instead of skipping a message. A later release makes
   `(run_id, message_ref)` the key and drops `message_id`.
4. The pair is keyed from the driver's group, so `HaStateEvaluator` judges a Classic pair as an Artemis one: two
   serving nodes are the critical split-brain state. The topology is the neutral graph view.
5. Classic provides transfer staging and acceptance, so a Classic queue drains into an Artemis queue on the same
   runner, with the same estimate and per-message result.

## Consequences

- Move, copy, delete, dead letters, bulk and transfer work on Classic without a second implementation.
- **Breaking:** API and MCP clients send and read message ids as strings.
- What Classic cannot do (expiry by hand, counter reset, queue settings, taps, routing, request-reply, SQL, broker
  configuration, setup review) is hidden and listed in Supported features from the ledger (ADR-0258).

## Alternatives considered

- **Read Classic as one, like RabbitMQ.** Only by-id send and purge are wired there; each other verb would need a
  second path.
- **Encode Classic ids as numbers in Rahdar.** A lookup table would have to survive restarts and replicas, for no
  gain over a string.
