import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { act, renderHook } from '@testing-library/react';

import { EventSourceStub, server } from '../../test/setup.ts';
import { MAX_FOLLOW_ROWS, useLogTail } from './useLogTail.ts';

const RESOURCE = 'kafka.group-topic/orders';
const emit = (type: string, data: unknown) => act(() => EventSourceStub.emit(type, data));

const record = (offset: number, partition = 0) => ({
  row: { position: String(offset), partition, size: 1, headerCount: 0, tombstone: false },
  headers: [],
});

let frames: FrameRequestCallback[] = [];
const frame = () =>
  act(() => {
    frames.splice(0).forEach((callback) => callback(0));
  });

let posted: unknown;
beforeEach(() => {
  frames = [];
  posted = undefined;
  vi.spyOn(globalThis, 'requestAnimationFrame').mockImplementation((callback) => frames.push(callback));
  vi.spyOn(globalThis, 'cancelAnimationFrame').mockImplementation(() => undefined);
  server.use(
    http.post('*/api/v1/clusters/c1/resources/kafka.group-topic/orders/messages/tail', async ({ request }) => {
      posted = await request.json();
      return HttpResponse.json({ ticket: 't-1', partitions: [0] });
    }),
  );
});
afterEach(() => vi.restoreAllMocks());

async function following(props: { enabled?: boolean; partition?: number; filter?: string } = {}) {
  const hook = renderHook((p: typeof props) => useLogTail('c1', RESOURCE, { enabled: true, ...p }), {
    initialProps: props,
  });
  await vi.waitFor(() => expect(EventSourceStub.instances).toHaveLength(1));
  await vi.waitFor(() => expect(hook.result.current.status).toBe('following'));
  return hook;
}

describe('useLogTail', () => {
  it('posts what to follow, opens the stream by ticket and says it is following', async () => {
    const hook = await following({ partition: 3, filter: "key = 'a'" });
    expect(posted).toEqual({ partition: 3, filter: "key = 'a'" });
    expect(EventSourceStub.instances[0].url).toBe(
      '/api/v1/clusters/c1/resources/kafka.group-topic/orders/messages/tail/stream?ticket=t-1',
    );
    expect(hook.result.current.records).toEqual([]);
  });

  it('keeps records newest first, written once per frame', async () => {
    const hook = await following();
    emit('record', record(1));
    emit('record', record(2));
    expect(hook.result.current.records).toEqual([]);
    await frame();
    expect(hook.result.current.records.map((r) => r.row.position)).toEqual(['2', '1']);
  });

  it('holds records while paused, counts them, and releases them newest first on resume', async () => {
    const hook = await following();
    emit('record', record(1));
    await frame();
    act(() => hook.result.current.pause());
    emit('record', record(2));
    emit('record', record(3));
    await frame();
    expect(hook.result.current.waiting).toBe(2);
    expect(hook.result.current.records.map((r) => r.row.position)).toEqual(['1']);
    act(() => hook.result.current.resume());
    expect(hook.result.current.records.map((r) => r.row.position)).toEqual(['3', '2', '1']);
    expect(hook.result.current.waiting).toBe(0);
    expect([...hook.result.current.releasedKeys]).toEqual(['0:3', '0:2']);
  });

  it('keeps the newest ${MAX_FOLLOW_ROWS} records and says it dropped the rest', async () => {
    const hook = await following();
    for (let batch = 0; batch < 3; batch++) {
      for (let i = 0; i < 400; i++) emit('record', record(batch * 400 + i));
      await frame();
    }
    expect(hook.result.current.records).toHaveLength(MAX_FOLLOW_ROWS);
    expect(hook.result.current.records[0].row.position).toBe('1199');
    expect(hook.result.current.discarding).toBe(true);
  });

  it('says the oldest waiting records were dropped when more than the bound arrive while paused', async () => {
    const hook = await following();
    act(() => hook.result.current.pause());
    for (let batch = 0; batch < 3; batch++) {
      for (let i = 0; i < 400; i++) emit('record', record(batch * 400 + i));
      await frame();
    }
    expect(hook.result.current.waiting).toBe(MAX_FOLLOW_ROWS);
    expect(hook.result.current.droppedWhilePaused).toBe(true);
    act(() => hook.result.current.resume());
    expect(hook.result.current.droppedWhilePaused).toBe(false);
    expect(hook.result.current.records).toHaveLength(MAX_FOLLOW_ROWS);
  });

  it('does not say records were dropped while the waiting ones fit', async () => {
    const hook = await following();
    act(() => hook.result.current.pause());
    emit('record', record(1));
    await frame();
    expect(hook.result.current.droppedWhilePaused).toBe(false);
  });

  it('tracks a partition that is behind until it catches up, and lists a gap', async () => {
    const hook = await following();
    emit('behind', { partition: 2, lag: 900 });
    expect(hook.result.current.behind).toEqual([{ partition: 2, lag: 900 }]);
    emit('behind', { partition: 2, lag: 400 });
    expect(hook.result.current.behind).toEqual([{ partition: 2, lag: 400 }]);
    emit('caughtUp', { partition: 2 });
    expect(hook.result.current.behind).toEqual([]);
    emit('gap', { partition: 1, from: 10, to: 19, lost: 10 });
    expect(hook.result.current.gaps).toEqual([{ partition: 1, from: 10, to: 19, lost: 10 }]);
  });

  it('fails with the problem an error frame carries and follows again on retry', async () => {
    const hook = await following();
    emit('error', { status: 400, title: 'The tail was refused', detail: 'Unexpected token' });
    expect(hook.result.current.status).toBe('failed');
    expect(hook.result.current.error?.message).toBe('Unexpected token');
    act(() => hook.result.current.retry());
    await vi.waitFor(() => expect(EventSourceStub.instances).toHaveLength(2));
    expect(hook.result.current.error).toBeNull();
  });

  it('reports a refused ticket with the problem body', async () => {
    server.use(
      http.post('*/api/v1/clusters/c1/resources/kafka.group-topic/orders/messages/tail', () =>
        HttpResponse.json(
          { title: 'Bad', detail: 'The topic has 80 partitions and a tail follows at most 64.' },
          { status: 400 },
        ),
      ),
    );
    const hook = renderHook(() => useLogTail('c1', RESOURCE, { enabled: true }));
    await vi.waitFor(() => expect(hook.result.current.status).toBe('failed'));
    expect(hook.result.current.error?.message).toMatch(/follows at most 64/);
    expect(EventSourceStub.instances).toHaveLength(0);
  });

  it('says the connection dropped and does not restart by itself', async () => {
    const hook = await following();
    act(() => EventSourceStub.instances[0].onerror?.());
    expect(hook.result.current.status).toBe('disconnected');
    expect(EventSourceStub.instances).toHaveLength(1);
  });

  it('closes the stream when follow is turned off or the page is left', async () => {
    const hook = await following();
    const stream = EventSourceStub.instances[0];
    hook.rerender({ enabled: false });
    expect(stream.readyState).toBe(2);
    expect(hook.result.current.status).toBe('idle');
    const again = await (async () => {
      hook.rerender({ enabled: true });
      await vi.waitFor(() => expect(EventSourceStub.instances).toHaveLength(2));
      return EventSourceStub.instances[1];
    })();
    hook.unmount();
    expect(again.readyState).toBe(2);
  });
});
