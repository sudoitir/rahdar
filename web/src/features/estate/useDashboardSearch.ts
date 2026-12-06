import { useNavigate, useSearch } from '@tanstack/react-router';

import { parseDashboardSearch, type DashboardSearch } from './search.ts';

/** A change to the Dashboard's search: `undefined` removes a key. */
export type DashboardSearchPatch = { [K in keyof DashboardSearch]?: DashboardSearch[K] | undefined };

/**
 * The Dashboard's navigable state (non-negotiable #9) read strictly from the URL, and a writer that changes only the
 * keys it is given. It navigates to `.`, which keeps the scroll (the router resets it for any other target).
 */
export function useDashboardSearch(): { search: DashboardSearch; update: (patch: DashboardSearchPatch) => void } {
  const raw = useSearch({ strict: false }) as Record<string, unknown>;
  const navigate = useNavigate();
  return {
    search: parseDashboardSearch(raw),
    update: (patch) => {
      void navigate({
        to: '.',
        search: (prev: Record<string, unknown>) => ({ ...prev, ...patch }),
      });
    },
  };
}
