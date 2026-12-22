import type { FiringAlert } from './api.ts';

/** What an alert fires on, from the key the server gives it: a subscription, a node, a subscription on one node. */
export interface AlertSubject {
  /** The subscription's name, or in a virtual host its whole path. */
  subscription?: string;
  /** The node's id. */
  node?: string;
  /** Anything else that has a name of its own, such as what a plugin measures. */
  other?: string;
}

const SUBSCRIPTION = 'subscription:';
const NODE = 'node:';
/** The keys of an alert on the whole cluster and on the console's own host: neither is a name. */
const UNNAMED = new Set(['', 'cluster', 'rahdar']);

export function subjectOf(alert: Pick<FiringAlert, 'subjectKey'>): AlertSubject {
  const key = alert.subjectKey;
  if (UNNAMED.has(key)) return {};
  if (key.startsWith(SUBSCRIPTION)) return { subscription: key.slice(SUBSCRIPTION.length) };
  if (key.startsWith(NODE)) {
    const [node, subscription] = key.slice(NODE.length).split(`/${SUBSCRIPTION}`);
    return subscription === undefined ? { node } : { node, subscription };
  }
  return { other: key.slice(key.indexOf(':') + 1) };
}

/** Whether an alert fires on a subscription. The key holds its name, or the path of its id. */
export function firesOn(alert: Pick<FiringAlert, 'subjectKey'>, name: string, id?: string): boolean {
  const { subscription } = subjectOf(alert);
  return subscription !== undefined && (subscription === name || subscription === id?.slice(id.indexOf('/') + 1));
}
