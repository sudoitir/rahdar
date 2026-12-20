import { randomId } from '@mantine/hooks';

import { pairProblems } from '../../ui/formPairs.ts';
import type { ActiveMqConnection, ActiveMqConnectionDetail, ActiveMqConnectionUpdate } from './api.ts';

/** The most nodes one Classic cluster may declare: a shared-store pair, with room for a network of standbys. */
export const MAX_NODES = 8;
export const DEFAULT_WATCH_SECONDS = 10;

/** One declared node as the form holds it: a name, its two addresses, and an id that outlives its position. */
export interface ActiveMqNodeRow {
  key: string;
  name: string;
  openwireUrl: string;
  jolokiaUrl: string;
  /** The name of the node whose message store this one shares; empty for a node with its own store. */
  sharesStoreWith: string;
}

export interface ActiveMqFields {
  nodes: ActiveMqNodeRow[];
  username: string;
  password: string;
  tlsBundle: string;
  watchIntervalSeconds: string;
}

export const nodeRow = (init: Partial<Omit<ActiveMqNodeRow, 'key'>> = {}): ActiveMqNodeRow => ({
  key: randomId(),
  name: '',
  openwireUrl: '',
  jolokiaUrl: '',
  sharesStoreWith: '',
  ...init,
});

/**
 * The store groups the "shares with" links make: a node linked to another, or one another links to, is in that node's
 * group. Returns each node's group label (the name of its first node in declared order) for every node of a group of
 * two or more, by row index; a node with its own store is absent. A link to a name no node holds is ignored.
 */
export function storeGroupsOf(values: ActiveMqFields): Map<number, string> {
  const rows = values.nodes;
  const parent = rows.map((_, i) => i);
  const find = (i: number): number => {
    if (parent[i] === i) return i;
    const root = find(parent[i]);
    parent[i] = root;
    return root;
  };
  rows.forEach((row, i) => {
    const target = row.sharesStoreWith.trim();
    if (!target) return;
    const j = rows.findIndex((other, k) => k !== i && other.name.trim() === target);
    if (j >= 0) parent[find(i)] = find(j);
  });
  const members = new Map<number, number[]>();
  rows.forEach((_, i) => members.set(find(i), [...(members.get(find(i)) ?? []), i]));
  const out = new Map<number, string>();
  for (const group of members.values()) {
    if (group.length < 2) continue;
    const label = rows[Math.min(...group)].name.trim();
    for (const i of group) out.set(i, label);
  }
  return out;
}

/** What the topology of these nodes is called, in the words the check and the topology page use. */
export function topologyWords(values: ActiveMqFields): string {
  const n = values.nodes.length;
  if (n <= 1) return 'Single broker';
  const grouped = storeGroupsOf(values);
  const sizes = new Map<string, number>();
  for (const label of grouped.values()) sizes.set(label, (sizes.get(label) ?? 0) + 1);
  const shared = sizes.size;
  if (shared === 0) return `Network of ${n} brokers`;
  const brokers = n - grouped.size + shared;
  if (brokers === 1) return n === 2 ? 'Shared-store pair' : `Shared-store group of ${n} nodes`;
  return `Network of ${brokers} brokers, ${shared === 1 ? 'one' : shared} with a shared-store standby`;
}

export const activeMqEmpty = (): ActiveMqFields => ({
  nodes: [nodeRow()],
  username: '',
  password: '',
  tlsBundle: '',
  watchIntervalSeconds: '',
});

export const ACTIVEMQ_PAIRS: [string, string][] = [['username', 'password']];

const OPENWIRE_SCHEMES = ['tcp:', 'ssl:'];
const JOLOKIA_SCHEMES = ['http:', 'https:'];

/** What is wrong with an address that must be `scheme://host[:port]` with one of these schemes, or null. */
function addressProblem(value: string, schemes: string[], example: string): string | null {
  const text = value.trim();
  if (!text) return null;
  const shown = schemes.map((s) => `${s}//`).join(' or ');
  try {
    const url = new URL(text);
    if (!schemes.includes(url.protocol) || !url.hostname)
      return `Start with ${shown} and give a host. For example: ${example}`;
    if (url.username) return 'Put the account in the credentials fields, not in the address.';
  } catch {
    return `Start with ${shown} and give a host. For example: ${example}`;
  }
  return null;
}

const OPENWIRE_EXAMPLE = 'tcp://broker-a:61616';
const JOLOKIA_EXAMPLE = 'http://broker-a:8161/api/jolokia';

/** Whether any address is encrypted, so a TLS bundle has a use. */
export const usesTls = (values: ActiveMqFields): boolean =>
  values.nodes.some((n) => /^(ssl|https):/i.test(n.openwireUrl.trim()) || /^https:/i.test(n.jolokiaUrl.trim()));

/** Whether the connection carries an account in the clear: a user over an address that is not encrypted. */
export const sendsPlaintext = (values: ActiveMqFields): boolean =>
  values.username !== '' &&
  values.nodes.some((n) => /^(tcp|http):/i.test(n.openwireUrl.trim()) || /^http:/i.test(n.jolokiaUrl.trim()));

const addressesOf = (values: ActiveMqFields): string[] =>
  values.nodes.flatMap((n) => [n.openwireUrl.trim(), n.jolokiaUrl.trim()]);

const sameList = (a: string[], b: string[]): boolean => a.length === b.length && a.every((x, i) => x === b[i]);

/**
 * Whether the stored password must be entered again, as the server decides it: the connection now goes to other
 * addresses or as another user, or none is stored. A stored secret is never sent anywhere new. Always true for a
 * registration with an account, which stores none.
 */
export function secretRequired(values: ActiveMqFields, stored: ActiveMqConnectionDetail | null): boolean {
  if (!values.username) return false;
  if (!stored?.secretStored) return true;
  const known = stored.nodes.flatMap((n) => [n.openwireUrl, n.jolokiaUrl]);
  return !sameList(addressesOf(values), known) || values.username !== (stored.username ?? '');
}

function nodeProblems(values: ActiveMqFields): Record<string, string> {
  const problems: Record<string, string> = {};
  if (values.nodes.length === 0) {
    problems['nodes.0.name'] = 'Add at least one node.';
    return problems;
  }
  const seen = new Set<string>();
  values.nodes.forEach((n, i) => {
    const name = n.name.trim();
    if (!name) problems[`nodes.${i}.name`] = 'Name the node.';
    else if (seen.has(name)) problems[`nodes.${i}.name`] = 'Another node has this name. Give each node its own.';
    seen.add(name);

    const shares = n.sharesStoreWith.trim();
    if (shares && !values.nodes.some((other, k) => k !== i && other.name.trim() === shares)) {
      problems[`nodes.${i}.sharesStoreWith`] =
        `${shares} is no longer in this list. Choose another node, or Its own store.`;
    }

    const openwire = n.openwireUrl.trim();
    if (!openwire) problems[`nodes.${i}.openwireUrl`] = 'Enter the OpenWire URL: tcp:// or ssl://.';
    else {
      const issue = addressProblem(openwire, OPENWIRE_SCHEMES, OPENWIRE_EXAMPLE);
      if (issue) problems[`nodes.${i}.openwireUrl`] = issue;
    }

    const jolokia = n.jolokiaUrl.trim();
    if (!jolokia) {
      problems[`nodes.${i}.jolokiaUrl`] = 'Enter the Jolokia URL. Every node is asked which one serves.';
    } else {
      const issue = addressProblem(jolokia, JOLOKIA_SCHEMES, JOLOKIA_EXAMPLE);
      if (issue) problems[`nodes.${i}.jolokiaUrl`] = issue;
    }
  });
  return problems;
}

/** What is wrong with the values as they stand, by field; the form can be sent only when this is empty. */
export function activeMqProblems(
  values: ActiveMqFields,
  stored: ActiveMqConnectionDetail | null = null,
): Record<string, string> {
  const problems = nodeProblems(values);
  const interval = values.watchIntervalSeconds.trim();
  if (interval && !(/^\d+$/.test(interval) && Number(interval) >= 1)) {
    problems.watchIntervalSeconds = 'Enter a whole number of seconds, at least 1.';
  }
  if (stored) {
    if (secretRequired(values, stored) && !values.password) {
      problems.password = 'Enter the password again: the connection changed.';
    }
    return problems;
  }
  return {
    ...problems,
    ...pairProblems(
      {
        name: 'username',
        value: values.username,
        missing: 'Enter the user name for this password, or clear the password.',
      },
      {
        name: 'password',
        value: values.password,
        missing: 'Enter the password for this user name, or clear the user name.',
      },
    ),
  };
}

/** The nodes as sent: a node of a store group names its group; a node with its own store sends none. */
const nodesOf = (values: ActiveMqFields) => {
  const groups = storeGroupsOf(values);
  return values.nodes.map((n, i) => ({
    name: n.name.trim(),
    openwireUrl: n.openwireUrl.trim(),
    jolokiaUrl: n.jolokiaUrl.trim(),
    ...(groups.has(i) ? { storeGroup: groups.get(i) } : {}),
  }));
};

const intervalOf = (values: ActiveMqFields) => {
  const interval = values.watchIntervalSeconds.trim();
  return interval ? { watchIntervalSeconds: Number(interval) } : {};
};

/** The connection these values describe, ready to check and register. */
export function activeMqConnection(values: ActiveMqFields): ActiveMqConnection {
  return {
    system: 'activemq',
    nodes: nodesOf(values),
    ...(values.username ? { credentials: { username: values.username, password: values.password } } : {}),
    ...(usesTls(values) && values.tlsBundle ? { tlsBundle: values.tlsBundle } : {}),
    ...intervalOf(values),
  };
}

/**
 * The update these values describe for a stored connection: always the whole node list and account, so a change is
 * seen. A password left empty keeps the stored one, and an emptied bundle is sent as an empty string, which clears it.
 */
export function activeMqUpdate(values: ActiveMqFields): ActiveMqConnectionUpdate {
  return {
    system: 'activemq',
    nodes: nodesOf(values),
    credentials: { username: values.username, password: values.password },
    tlsBundle: usesTls(values) ? values.tlsBundle : '',
    ...intervalOf(values),
  };
}

/**
 * The rows of a stored connection. In each stored group the first node shares with the second and every other node with
 * the first, so the links read back as the group they came from.
 */
function storedRows(stored: ActiveMqConnectionDetail): ActiveMqNodeRow[] {
  const members = new Map<string, string[]>();
  for (const n of stored.nodes)
    if (n.storeGroup) members.set(n.storeGroup, [...(members.get(n.storeGroup) ?? []), n.name]);
  return stored.nodes.map((n) => {
    const group = n.storeGroup ? members.get(n.storeGroup) : undefined;
    let shares = '';
    if (group && group.length > 1) shares = n.name === group[0] ? group[1] : group[0];
    return nodeRow({ name: n.name, openwireUrl: n.openwireUrl, jolokiaUrl: n.jolokiaUrl, sharesStoreWith: shares });
  });
}

/** The form's starting values for a stored connection: never a secret. */
export function activeMqFieldsOf(stored: ActiveMqConnectionDetail): ActiveMqFields {
  return {
    nodes: storedRows(stored),
    username: stored.username ?? '',
    password: '',
    tlsBundle: stored.tlsBundle ?? '',
    watchIntervalSeconds: String(stored.watchIntervalSeconds),
  };
}

/**
 * The form path of a field the server named in a refusal, such as `nodes[0].jolokiaUrl`, or null for one the form
 * does not show.
 */
export function activeMqFieldPath(field: string): string | null {
  const match = /^nodes\[(\d+)\]\.(name|openwireUrl|jolokiaUrl|storeGroup)$/.exec(field);
  if (!match) return null;
  return `nodes.${match[1]}.${match[2] === 'storeGroup' ? 'sharesStoreWith' : match[2]}`;
}
