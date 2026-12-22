# ADR-0291: A refused write marks its own feature, which stays visible

- **Status**: accepted
- **Date**: 2026-12-22
- **Deciders**: Mahdi Amirabdollahi
- **Amends**: [ADR-0049](0049-cluster-wide-topology-mutation.md) (D5: evidence of a refusal was kept for the whole cluster),
  [ADR-0258](0258-a-clusters-features-come-from-one-ledger.md) (a fifth state, and "Allow a new attempt" is replaced)

## Context

When the broker refused one management write, every feature that changes the cluster disappeared: the refusal was stored
for the cluster, and every write feature needed it to be absent. Brokers grant rights one operation at a time, so an account
that may not create a divert may well delete a queue. And a missing right is not something the cluster cannot do.

## Decision

1. **`REFUSED` is a state of its own**: the cluster can do it, the broker does not let the connection's account. It is
   shown, disabled, with the reason and the grant. What the cluster cannot do at all still speaks first.
2. **A refusal belongs to the feature its command acted through**, so every command names one. When some nodes refuse and
   others accept, the feature is refused. A success still counts for the whole connection: it shows that the connection can
   write, and claims nothing a refusal would contradict.
3. **The server lets a refused feature through.** The broker has the last word, so a client that tries after a grant ends the
   refusal by succeeding. The console disables the control, so there **Check again** does it: it forgets the refusals and has
   every replica read the brokers anew, at most once in ten seconds per cluster.
4. **The database stores `REFUSED` as an unavailable feature with a missing right**, and reads it back. The previous release
   reads the same row during a rolling upgrade, and a state it does not know would fail the whole ledger.
5. **The old mark for the whole cluster is ignored**, because it does not say what was refused. The columns stay while a
   supported release still writes them.

## Consequences

- A cluster with an old mark becomes "not yet tried" after the upgrade, and the first attempt settles each feature.
- Only commands that go through `BrokerCommands` and the configuration apply record refusals. A refused purge or message
  move fails with the broker's answer and leaves its control as it was.

## Alternatives considered

**Let a refusal expire after a time.** The control would come back without anything having changed, and fail again.
