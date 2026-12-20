import { quoteLiteral } from './queryEdits.ts';
import { formatSearchFragment } from './searchFragment.ts';

/** Always double-quoted, so a queue named `order`, `limit` or `select` is still read as a name. */
const quoteSubscription = (name: string) => `"${name.replaceAll('"', '""')}"`;

/**
 * Where "Search messages" on a queue, topic or stream leads (ADR-0274): the search page with the query for that
 * destination on that cluster written into the editor. The query travels in the address fragment, so nothing is sent
 * to the server and nothing runs until the operator presses Run.
 */
export function searchLocation(cluster: string, subscription: string): { to: '/search'; hash: string } {
  const query = `SELECT * FROM ${quoteSubscription(subscription)} WHERE cluster = ${quoteLiteral(cluster)}`;
  return { to: '/search', hash: formatSearchFragment({ q: query }) };
}

/** The same address as one string, for a link that is not the router's. */
export function searchHref(cluster: string, subscription: string): string {
  const { to, hash } = searchLocation(cluster, subscription);
  return `${to}#${hash}`;
}
