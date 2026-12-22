# ADR-0294: A refused write marks its own feature, which stays visible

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
   It needs evidence: the broker answered, and what it refused was the account. A broker that is stopped, times out or
   refuses the request's origin has refused nobody, so the feature is unavailable with that reason.
2. **A refusal belongs to the feature its command acted through**, so every command names one, and a step that acts through
   another, such as removing the diverts before their queue, names its own. Only a refused operation counts. A rejected
   sign-in stops everything, reads included, and says nothing about one feature.
3. **A refusal is of one node**, kept in a row of its own, and ends when that node applies a write through the feature. The
   feature is refused while a serving node still refuses it. A node that answers "already so" may not have been sent
   anything, so it ends nothing. A node that is gone or no longer serves does not count, so a failover does not leave a
   refusal nobody can end. Any applied write still shows that the connection can change the broker at all.
4. **A refusal is of one account.** Editing the connection forgets the refusals, on every system. Each row also carries a
   digest of the connection's stored, encrypted accounts and is ignored under others, because a replica of the previous
   release edits a connection without knowing the table.
5. **The server lets a refused feature through.** The broker has the last word, so a client that tries after a grant ends the
   refusal by succeeding. The console disables the control, so there **Check again** does it: it forgets the refusals and has
   every replica read the brokers anew, at most once in ten seconds per cluster.
6. **The database stores `REFUSED` as an unavailable feature whose cause is the account**, and reads it back. The previous release
   reads the same row during a rolling upgrade, and a state it does not know would fail the whole ledger.
7. **The old mark for the whole cluster is ignored**, because it does not say what was refused. The columns stay while a
   supported release still writes them.

## Consequences

- A cluster with an old mark becomes "not yet tried" after the upgrade, and the first attempt settles each feature.
- Only commands that go through `BrokerCommands` and the configuration apply record refusals. A refused purge or message
  move fails with the broker's answer and leaves its control as it was.
- Rotating the encryption key encrypts the accounts anew, so the refusals stop counting and the next attempt of each
  feature settles it.
- An address or a trust store that the previous release edits during a rolling upgrade, with the account unchanged, keeps
  the refusals until **Check again** or the next success.

## Alternatives considered

**One row per cluster, ended when every node accepted in one command.** A retry after the grant writes only where something
is left to do, so it could never end the refusal.

**Let a refusal expire after a time.** The control would come back without anything having changed, and fail again.
