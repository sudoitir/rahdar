import { useSearch } from '@tanstack/react-router';

import { parseDashboardSearch, type DashboardSearch } from './search.ts';

/** The Dashboard's navigable state (non-negotiable #9), read strictly from the URL; the range picker writes it. */
export const useDashboardSearch = (): DashboardSearch =>
  parseDashboardSearch(useSearch({ strict: false }) as Record<string, unknown>);
