import type { NodePair } from '../../kernel/lanes/api.ts';
import type { ClusterOverviewView } from './api.ts';

/**
 * The overview's nodes under the names Topology gives them. A system whose nodes have numbers names them by number in the
 * overview ("1") and by name in Topology ("broker-1"): unmatched, the state of a node that is not well would be lost.
 */
export function namedAsPaired(
  nodes: ClusterOverviewView['nodes'],
  pairs: readonly NodePair[],
): ClusterOverviewView['nodes'] {
  const names = new Map(pairs.flatMap((p) => p.endpoints.map((e) => [e.artemisNodeId, e.name])));
  const known = new Set(names.values());
  return {
    ...nodes,
    items: nodes.items.map((n) => (known.has(n.name) ? n : { ...n, name: names.get(n.name) ?? n.name })),
  };
}

/** A host and its port: "broker-1:61616" or "[fe80::1]:61616", and no bare IPv6 address, whose end is no port. */
const HOST_PORT = /^(\[[^\]]+\]|[^:]+)(:\d+)$/;

/**
 * How the nodes of a cluster are written beside each other: without the port when every one of them has the same, which
 * tells no two of them apart. The full name stays the title and the accessible name.
 */
export function nodeNamer(names: readonly string[]): (name: string) => string {
  const ports = new Set(names.map((name) => HOST_PORT.exec(name)?.[2]));
  const same = ports.size === 1 && !ports.has(undefined);
  return (name) => (same ? (HOST_PORT.exec(name)?.[1] ?? name) : name);
}
