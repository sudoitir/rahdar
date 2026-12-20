# ADR-0275: An ActiveMQ Classic cluster may be a network of brokers

- **Status**: accepted
- **Date**: 2026-12-20
- **Deciders**: Mahdi Amirabdollahi

## Context

ADR-0261 registers ActiveMQ Classic from declared nodes and treats all of them as one shared-store pair: one native id
and pair key for every node, and a registration that refuses any two serving nodes. A review of release 2026.12.8
registered two independent brokers joined by a duplex network connector (each with its own KahaDB store). Both
serve, as they should, and the check failed with "two-serving". A Classic network of brokers is a normal
deployment, and the user decided that it registers as one managed cluster.

## Decision

1. A declared node may name a `storeGroup`. Nodes with the same value share one message store (a shared-store
   pair); a node without one has a store of its own. A group held by a single node, or a malformed value, is refused.
2. The store group is kept in the node's existing native id, so there is no schema change. A node in a group of two
   or more is stored as `store@<the group's OpenWire addresses, lower-case, sorted>`, a node alone as
   `node@<its OpenWire address>`. Reading back, nodes holding an equal native id that starts with `store@` or the
   earlier `shared-store@` form a group, so a cluster registered before this change stays one shared-store group
   until its connection is edited. The connection detail reports `storeGroup` as the name of the group's first node.
3. The driver is told the groups through `activemq.store_groups`, built from the stored native ids. It runs a node
   action on that node's group and reports one cluster member per group.
4. Two serving nodes are a failure only inside one store: at registration, in the scrape's split-brain evidence
   (each store is its own pair key) and in the health verdict. One serving node per store is healthy; a store with
   none while another serves is degraded.
5. The topology draws one group per store and a `network` edge between two brokers joined by a network connector
   bridge, read from `activemq.network-bridge` rows. The strip counts the network links.
6. A queue is carried by the first node of the store whose serving node listed it, so a node action on a queue of a
   network reaches the broker that holds it. An edit that moves a node between stores keeps the node (matched by
   name) and changes its native id.

## Consequences

- No schema change. The API gains `ActiveMqNode.storeGroup`, `ActiveMqConnectionDetail.nodes[].storeGroup` and the
  topology edge kind `network`; clients must handle the new edge kind.
- A network registered as a pair keeps failing until the operator edits the connection and gives each broker its own
  store. A pair keeps working unchanged.
- Discovering a network from one seed and managing network connectors stay out of scope: nodes are declared.

## Alternatives considered

- A cluster-level "topology" choice (pair or network): it cannot express a network in which one broker has a standby.
- One managed cluster per broker: the estate would show one network as several clusters, and the links between them
  would have no home.
- A new column for the store group: the native id already identifies the group, and a column needs a migration.
- Reusing the `federation` edge kind for a network connector: it would misname the link in the API.
