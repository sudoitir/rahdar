import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook, waitFor } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { searchStreamUrl, useSearchFields, useSearchHistory, useSearchPlan, useStartSearch } from './api.ts';

const SECRET = "SELECT * FROM orders WHERE body->>'card' = '4111 1111'";
const fetchMock = vi.fn();

function wrapper({ children }: { children: ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return createElement(QueryClientProvider, { client }, children);
}

beforeEach(() => {
  fetchMock.mockReset();
  fetchMock.mockImplementation(() =>
    Promise.resolve(
      new Response(JSON.stringify({ items: [], data: [], next: null, sampled: 0, clusters: 0 }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    ),
  );
  vi.stubGlobal('fetch', fetchMock);
});
afterEach(() => vi.unstubAllGlobals());

describe('the Message search API calls', () => {
  it('never put the query text in a request URL', async () => {
    const plan = renderHook(() => useSearchPlan(SECRET), { wrapper });
    const start = renderHook(() => useStartSearch(), { wrapper });
    const fields = renderHook(
      () => useSearchFields({ from: SECRET, clusterIds: null, kind: 'VALUE', field: SECRET, prefix: SECRET }),
      { wrapper },
    );
    const history = renderHook(() => useSearchHistory('2026-12-19T10:00:00Z'), { wrapper });
    start.result.current.mutate({ query: SECRET, mode: 'RUN' });
    await waitFor(() => expect(fetchMock.mock.calls.length).toBeGreaterThanOrEqual(4));
    await waitFor(() => expect(plan.result.current.isFetching).toBe(false));
    await waitFor(() => expect(fields.result.current.isFetching).toBe(false));
    await waitFor(() => expect(history.result.current.isFetching).toBe(false));

    const urls = fetchMock.mock.calls.map(([url]) => String(url));
    expect(urls.some((u) => u.endsWith('/sql/plan'))).toBe(true);
    expect(urls.some((u) => u.endsWith('/sql/query'))).toBe(true);
    for (const url of urls) {
      expect(decodeURIComponent(url)).not.toContain('card');
      expect(decodeURIComponent(url)).not.toContain('4111');
    }
    const body = fetchMock.mock.calls.find(([url]) => String(url).endsWith('/sql/plan'))?.[1] as RequestInit;
    expect(JSON.parse(body.body as string)).toEqual({ query: SECRET });
  });

  it('reads the stream with the ticket only', () => {
    expect(searchStreamUrl('a b')).toBe('/api/v1/sql/stream?ticket=a%20b');
  });
});
