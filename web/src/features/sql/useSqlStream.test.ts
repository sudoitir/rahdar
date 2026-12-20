import { beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { act, renderHook } from '@testing-library/react';

import { EventSourceStub, server } from '../../test/setup.ts';
import type { SearchDoneEvent, SearchRequest } from './api.ts';
import { clusterEventOf, planOf, searchRowOf } from './planFixture.ts';
import { searchRowKey, useSqlStream } from './useSqlStream.ts';

const emit = (type: string, data: unknown, index?: number) => act(() => EventSourceStub.emit(type, data, index));

let posted: SearchRequest[] = [];
let stopped: string[] = [];

beforeEach(() => {
  posted = [];
  stopped = [];
  let n = 0;
  server.use(
    http.post('*/api/v1/sql/query', async ({ request }) => {
      posted.push((await request.json()) as SearchRequest);
      n += 1;
      return HttpResponse.json(
        { queryId: `q-${n}`, ticket: `t-${n}`, expiresAt: '2026-12-19T10:01:00Z', plan: planOf() },
        { status: 202 },
      );
    }),
    http.post('*/api/v1/sql/queries/:id/stop', ({ params }) => {
      stopped.push(String(params.id));
      return new HttpResponse(null, { status: 204 });
    }),
  );
});

const done = (over: Partial<SearchDoneEvent> = {}): SearchDoneEvent => ({
  status: 'COMPLETE',
  bound: null,
  order: null,
  matchedAtLeast: 0,
  more: null,
  ...over,
});

async function started(mode: 'RUN' | 'TAIL' = 'RUN', query = 'SELECT * FROM orders') {
  const hook = renderHook(() => useSqlStream());
  act(() => hook.result.current.start({ query }, mode));
  await opened(1);
  return hook;
}

/** Wait until the `count`th stream is open. */
const opened = (count: number) => vi.waitFor(() => expect(EventSourceStub.instances).toHaveLength(count));

describe('useSqlStream: events', () => {
  it('opens the stream by the ticket, so the query text is in no URL', async () => {
    await started('RUN', "SELECT * FROM orders WHERE body = 'secret'");
    expect(posted[0]).toEqual({ query: "SELECT * FROM orders WHERE body = 'secret'", mode: 'RUN' });
    expect(EventSourceStub.instances[0].url).toContain('ticket=t-1');
    expect(EventSourceStub.instances[0].url).not.toContain('secret');
  });

  it('lists clusters in the order of their first event and updates one in place', async () => {
    const hook = await started();
    emit('cluster', clusterEventOf('b', { state: 'RUNNING' }));
    emit('cluster', clusterEventOf('a', { state: 'RUNNING' }));
    emit('cluster', clusterEventOf('b', { state: 'COMPLETE' }));
    expect(hook.result.current.clusters.map((c) => [c.clusterId, c.state])).toEqual([
      ['b', 'COMPLETE'],
      ['a', 'RUNNING'],
    ]);
  });

  it('ends as stopped, never complete, when the server says the operator stopped it, and keeps the rows', async () => {
    const hook = await started();
    emit('rows', { rows: [searchRowOf(1), searchRowOf(2)] });
    act(() => hook.result.current.stop());
    await vi.waitFor(() => expect(stopped).toEqual(['q-1']));
    emit('done', done({ status: 'STOPPED', bound: 'USER' }));
    expect(hook.result.current.status).toBe('stopped');
    expect(hook.result.current.rows.map((r) => r.messageId)).toEqual(['1', '2']);
  });

  it('drops a retry still starting when it is stopped, and never opens its stream', async () => {
    const hook = await started();
    emit('cluster', clusterEventOf('c-us', { state: 'FAILED', retryable: true }));
    emit('done', done({ status: 'PARTIAL' }));
    act(() => hook.result.current.retry(['c-us']));
    expect(hook.result.current.status).toBe('starting');
    act(() => hook.result.current.stop());
    expect(hook.result.current.status).toBe('stopped');
    await vi.waitFor(() => expect(posted).toHaveLength(2));
    await new Promise((r) => setTimeout(r, 50));
    expect(EventSourceStub.instances).toHaveLength(1);
    expect(stopped).toEqual([]);
    expect(hook.result.current.status).toBe('stopped');
  });

  it('says disconnected, and does not run again, when the stream drops before done', async () => {
    const hook = await started();
    emit('rows', { rows: [searchRowOf(1)] });
    act(() => EventSourceStub.instances[0].onerror?.());
    expect(hook.result.current.status).toBe('disconnected');
    expect(posted).toHaveLength(1);
    expect(hook.result.current.rows).toHaveLength(1);
  });

  it('fails with the server problem when the stream sends an error frame', async () => {
    const hook = await started();
    emit('error', { status: 503, title: 'Search unavailable' });
    expect(hook.result.current.status).toBe('failed');
    expect(hook.result.current.error?.status).toBe(503);
  });
});

describe('useSqlStream: rows', () => {
  it('merges rows from several clusters in arrival order and drops a row it already holds', async () => {
    const hook = await started();
    emit('rows', { rows: [searchRowOf(1), searchRowOf(2, { clusterId: 'c-us', clusterName: 'prod-us' })] });
    emit('rows', { rows: [searchRowOf(2, { clusterId: 'c-us', clusterName: 'prod-us' }), searchRowOf(3)] });
    expect(hook.result.current.rows.map((r) => `${r.clusterName}:${r.messageId}`)).toEqual([
      'prod-eu:1',
      'prod-us:2',
      'prod-eu:3',
    ]);
  });

  it('retries only the failed clusters, replacing their rows and keeping the others', async () => {
    const hook = await started();
    emit('cluster', clusterEventOf('c-eu', { state: 'COMPLETE' }));
    emit('cluster', clusterEventOf('c-us', { state: 'FAILED', retryable: true }));
    emit('rows', {
      rows: [searchRowOf(1), searchRowOf(2, { clusterId: 'c-us', clusterName: 'prod-us' })],
    });
    emit('done', done({ status: 'PARTIAL' }));
    expect(hook.result.current.status).toBe('partial');

    act(() => hook.result.current.retry(['c-us']));
    await opened(2);
    expect(posted[1]).toEqual({
      query: 'SELECT * FROM orders',
      mode: 'RUN',
      only: ['c-us'],
      parentId: 'q-1',
    });
    // The failed cluster's old rows are gone, the other cluster's stay.
    expect(hook.result.current.rows.map((r) => r.clusterId)).toEqual(['c-eu']);
    emit('cluster', clusterEventOf('c-us', { state: 'COMPLETE' }), 1);
    emit('rows', { rows: [searchRowOf(9, { clusterId: 'c-us', clusterName: 'prod-us' })] }, 1);
    emit('done', done(), 1);
    expect(hook.result.current.status).toBe('complete');
    expect(hook.result.current.clusters.map((c) => [c.clusterId, c.state])).toEqual([
      ['c-eu', 'COMPLETE'],
      ['c-us', 'COMPLETE'],
    ]);
    expect(hook.result.current.rows.map((r) => r.messageId)).toEqual(['1', '9']);
  });

  it('loads the next rows from the cursor and keeps the order of the ones shown', async () => {
    const hook = await started();
    emit('rows', { rows: [searchRowOf(1), searchRowOf(2)] });
    emit('done', done({ status: 'STOPPED', bound: 'SCAN_CAP', more: { cursor: 'cur-1' } }));
    expect(hook.result.current.status).toBe('stopped');

    act(() => hook.result.current.loadMore());
    await opened(2);
    expect(posted[1]).toEqual({ query: 'SELECT * FROM orders', mode: 'RUN', parentId: 'q-1', after: 'cur-1' });
    expect(hook.result.current.status).toBe('running');
    emit('rows', { rows: [searchRowOf(3), searchRowOf(4)] }, 1);
    emit('done', done(), 1);
    expect(hook.result.current.rows.map((r) => r.messageId)).toEqual(['1', '2', '3', '4']);
    expect(hook.result.current.status).toBe('complete');
  });

  it('places the rows in the query order across clusters when the search is done, and drops the ones beyond the limit', async () => {
    const hook = await started('RUN', 'SELECT * FROM orders ORDER BY timestamp DESC LIMIT 3');
    const us = (id: number) => searchRowOf(id, { clusterId: 'c-us', clusterName: 'prod-us' });
    emit('rows', { rows: [searchRowOf(1), searchRowOf(2)] });
    emit('rows', { rows: [us(3), us(4)] });
    expect(hook.result.current.rows.map((r) => r.messageId)).toEqual(['1', '2', '3', '4']);
    emit('done', done({ order: [searchRowKey(us(4)), searchRowKey(searchRowOf(1)), searchRowKey(us(3))] }));
    expect(hook.result.current.rows.map((r) => r.messageId)).toEqual(['4', '1', '3']);
  });

  it('places ActiveMQ Classic rows, whose ids a JSON number cannot carry and whose node may be unknown', async () => {
    const hook = await started('RUN', 'SELECT * FROM "shop.orders.*" ORDER BY timestamp DESC');
    const classic = (id: string, over = {}) =>
      searchRowOf(1, {
        system: 'activemq',
        clusterId: 'c-classic',
        nodeId: undefined,
        subscription: 'activemq.queue/shop.orders.us',
        key: `c-classic/null/activemq.queue/shop.orders.us/${id}`,
        messageId: id,
        ...over,
      });
    const older = classic('1183285592690536949');
    const newer = classic('5278469711064150473');
    emit('rows', { rows: [older, newer] });
    // What the server's done names, built from the exact ids; a double would have rounded both.
    emit('done', done({ order: [newer.key, older.key] }));
    expect(hook.result.current.rows.map((r) => r.messageId)).toEqual(['5278469711064150473', '1183285592690536949']);
    expect(hook.result.current.rows).toHaveLength(2);
  });

  it('keeps Kafka records that share an offset on different partitions, and orders them by time', async () => {
    const hook = await started('RUN', 'SELECT * FROM "shop.orders.apac" ORDER BY timestamp DESC');
    const record = (partition: number, offset: number, timestamp: number) =>
      searchRowOf(offset, {
        key: `c-eu/n1/kafka.topic/orders/p${partition}/${offset}`,
        timestamp,
        ext: { kafka: { partition, offset, timestampType: 'CreateTime' } },
      });
    const p0 = record(0, 0, 1_000);
    const p1 = record(1, 0, 3_000);
    const p2 = record(2, 0, 2_000);
    emit('rows', { rows: [p0, p1, p2] });
    expect(hook.result.current.rows).toHaveLength(3);
    emit('done', done({ order: [p1.key, p2.key, p0.key] }));
    expect(hook.result.current.rows.map((r) => r.timestamp)).toEqual([3_000, 2_000, 1_000]);
  });

  it('keeps the rows where they are once the operator has scrolled, and removes only the ones outside the answer', async () => {
    const hook = await started('RUN', 'SELECT * FROM orders ORDER BY timestamp DESC LIMIT 2');
    emit('rows', { rows: [searchRowOf(1), searchRowOf(2)] });
    act(() => hook.result.current.freeze());
    emit('rows', { rows: [searchRowOf(3)] });
    emit('done', done({ order: [searchRowKey(searchRowOf(3)), searchRowKey(searchRowOf(1))] }));
    expect(hook.result.current.rows.map((r) => r.messageId)).toEqual(['1', '3']);
  });

  it("holds a tail's new rows back and counts them until they are merged, newest first", async () => {
    const hook = await started('TAIL');
    expect(hook.result.current.status).toBe('tailing');
    emit('rows', { rows: [searchRowOf(1)] });
    expect(hook.result.current.rows.map((r) => r.messageId)).toEqual(['1']);
    emit('rows', { rows: [searchRowOf(2), searchRowOf(3)] });
    expect(hook.result.current.rows.map((r) => r.messageId)).toEqual(['1']);
    expect(hook.result.current.waiting).toHaveLength(2);
    act(() => hook.result.current.showNew());
    expect(hook.result.current.rows.map((r) => r.messageId)).toEqual(['3', '2', '1']);
    expect(hook.result.current.waiting).toHaveLength(0);
  });
});
