---
name: rahdar-broker-system
description: >
  Use when adding a broker system to Rahdar, giving an existing one (Artemis, ActiveMQ Classic, Kafka, RabbitMQ) a
  feature another already has, or changing a scrape, a poller, a watch or any background read of brokers. Lists the
  seams a system fills on both sides, what to decide for each, and the failure cases to test.
---

# A broker system, and reading brokers in the background

The last system added was followed by a long line of fixes, nearly all in shared screens and seams that still assumed
another one. The seams are listed here so that each is decided, not discovered.

## Backend, in `system.<id>`

A seam is an interface that extends `SystemExtension` (`platform.broker`, `platform.clusters`). For the current list:
`grep -rn "extends SystemExtension" src/main/java`.

- **Every system:** `ConnectionOptions`, `ClusterHealthEvaluator`, `TopologyGraphSource`.
- **Every system but Artemis**, which is probed node by node: `ClusterRegistrar`, `ClusterScrape`, `ReservedNames`.
- **Decide each of the others, and name in the pull request those that do not apply:** `ListVisibility` (what the account cannot see),
  `FlowSampler`, `MessageTaps`, `MessageLookup`, `LogBounds` (a log: a topic, a stream), dead letters
  (`DeadLetterDestinations`, `DeadLetterOrigins`, `DeadLetterTopics`), transfer (`TransferAcceptance`,
  `TransferStaging`), `SetupChecks`, `BacklogBreakdown`, and those one system fills today: `QueueCounters`,
  `QueueSettings`, `DivertSettings`, `MessageExpiry`, `PartialArrivals`.
- The module's descriptor declares its cluster features, so the ledger can say why one is missing.

## Web

- Registration: `features/clusters/registration/systems.tsx` and its `endpoints/`, and the connection fields.
- The system's own pages in `features/<id>/`. Its words belong in that feature's `words.ts` or `columns.ts`.
- **Do not branch on the system's id in shared code.** Can it do this: `useClusterFeature(clusterId, FEATURE.X)`. Does it
  report a rate: the field is null. What is it called: the `kindLabel` in the payload. Some shared files still compare ids,
  and `reportsRates` is deprecated; those are debts, not examples. They were wrong as soon as a system learned to report
  what it had not.

## Background reads

- Each cluster has its own time limit and never waits for another. One slow cluster once delayed the figures and alerts of
  the whole estate.
- **An incomplete pass is marked incomplete.** It deletes no rows and resolves no alert. A complete and empty answer does
  delete the last row; without that the last queue stays for ever.
- A counter that went down is a restart, not a negative rate. The first reading after an outage is not judged.
- Compare ages with the database's clock.
- A system read as one cluster still files resources under members. Key stored state by the node that answered.

## Prove it

On a real broker, with the new system beside the others on every estate and cluster page, answer for each figure:
reported, estimated, not reported, or hidden from this account. Then repeat with:

1. an account with few rights;
2. one node down, and one cluster that is slow to answer;
3. an empty cluster, and the last resource deleted;
4. a broker restarted while Rahdar watches.
