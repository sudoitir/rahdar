import { createContext, type ReactNode } from 'react';

/** One item of a resource's action menu, as the command palette offers it. */
export interface CollectedAction {
  label: string;
  icon?: ReactNode;
  tone?: 'danger';
  /** Why it is unavailable, or that it is not proven yet. */
  hint: string | null;
  /** What choosing it in the menu does: opens its dialog or page, or explains why it cannot. */
  select: () => void;
}

/** Takes an item under its id; null takes it away. */
export type CollectAction = (id: string, action: CollectedAction | null) => void;

/**
 * Set where a resource's actions are listed somewhere other than in a menu: `ActionMenuItem` then hands over what it
 * would have drawn. So an action is written once, a plugin's too, and is found both in its row's menu and by typing it.
 */
export const ActionCollectorContext = createContext<CollectAction | null>(null);
