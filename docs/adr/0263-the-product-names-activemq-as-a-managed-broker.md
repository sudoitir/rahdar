# ADR-0263: The product names ActiveMQ as a managed broker

- **Status**: accepted
- **Date**: 2026-12-16
- **Deciders**: Mahdi Amirabdollahi
- **Supersedes**: [ADR-0201](0201-the-product-is-rahdar-and-the-broker-sdk-is-openbroker.md)

## Context

ADR-0201 named the product Rahdar and the SDK OpenBroker, and its rule 7 kept "Artemis" only as the name of a
broker the product manages, as nominative use. Rahdar now manages Apache ActiveMQ Classic too, so "ActiveMQ" names
a second broker of the same foundation.

## Decision

Every decision of ADR-0201 stands, restated here so this record is whole, with rule 7 widened:

1. The product is **Rahdar** and the broker SDK is **OpenBroker**; every identity ADR-0201 lists keeps its name.
2. The product name lives only in `Branding.java` and `web/src/branding.ts` where code shows it.
3. "Artemis", "ActiveMQ" (ActiveMQ Classic) and "Kafka" name only the brokers Rahdar manages, as nominative use;
   `NOTICE`, the README, the tagline and the About dialog say so, and none of them names the product.

## Consequences

- `NOTICE` and the trademark notice name ActiveMQ among the brokers described as nominative use.
- The product's description names ActiveMQ Classic beside Kafka, RabbitMQ and Artemis.

## Alternatives considered

- **Amend ADR-0201 in place.** An accepted decision is superseded, never edited.
