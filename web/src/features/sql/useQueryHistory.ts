import { useInfiniteQuery, type UseInfiniteQueryResult, type InfiniteData } from '@tanstack/react-query';

import { request, type ApiError } from '../../kernel/api/request.ts';
import { keys, type SearchHistoryPage } from './api.ts';

/** Where the console of earlier releases kept its history, in this browser. Nothing reads it any more. */
const LEGACY_KEY = 'rahdar.sql.history';

/** Removes the history an earlier release left in this browser: it is kept on the server now, for 30 days. */
export function clearLegacyHistory(): void {
  try {
    globalThis.localStorage.removeItem(LEGACY_KEY);
  } catch {
    // Storage is unavailable; there is nothing to clear.
  }
}

/**
 * The caller's own history, newest first, 50 entries a page (design 1.5). The server records a search when it ends,
 * so the page invalidates `keys.searchHistory` when a run is done; nothing is recorded from the browser.
 */
export function useQueryHistory(enabled = true): UseInfiniteQueryResult<InfiniteData<SearchHistoryPage>, ApiError> {
  return useInfiniteQuery({
    queryKey: [...keys.searchHistory, 'pages'],
    enabled,
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam, signal }) => {
      const params = new URLSearchParams({ limit: '50' });
      if (pageParam) params.set('before', pageParam);
      return request<SearchHistoryPage>(`/sql/history?${params}`, { signal });
    },
    getNextPageParam: (page) => page.next ?? undefined,
  });
}
