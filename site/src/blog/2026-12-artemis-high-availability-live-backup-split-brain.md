---
title: "ActiveMQ Artemis high availability and split brain"
description: "How an Artemis live/backup pair decides who serves, why replication can split brain, how quorum voting stops it, and how Rahdar flags two live nodes."
date: 2026-12-07
author: Mahdi Amirabdollahi
tags:
  - artemis
  - high-availability
  - split-brain
  - operations
image: /blog/2026-12-artemis-high-availability-live-backup-split-brain/artemis-topology-light.webp
---

# ActiveMQ Artemis high availability and split brain

An ActiveMQ Artemis high availability pair is two brokers that share one identity: the live one serves clients and the backup waits to take over. With shared store the two are separated by a file lock on a journal they both mount. With replication the backup holds its own copy of the journal, and a quorum vote plus a network check decide whether it may promote itself. Replication can end in split brain when that decision is wrong, shared store almost never does, and both leave you needing to read the real state from the brokers, not from configuration.

## How a live/backup pair decides who is live

A pair is a live broker (called the primary in current Artemis releases, the master in older ones) and a backup configured to replace it. Both carry the same node ID, which is why a console can recognise them as one pair. Only one of them accepts client connections at a time. The backup starts, connects to the cluster and stays passive: it opens no acceptors for clients until it decides to become live.

What differs between the two modes is how the backup learns that the live broker is gone, and how it proves it is allowed to take over.

| | Replication | Shared store |
| --- | --- | --- |
| Where the journal lives | On each broker's own disk, copied by the live broker to the backup | On one shared volume both brokers mount |
| What stops two live nodes | A quorum vote, and optionally a network check | A file lock on the shared journal |
| Can the backup lose messages | Yes, if it was not in sync when the live broker died | No, it reads the same journal |
| What you must provide | A network where a partition is survivable, and enough cluster nodes to vote | A shared file system with correct lock semantics |
| Main failure mode | Split brain | A lock that does not work, or a slow shared volume |

Neither mode is safe in the abstract. Each moves the risk somewhere different.

## Shared store: one journal, one lock

In shared store, both brokers point their journal directories at the same storage (a SAN, or a network file system that supports proper locking). The live broker takes a lock on the journal at startup. The backup keeps trying to take the same lock. When the live broker dies, its lock is released, the backup gets it, loads the journal and starts serving.

The guarantee comes from the lock, so the whole design depends on the lock being honest. Artemis documents that the shared file system must provide locking that works across machines. A volume that lets two brokers both believe they hold the lock is the one way to get two live nodes here, and it is a storage fault, not a broker fault.

The shared volume is a single point of failure unless the storage is itself redundant, and every journal write pays its latency.

## Replication: the backup has its own copy

With replication, the live broker streams its journal changes to the backup, and a persistent message is not acknowledged to the producer until the backup has it. When the pair is healthy, the backup reports that it is replicating and in sync. Then a failover loses nothing that was acknowledged.

Two caveats matter:

- A backup that has just started has to copy the existing journal first. Until it finishes, it is not in sync, and a failover in that window can lose messages. A console should show that state.
- If the backup disappears, the live broker keeps serving. It is then running with no copy of its journal, and the `vote-on-replication-failure` setting controls whether it asks the cluster whether to keep going.

The hard part is not the copy. It is the decision to promote.

## Why replication can split brain

The backup sees only one fact: it stopped hearing from the live broker. That fact has two causes. The live broker may be dead, in which case the backup must take over. Or the network between them may be cut while the live broker is fine and still serving its clients, in which case a promotion creates a second live broker.

If the backup promotes in the second case, there are two live nodes on the same node ID. Each accepts messages into its own journal, so the journals diverge, and merging them is manual work. That is split brain, and it is worse than the outage it was supposed to prevent.

A single pair with nothing else in the cluster has no way to tell the two causes apart. That is the configuration Rahdar's setup review calls the classic: one primary and one backup on quorum voting, where, with only one primary, nobody is left to vote. Artemis logs `AMQ221083: ignoring quorum vote as max cluster size is 1`, and the backup promotes whenever it loses its primary.

## Quorum voting: ask the others

Quorum voting makes the backup ask before it promotes. When it loses the live broker, it asks the other live brokers in the cluster whether they can still see it. If a majority say the live broker is still up, the backup stays passive. If the majority agree it is gone, the backup takes over.

The vote is only worth something when there are voters. Three or more primary/backup pairs give a real majority. With exactly two primaries, one surviving primary decides every vote, which is better than nothing and still fragile. With one pair, there is no vote at all.

Other mitigations sit beside the vote:

- **A network check.** Setting `network-check-list` gives a broker a list of addresses it must be able to reach. A broker that loses all of them concludes that the network problem is on its side and stops, so it does not serve clients or promote itself from an isolated position. This is the usual mitigation for a lone pair.
- **A distributed lock manager.** Recent Artemis releases can use a pluggable lock manager (ZooKeeper is the documented implementation) so that promotion is decided by an external lock, much as shared store does with a file lock, but with replicated journals.

A replication pair with none of these is a split brain waiting for a partition. To check a cluster for exactly this, [Setup review](/guide/setup-review) flags the single replication pair as critical, with the `broker.xml` changes that fix it. It cannot see whether a pinger is configured, because the management API does not expose it, and the finding says so.

## What failover and failback look like for clients

On the client side, failover is a reconnect. A Core client configured for HA learns the topology, including the backup, from the cluster. When its connection to the live broker drops, it retries and then connects to the backup once that has promoted. The retry behaviour is set by connection parameters such as `reconnect-attempts` and `retry-interval`, and a client configured with too few attempts gives up before the backup is ready.

Three things are worth knowing:

- Sessions are recreated on the new broker, and persistent messages the old broker had acknowledged are there if the pair was in sync.
- A transaction that was open at the moment of failure cannot be assumed to have committed, so the application must be able to retry it.
- Non-durable subscriptions and temporary queues do not survive, since they were never journaled.

Failback is the return trip. After the original live broker restarts, it can take its role back, if the backup is configured with `allow-failback`. The restarted broker has to catch up with what the backup wrote while it was serving, then clients move back.

## Read Artemis HA roles from the brokers, not broker.xml

Here is the trap for consoles and dashboards. Your `broker.xml` says which broker is the primary and which is the backup. That describes what the broker was told to do at startup. After a failover, the backup is live and the primary may be stopped, or running as a backup itself. The file did not change. A console that reads roles from configuration shows the wrong picture exactly when it matters.

Rahdar never infers the HA role from configuration. On every cycle it asks every node whether it is active, and the Topology page shows that answer. A pair shares one node ID, with its serving node drawn above the axis and its backup below it, and every state is written in words, with colour as emphasis only.

![Artemis high availability in the Rahdar Topology page: live and backup pairs, with each node's role taken from the node itself](/blog/2026-12-artemis-high-availability-live-backup-split-brain/artemis-topology-light.webp)

The states a pair can show include live and serving, backup replicating and in sync, backup not caught up (the page says a failover now could lose messages), standby, stopped, unreachable and split brain.

## How Rahdar detects two live nodes

If two nodes in one pair both report active, that is split brain, and Rahdar raises a critical alert. The Topology page marks both nodes with a square and turns the pair's axis red.

The naive version of the check has a flaw. Rahdar reads each node in its own call, a few seconds apart. During a planned failover, one node's reading can still say active while the other node's later reading also says active, though the two were never live at the same instant. A check that fires on the first double reading would raise a critical alert on routine maintenance, and an alert that cries wolf gets muted.

So Rahdar requires corroboration, as recorded in ADR-0012. Two nodes of a pair active in the same cycle is suspected. The same finding on the following cycle is critical, and only critical raises the alert. A reading that does not repeat is treated as sampling skew and clears the suspicion. Detection takes about two cycles of the HA tier, and a cycle is 5 seconds by default, so about 10 seconds. The ADR accepts the one-cycle delay because a real split brain persists until someone acts.

Rahdar shows this on one screen, for the whole estate. It is open source, and a star on [GitHub](https://github.com/sudoitir/rahdar) helps other operators find it. It runs from one compose file in a few minutes: see the [quickstart](/guide/quickstart).

Rahdar also has limits here. It reports what the nodes say about themselves, so it can tell you two nodes are live, but it cannot see settings the management API does not expose, such as `network-check-list`, and it says so instead of guessing. The [Artemis guide](/guide/artemis) covers the live and backup roles Rahdar asks of every node, and the [high availability guide](/guide/high-availability#broker-pairs-in-topology) lists every state on the Topology page. What to keep on screen day to day is in [ActiveMQ Artemis dashboard](/blog/2026-12-artemis-dashboard).

## A checklist before you trust a pair

- Know whether you run replication or shared store, and why.
- With replication, run three or more pairs so a vote has a majority, or add a network check and a lock manager.
- With shared store, test that the file system lock holds when two machines compete for it.
- Watch for a backup that is not caught up, since a failover then can lose messages.
- Set client `reconnect-attempts` and `retry-interval` so clients outlast a promotion.
- Read live and backup roles from the nodes, not from the files.

## FAQ

### What is the difference between replication and shared store in Artemis?

With shared store, the live and backup brokers use one journal on a shared volume and a file lock decides who is live. With replication, each broker has its own journal and the live broker copies changes to the backup. Shared store avoids split brain through the lock and needs reliable shared storage. Replication needs no shared storage and needs quorum voting or a network check to avoid split brain.

### What is split brain in ActiveMQ Artemis?

Split brain is two brokers of the same pair both serving clients because the backup promoted while the live broker was still running. It usually follows a network partition between them. Each accepts messages into its own journal, so the journals diverge and must be reconciled by hand.

### How does quorum voting prevent split brain?

When a backup loses its live broker, it asks the other live brokers in the cluster whether they still see it. It promotes only if a majority confirm the live broker is gone. This needs enough brokers to vote, so a lone live/backup pair gets no protection from it and needs a network check or a lock manager.

### Does a failed-over client lose messages?

Persistent messages that the old broker acknowledged are on the backup if the pair was in sync, so they are not lost. A transaction open at the moment of failure may not have committed, and non-durable subscriptions do not survive. Applications should be ready to retry.

<small>Apache ActiveMQ Artemis is a trademark of the Apache Software Foundation. Rahdar is not affiliated with or endorsed by it.</small>
