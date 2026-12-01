import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook, waitFor } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import type { ReactNode } from 'react';
import { describe, expect, it } from 'vitest';

import { server } from '../../test/setup.ts';
import { ARTEMIS_HEALTHY } from '../../test/topologyGraphs.ts';
import { keys, useTopologyGraph } from './api.ts';

describe('useTopologyGraph', () => {
  it('does not poll: the stream and a returning tab refresh it, since the read walks every partition', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    server.use(http.get('*/api/v1/clusters/c1/topology/graph', () => HttpResponse.json(ARTEMIS_HEALTHY)));
    const { result } = renderHook(() => useTopologyGraph('c1'), {
      wrapper: ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    });
    await waitFor(() => expect(result.current.data).toBeDefined());

    const [observer] = client.getQueryCache().find({ queryKey: keys.topologyGraph('c1') })!.observers;
    expect(observer.options.refetchInterval).toBeUndefined();
    expect(observer.options.refetchOnWindowFocus).toBe(true);
    expect(observer.options.refetchOnReconnect).toBe(true);
  });
});
