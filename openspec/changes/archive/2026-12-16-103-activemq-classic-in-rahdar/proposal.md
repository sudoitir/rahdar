## Why

Operators moving off Apache ActiveMQ Classic have weak tooling and plan a move to Artemis. Rahdar can show both in
one estate and move the backlog safely. The ActiveMQ Classic driver is in OpenBroker; this change makes it a system
Rahdar manages, adds one add-a-cluster flow for every system, and closes the gap that let a typed host reach any
address the Rahdar host can.

## What Changes

- **New system: ActiveMQ Classic.** A broker or a shared-store pair is registered from its declared nodes (OpenWire
  and Jolokia per node). The live broker is found by asking each node; two live on one store is refused at
  registration and raises a critical alert afterwards. Destinations, durable subscriptions, browse (marked as a
  window when the broker bounds it), send, move, copy, delete, dead letters, bulk and transfer work on Classic,
  each previewed and audited. What Classic cannot do appears only under Supported features.
- **Transfer from Classic to Artemis**: a Classic queue's backlog moves to an Artemis queue on another cluster with an
  estimate and a per-message result.
- **One add-a-cluster flow** for Artemis, Kafka, RabbitMQ and ActiveMQ Classic: the system picker, then one form
  (identity, the system's endpoints, credentials, TLS) whose Check shows what will light up and what will not before
  anything is saved.
- **Endpoint policy (security):** every registered or advertised broker address is checked before Rahdar connects.
  Link-local addresses (cloud metadata) and the unspecified address are refused by default; installation settings
  add denied or allowed ranges and denied host patterns; names are resolved again on every connect.
- **Alerts:** Store near limit, Memory near limit and Temp store near limit for Classic, and Split-brain and Node down
  for every system with a pair.
- **BREAKING (HTTP API, MCP):** a message id is a string everywhere, because Classic's is a JMS message id. Clients
  that sent or parsed a number must send and read a string.
- Docs: the product names ActiveMQ (ADR superseding ADR-0201), `NOTICE`, the trademark notice.

## Capabilities

### New Capabilities

- `endpoint-policy`: which broker addresses Rahdar may connect to, and where that is enforced.
- `system-activemq`: ActiveMQ Classic as a managed system.

### Modified Capabilities

- `cluster-registration`: one flow for every system, with a feature preview; Classic registration.
- `message-operations`: opaque message ids; the browse window.
- `message-transfer`: a Classic source.
- `alerting`: node load rules and per-system rule sets.

## Impact

- Backend: a new `system/activemq` module; `platform/broker` (positions, endpoint policy), `platform/clusters`
  (registration preview, pair key), `feature/messages`, `feature/transfer`, `feature/bulk`, `feature/alerting`.
- Database: `system/activemq` tables; `feature/transfer` gains `transfer_copied.message_ref` (expand only).
- Web: `features/clusters/registration/` replaces the three registration forms; message ids are strings.
- Dependency: `openbroker-activemq` and OpenBroker 0.19.0.
- ADRs: 0261 (Classic as a system and opaque positions), 0262 (endpoint policy), 0263 (the product names ActiveMQ,
  superseding 0201).
