import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { accessFor } from '../../test/accessSummary.ts';
import { axeViolations, contentWidth, renderThemed, SCHEMES, settle, type Scheme } from '../../test/browser.tsx';
import type { SearchDoneEvent, SearchPlan } from './api.ts';
import { clusterEventOf, planOf, searchRowOf } from './planFixture.ts';
import { SearchView } from './SearchView.tsx';

/**
 * Message search in a real browser at the narrowest window the page is designed for (1280 px), in both colour schemes:
 * a run across two clusters of which one fails, the editor folding and unfolding without losing a character, the
 * inspector opened from the keyboard without moving in, and the histogram band inside its box. There is no network:
 * `fetch` is a table of answers and the stream is a stub the test feeds frame by frame.
 */
beforeAll(() => onlineManager.setOnline(true));
afterAll(() => onlineManager.setOnline(true));

const QUERY = 'SELECT * FROM orders';
const cluster = (id: string, name: string, system: string) => ({
  id,
  name,
  health: 'OK',
  reachability: 'REACHABLE',
  nodeCount: 1,
  updatedAt: '2026-12-19T10:00:00Z',
  environmentId: null,
  system: { id: system, name: system },
  kinds: [],
  features: {},
});
const CLUSTERS = [cluster('c-eu', 'prod-eu', 'kafka'), cluster('c-us', 'prod-us', 'artemis')];
const paged = (data: unknown[]) => ({ data, page: 1, pageSize: 500, count: data.length, hasNext: false });
const plan: SearchPlan = planOf();

/** A stream the test feeds: `emit` delivers a named frame to every stream the page has opened. */
class StreamStub {
  static instances: StreamStub[] = [];
  readyState = 1;
  onerror: (() => void) | null = null;
  private readonly listeners = new Map<string, ((e: MessageEvent) => void)[]>();
  constructor() {
    StreamStub.instances.push(this);
  }
  addEventListener(type: string, listener: (e: MessageEvent) => void) {
    this.listeners.set(type, [...(this.listeners.get(type) ?? []), listener]);
  }
  close() {
    this.readyState = 2;
  }
  static emit(type: string, data: unknown) {
    for (const stream of StreamStub.instances) {
      const event = { data: JSON.stringify(data) } as MessageEvent;
      stream.listeners.get(type)?.forEach((listener) => listener(event));
    }
  }
}

let posted: Record<string, unknown>[] = [];

beforeEach(() => {
  StreamStub.instances = [];
  posted = [];
  globalThis.history.replaceState(null, '', `/search#q=${encodeURIComponent(QUERY)}`);
  vi.stubGlobal('EventSource', StreamStub);
  vi.stubGlobal('fetch', async (input: RequestInfo | URL, init?: RequestInit) => {
    const request = input instanceof Request ? input : null;
    const url = new URL(String(request?.url ?? input), globalThis.location.origin);
    const body = init?.body ?? (request ? await request.text() : undefined);
    if (url.pathname.endsWith('/me/access')) {
      const grants = [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['message:read'] }];
      return Response.json(accessFor(grants, url.searchParams.get('clusterId')));
    }
    if (url.pathname.endsWith('/clusters')) return Response.json(paged(CLUSTERS));
    if (url.pathname.endsWith('/sql/plan')) return Response.json(plan);
    if (url.pathname.endsWith('/sql/catalogue')) {
      return Response.json({ columns: [], functions: [], keywords: [], wildcards: [], examples: [] });
    }
    if (url.pathname.endsWith('/sql/query')) {
      posted.push(JSON.parse(String(body)) as Record<string, unknown>);
      return Response.json(
        { queryId: `q-${posted.length}`, ticket: `t-${posted.length}`, expiresAt: '2026-12-19T10:01:00Z', plan },
        { status: 202 },
      );
    }
    if (url.pathname.endsWith('/sql/saved')) return Response.json(paged([]));
    throw new TypeError(`Failed to fetch ${url.pathname}`);
  });
});
afterEach(() => vi.unstubAllGlobals());

const emit = (type: string, data: unknown) => act(() => StreamStub.emit(type, data));
const done = (over: Partial<SearchDoneEvent> = {}): SearchDoneEvent => ({
  status: 'COMPLETE',
  bound: null,
  order: null,
  matchedAtLeast: 0,
  more: null,
  ...over,
});

function mount(scheme: Scheme) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  return renderThemed(
    <QueryClientProvider client={client}>
      <div style={{ inlineSize: contentWidth(1280), blockSize: 900, display: 'flex', flexDirection: 'column' }}>
        <SearchView />
      </div>
    </QueryClientProvider>,
    scheme,
  );
}

async function settled(container: HTMLElement) {
  await screen.findByRole('heading', { level: 1, name: 'Message search' });
  await screen.findByRole('button', { name: 'Run' });
  await settle(
    () => `${container.querySelectorAll('[role="row"], [role="gridcell"]').length}:${container.scrollHeight}`,
  );
}

async function check(container: HTMLElement) {
  expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
  expect(await axeViolations(container)).toEqual([]);
  expect(container.scrollWidth).toBeLessThanOrEqual(container.clientWidth + 1);
}

async function run() {
  await userEvent.click(await screen.findByRole('button', { name: 'Run' }));
  await vi.waitFor(() => expect(StreamStub.instances).toHaveLength(1));
}

/** Two clusters, prod-us failing, three rows from prod-eu, and the search ended partial. */
function partial() {
  emit('cluster', clusterEventOf('c-eu'));
  emit(
    'cluster',
    clusterEventOf('c-us', {
      state: 'FAILED',
      retryable: true,
      matched: 0,
      cause: { code: 'TIMEOUT', message: 'The broker did not answer in time', next: 'Retry, or check the broker' },
    }),
  );
  emit('rows', { rows: [searchRowOf(1), searchRowOf(2), searchRowOf(3)] });
  emit('progress', { examined: 300, matched: 3, elapsedMs: 4200, clustersDone: 2, clustersTotal: 2 });
  emit('done', done({ status: 'PARTIAL' }));
}

describe.each(SCHEMES)('Message search in the %s scheme at 1280 px', (scheme) => {
  beforeEach(() => localStorage.clear());

  it('runs across two clusters with one failing: the failed chip first, Partial, and Retry failed reads only it', async () => {
    const { container } = mount(scheme);
    await settled(container);
    await run();
    partial();
    expect((await screen.findAllByText(/Partial/)).length).toBeGreaterThan(0);
    const chips = within(screen.getByRole('list', { name: 'Clusters searched' })).getAllByRole('listitem');
    expect(chips[0]).toHaveTextContent('prod-us');
    await settle(() => `${container.scrollHeight}`);
    await check(container);
    await userEvent.click(screen.getByRole('button', { name: 'Retry failed' }));
    await vi.waitFor(() => expect(posted).toHaveLength(2));
    expect(posted[1]).toMatchObject({ only: ['c-us'], parentId: 'q-1' });
  });

  it('folds the editor to one line on a run and unfolds it with the text intact', async () => {
    const { container } = mount(scheme);
    await settled(container);
    await run();
    partial();
    const edit = await screen.findByRole('button', { name: /^Edit/ });
    expect(document.querySelector('.cm-editor')).not.toBeVisible();
    await userEvent.click(edit);
    await vi.waitFor(() => expect(document.querySelector('.cm-editor')).toBeVisible());
    expect(document.querySelector('.cm-content')?.textContent).toBe(QUERY);
    await check(container);
  });

  it('opens the inspector from the keyboard without moving it in, and Escape returns to the row', async () => {
    const { container } = mount(scheme);
    await settled(container);
    await run();
    partial();
    const grid = await screen.findByRole('grid');
    const cell = within(grid).getAllByRole('gridcell')[0]!;
    cell.focus();
    await userEvent.keyboard('{Enter}');
    const inspector = await screen.findByRole('complementary', { name: /^Message 1 on prod-eu/ });
    expect(getComputedStyle(inspector.parentElement!).animationName).toBe('none');
    await check(container);
    await userEvent.keyboard('{Escape}');
    await vi.waitFor(() => expect(screen.queryByRole('complementary')).not.toBeInTheDocument());
  });

  it('keeps the histogram band inside its box', async () => {
    const { container } = mount(scheme);
    await settled(container);
    await run();
    const from = Date.UTC(2026, 11, 19, 10, 0, 0);
    emit('cluster', clusterEventOf('c-eu'));
    emit('rows', { rows: [searchRowOf(1)] });
    emit('histogram', {
      from,
      to: from + 24 * 300_000,
      bucketMs: 300_000,
      series: [
        { clusterId: 'c-eu', counts: Array.from({ length: 24 }, (_, i) => i + 1) },
        { clusterId: 'c-us', counts: Array.from({ length: 24 }, (_, i) => (i % 3) + 1) },
      ],
      other: Array.from({ length: 24 }, () => 0),
    });
    emit('done', done());
    const band = await screen.findByRole('slider', { name: /Matches over time/ });
    await settle(() => `${band.getBoundingClientRect().width}:${band.scrollWidth}`);
    const box = band.getBoundingClientRect();
    const frame = container.getBoundingClientRect();
    expect(band.scrollWidth).toBeLessThanOrEqual(band.clientWidth + 1);
    expect(box.left).toBeGreaterThanOrEqual(frame.left - 1);
    expect(box.right).toBeLessThanOrEqual(frame.right + 1);
    // The table's own control has no row to itself between the bars and the rows: it stands on the line of the tabs.
    const columns = screen.getByRole('button', { name: /^Columns/ }).getBoundingClientRect();
    const tabs = screen.getByRole('tablist', { name: 'Result views' }).getBoundingClientRect();
    expect(columns.bottom).toBeLessThanOrEqual(tabs.bottom + 1);
    expect(columns.bottom).toBeGreaterThan(tabs.top);
    expect(screen.getByRole('grid').getBoundingClientRect().top - box.bottom).toBeLessThan(24);
    await check(container);
  });
});
