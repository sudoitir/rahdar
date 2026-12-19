import { useState, type ReactNode } from 'react';
import { act, renderHook } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { describe, expect, it, vi } from 'vitest';

import { EventSourceStub } from '../../test/setup.ts';
import { CONTRACT, defineFeature, type RahdarFeature, type TopicHandler } from '../feature.ts';
import { FeatureProvider } from '../FeatureProvider.tsx';
import { useEstateStream } from './useEstateStream.ts';
import { useClusterStream, useStreamStatus } from './useClusterStream.ts';

const notes = (handler: TopicHandler) =>
  defineFeature({ contract: CONTRACT, id: 'acme-notes', estateStreamTopics: { 'acme-notes': handler } });
const audit = (handler: TopicHandler) =>
  defineFeature({ contract: CONTRACT, id: 'acme-audit', estateStreamTopics: { 'acme-audit': handler } });

function wrapperFor(features: RahdarFeature[], qc?: QueryClient) {
  return function Wrapper({ children }: { children: ReactNode }) {
    const [client] = useState(
      () => qc ?? new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 } } }),
    );
    return (
      <QueryClientProvider client={client}>
        <FeatureProvider features={features}>{children}</FeatureProvider>
      </QueryClientProvider>
    );
  };
}

describe('useEstateStream', () => {
  it('opens one source for every topic the enabled features list', async () => {
    renderHook(() => useEstateStream(), { wrapper: wrapperFor([notes(vi.fn()), audit(vi.fn())]) });

    await vi.waitFor(() => expect(EventSourceStub.instances).toHaveLength(1));
    expect(EventSourceStub.instances[0]?.url).toBe('/api/v1/estate/stream?topics=acme-audit%2Cacme-notes');
  });

  it('opens nothing when no feature lists an estate topic', async () => {
    const plain = defineFeature({ contract: CONTRACT, id: 'resources', streamTopics: { subscriptions: vi.fn() } });
    renderHook(() => useEstateStream(), { wrapper: wrapperFor([plain]) });
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 20));
    });

    expect(EventSourceStub.instances).toHaveLength(0);
  });

  it("hands a frame to its feature's handler with the cluster its envelope names", async () => {
    const handler = vi.fn<TopicHandler>();
    renderHook(() => useEstateStream(), { wrapper: wrapperFor([notes(handler)]) });
    await vi.waitFor(() => expect(EventSourceStub.instances).toHaveLength(1));

    const envelope = { topic: 'acme-notes', clusterId: 'c2', ts: 1 };
    await act(async () => {
      EventSourceStub.emit('acme-notes', envelope);
    });

    expect(handler).toHaveBeenCalledWith(expect.objectContaining({ clusterId: 'c2', data: JSON.stringify(envelope) }));
  });

  it('hands the handler the unwrapped data string and the cluster of a frame that carries data', async () => {
    const handler = vi.fn<TopicHandler>();
    renderHook(() => useEstateStream(), { wrapper: wrapperFor([notes(handler)]) });
    await vi.waitFor(() => expect(EventSourceStub.instances).toHaveLength(1));

    await act(async () => {
      EventSourceStub.emit('acme-notes', { topic: 'acme-notes', clusterId: 'c3', ts: 1, data: { run: 7 } });
    });

    expect(handler).toHaveBeenCalledWith(expect.objectContaining({ clusterId: 'c3', data: '{"run":7}' }));
  });

  it('reports into the status store the cluster stream shares, and clears it on unmount', async () => {
    const header = renderHook(() => useStreamStatus(), { wrapper: wrapperFor([]) });
    const estate = renderHook(() => useEstateStream(), { wrapper: wrapperFor([notes(vi.fn())]) });
    await vi.waitFor(() => expect(header.result.current).toBe('live'));

    // A failing cluster stream is the worst of the two: the estate's own live stream does not hide it.
    const cluster = renderHook(() => useClusterStream('c1', ['topology']), { wrapper: wrapperFor([]) });
    await act(async () => {
      await Promise.resolve();
    });
    await act(async () => {
      EventSourceStub.instances.at(-1)?.onerror?.();
    });
    expect(header.result.current).toBe('reconnecting');
    cluster.unmount();
    expect(header.result.current).toBe('live');

    estate.unmount();
    expect(header.result.current).toBeNull();
  });

  it("invalidates the prefix of every listening feature's id on resync", async () => {
    const qc = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 } } });
    const invalidate = vi.spyOn(qc, 'invalidateQueries');
    renderHook(() => useEstateStream(), { wrapper: wrapperFor([notes(vi.fn()), audit(vi.fn())], qc) });
    await vi.waitFor(() => expect(EventSourceStub.instances).toHaveLength(1));

    await act(async () => {
      EventSourceStub.emit('resync', Date.now());
    });

    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['acme-notes'] });
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['acme-audit'] });
  });

  it('stops retrying when no open has ever succeeded, and tries again when the tab is used', async () => {
    // A refusal (400 once no plugin declares the topic) shows as an error with no open: retrying never mends it.
    const original = window.EventSource;
    class NeverOpens extends EventSourceStub {
      constructor(url: string) {
        super(url);
        Object.defineProperty(this, 'onopen', { get: () => null, set: () => {} });
      }
    }
    window.EventSource = NeverOpens as unknown as typeof EventSource;
    vi.useFakeTimers();
    try {
      const header = renderHook(() => useStreamStatus(), { wrapper: wrapperFor([]) });
      renderHook(() => useEstateStream(), { wrapper: wrapperFor([notes(vi.fn())]) });
      for (let attempt = 0; attempt < 3; attempt += 1) {
        await act(async () => {
          EventSourceStub.instances.at(-1)?.onerror?.();
          await vi.advanceTimersByTimeAsync(31_000);
        });
      }
      const opened = EventSourceStub.instances.length;
      expect(header.result.current).toBe('offline');

      await act(async () => {
        await vi.advanceTimersByTimeAsync(120_000);
      });
      expect(EventSourceStub.instances).toHaveLength(opened);

      await act(async () => {
        window.dispatchEvent(new Event('focus'));
      });
      expect(EventSourceStub.instances).toHaveLength(opened + 1);
      expect(header.result.current).toBe('connecting');
    } finally {
      vi.useRealTimers();
      window.EventSource = original;
    }
  });

  it('keeps retrying by itself once it has been live, and returns to live when the server is back', async () => {
    // A restart of the server: the first open succeeds, then every attempt fails for a while.
    const original = window.EventSource;
    let serverUp = true;
    class Restarting extends EventSourceStub {
      constructor(url: string) {
        super(url);
        if (!serverUp) Object.defineProperty(this, 'onopen', { get: () => null, set: () => {} });
      }
    }
    window.EventSource = Restarting as unknown as typeof EventSource;
    vi.useFakeTimers();
    try {
      const header = renderHook(() => useStreamStatus(), { wrapper: wrapperFor([]) });
      renderHook(() => useEstateStream(), { wrapper: wrapperFor([notes(vi.fn())]) });
      await act(async () => {
        await vi.advanceTimersByTimeAsync(0);
      });
      expect(header.result.current).toBe('live');

      serverUp = false;
      for (let attempt = 0; attempt < 6; attempt += 1) {
        const before = EventSourceStub.instances.length;
        await act(async () => {
          EventSourceStub.instances.at(-1)?.onerror?.();
          await vi.advanceTimersByTimeAsync(31_000);
        });
        // Never stops: each failure is followed by another attempt, with no focus event.
        expect(EventSourceStub.instances.length).toBeGreaterThan(before);
      }
      expect(header.result.current).toBe('offline');

      serverUp = true;
      await act(async () => {
        EventSourceStub.instances.at(-1)?.onerror?.();
        await vi.advanceTimersByTimeAsync(31_000);
      });
      expect(header.result.current).toBe('live');
    } finally {
      vi.useRealTimers();
      window.EventSource = original;
    }
  });
});
