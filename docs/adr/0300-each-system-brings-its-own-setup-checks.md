# ADR-0300: Each system brings its own setup checks

**Status:** Accepted (amends 0106)

## Context

The setup review found the mistakes in an Artemis cluster that cost data at the next failure. Kafka has its own, as silent
and as common: a topic with one replica, a minimum that lets a record live on one broker, a cluster anyone may write to.
Findings, accepted risks, the alert and the screen say nothing that only Artemis has. Only the reading and the rules do.

## Decision

A system provides `SetupChecks`: it reads a cluster's nodes and answers with findings, what it could not judge, and what it
looked at. The review stores and shows the answer, at `/clusters/{id}/setup-review` for every system that has checks.

- **Kafka** is read once for the brokers' settings, and in pages for topics with two of their settings and for partitions
  with their replicas. The rules are a pure function of that, as those of Artemis are.
- **The parts fail on their own.** An account that may not read the brokers' settings still gets its topics reviewed.
- **A finding ends when it is judged again and not found.** A rule that could not run says so (`skipped`), and so does a
  topic or broker that could not be read (`unread`); what was found there before stands. Otherwise an account that loses a
  right, or a broker that is down, would look like a repair and end the alert.
- **A setting that the brokers do not report is not taken for unset.** Kafka gives an authorizer that is not set as an empty
  value, and hides a setting it does not know itself, such as `allow.everyone.if.no.acl.found`, so no rule reads that one.
- **One finding for each mistake**, naming ten topics and counting the rest. A cluster with a thousand such topics has one
  thing to decide.

## Consequences

Accepting a risk accepts it for the topics that come later as well, because the finding is about the cluster.

A rule on `SETUP_RISK` for all clusters fires for Kafka clusters too from the first review after the upgrade.
