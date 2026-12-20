import type { SubscriptionView } from './api.ts';

/**
 * The id a move or a transfer names as its target: the picked row's own id, so a queue whose address has another name is
 * found as it is; a name typed by hand has only its name to build an id from.
 */
export function targetIdOf(
  picked: SubscriptionView | null,
  typed: string,
  subscriptionId: (name: string) => string,
): string {
  const name = typed.trim();
  return picked && picked.name === name ? picked.id : subscriptionId(name);
}
