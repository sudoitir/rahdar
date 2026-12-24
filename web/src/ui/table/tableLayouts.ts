import { createContext } from 'react';

import type { TableState } from './tableState.ts';

/**
 * The columns an open saved view gives the tables on the page, by storage key. While one is open a table starts from
 * the view's columns, or the viewer's own where the view says nothing, and a change is not kept: it belongs to the view
 * until the viewer saves it there. `id` changes when the tables must start again.
 */
export const TableLayouts = createContext<{ id: string; layouts: Readonly<Record<string, unknown>> } | null>(null);

const shown = new Map<string, TableState>();
const listeners = new Set<() => void>();
let snapshot: ReadonlyMap<string, TableState> = new Map();

function changed() {
  snapshot = new Map(shown);
  for (const listener of listeners) listener();
}

/** Says what a table on the page looks like now; the result takes it off the page. */
export function showLayout(storageKey: string, state: TableState): () => void {
  shown.set(storageKey, state);
  changed();
  return () => {
    // The next state of the same table may already stand here.
    if (shown.get(storageKey) !== state) return;
    shown.delete(storageKey);
    changed();
  };
}

/** What the tables on the page look like now, by storage key; the same object until one changes. */
export const shownLayouts = () => snapshot;

export function onLayouts(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}
