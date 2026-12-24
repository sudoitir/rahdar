import { createContext } from 'react';

/** The moment the pointer or the keyboard reads, shared by the charts of one page: each marks the same time. */
export interface ChartCursor {
  /** In ms; null while no chart is read. */
  at: () => number | null;
  move: (at: number | null) => void;
  listen: (listener: () => void) => () => void;
}

/** A store and not state: only a chart whose own moment changed is drawn again. */
export function chartCursor(): ChartCursor {
  let at: number | null = null;
  const listeners = new Set<() => void>();
  return {
    at: () => at,
    move: (next) => {
      if (next === at) return;
      at = next;
      for (const listener of listeners) listener();
    },
    listen: (listener) => {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
  };
}

/** Without a provider a chart keeps its moment to itself. */
export const ChartCursorContext = createContext<ChartCursor | null>(null);
