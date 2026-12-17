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
  ...init,
});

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

const nodesOf = (values: ActiveMqFields) =>
  values.nodes.map((n) => ({
    name: n.name.trim(),
    openwireUrl: n.openwireUrl.trim(),
    jolokiaUrl: n.jolokiaUrl.trim(),
  }));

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

/** The form's starting values for a stored connection: never a secret. */
export function activeMqFieldsOf(stored: ActiveMqConnectionDetail): ActiveMqFields {
  return {
    nodes: stored.nodes.map((n) => nodeRow(n)),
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
  const match = /^nodes\[(\d+)\]\.(name|openwireUrl|jolokiaUrl)$/.exec(field);
  return match ? `nodes.${match[1]}.${match[2]}` : null;
}
