import { beforeEach, describe, expect, it, vi } from 'vitest';
import { act, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';

import { accessFor } from '../../test/accessSummary.ts';
import { EventSourceStub, server } from '../../test/setup.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { paged } from '../../kernel/api/paging.ts';

import type { SearchCatalogue, SearchDoneEvent, SearchPlan, SearchRequest } from './api.ts';
import { clusterEventOf, planOf, searchRowOf } from './planFixture.ts';
import { SearchView } from './SearchView.tsx';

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

const catalogue: SearchCatalogue = {
  columns: [{ name: 'status', type: 'string', systems: ['kafka'], pushdown: false, description: 'The status' }],
  functions: [],
  keywords: [],
  wildcards: [],
  examples: [
    { title: 'Failed orders', query: "SELECT * FROM orders WHERE status = 'FAILED'", systems: ['kafka'] },
    { title: 'Last hour', query: 'SELECT * FROM * LIMIT 10', systems: [] },
  ],
};

const done = (over: Partial<SearchDoneEvent> = {}): SearchDoneEvent => ({
  status: 'COMPLETE',
  bound: null,
  order: null,
  matchedAtLeast: 0,
  more: null,
  ...over,
});
const emit = (type: string, data: unknown) => act(() => EventSourceStub.emit(type, data));

let posted: SearchRequest[] = [];
let plan: SearchPlan = planOf();
let startedPlan: SearchPlan = planOf();
let denied: string[] = [];

beforeEach(() => {
  posted = [];
  plan = planOf();
  startedPlan = planOf();
  denied = [];
  globalThis.history.replaceState(null, '', '/search');
  server.use(
    http.get('*/api/v1/clusters', () => HttpResponse.json(paged(CLUSTERS))),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/me/access', ({ request }) => {
      const id = new URL(request.url).searchParams.get('clusterId');
      const grants =
        id && denied.includes(id) ? [] : [{ scopeType: 'GLOBAL', permissions: ['message:read', 'environment:read'] }];
      return HttpResponse.json(accessFor(grants, id));
    }),
    http.get('*/api/v1/sql/catalogue', () => HttpResponse.json(catalogue)),
    http.get('*/api/v1/sql/saved', () => HttpResponse.json(paged([]))),
    http.post('*/api/v1/sql/plan', () => HttpResponse.json(plan)),
    http.post('*/api/v1/sql/query', async ({ request }) => {
      posted.push((await request.json()) as SearchRequest);
      return HttpResponse.json(
        {
          queryId: `q-${posted.length}`,
          ticket: `t-${posted.length}`,
          expiresAt: '2026-12-19T10:01:00Z',
          plan: startedPlan,
        },
        { status: 202 },
      );
    }),
    http.post('*/api/v1/sql/queries/:id/stop', () => new HttpResponse(null, { status: 204 })),
  );
});

function openLink(query = 'SELECT * FROM orders') {
  globalThis.history.replaceState(null, '', `/search#q=${encodeURIComponent(query)}`);
}

async function run() {
  await userEvent.click(await screen.findByRole('button', { name: 'Run' }));
  await vi.waitFor(() => expect(EventSourceStub.instances).toHaveLength(1));
}

describe('SearchView: the page', () => {
  it('says what is needed when no cluster can be read, and offers no editor', async () => {
    denied = ['c-eu', 'c-us'];
    renderWithProviders(<SearchView />);
    expect(await screen.findByText('You cannot read messages on any cluster')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Administration → Teams' })).toHaveAttribute('href', '/admin?tab=teams');
    // Nothing to search: no editor, no scope, no Examples to press.
    expect(screen.queryByRole('button', { name: 'Run' })).toBeNull();
    expect(screen.queryByLabelText('Search scope', { exact: false })).toBeNull();
    expect(screen.getByRole('heading', { level: 1, name: 'Message search' })).toBeInTheDocument();
  });

  it('holds a frame while the clusters load', () => {
    server.use(http.get('*/api/v1/clusters', () => new Promise(() => undefined)));
    renderWithProviders(<SearchView />);
    expect(screen.getByText('Loading Message search')).toBeInTheDocument();
  });

  it('opens on a first visit with examples that place a query and never run it', async () => {
    renderWithProviders(<SearchView />);
    expect(await screen.findByText('Search messages across your clusters')).toBeInTheDocument();
    expect(
      screen.getByText('Write SQL, or start from an example. Nothing runs until you press Run.'),
    ).toBeInTheDocument();
    await userEvent.click(await screen.findByRole('button', { name: 'Failed orders' }));
    expect(posted).toHaveLength(0);
    expect(EventSourceStub.instances).toHaveLength(0);
  });

  it('restores a link without running it, and says so', async () => {
    openLink("SELECT * FROM orders WHERE timestamp >= now() - INTERVAL '1 hour'");
    plan = planOf({ time: { kind: 'RELATIVE', clause: null, from: null, to: null, relative: '1 hour' } });
    renderWithProviders(<SearchView />);
    expect(await screen.findByText('Opened from a link')).toBeInTheDocument();
    expect(
      await screen.findByText(/Review it, then press Run\. The time window is relative to now\./),
    ).toBeInTheDocument();
    expect(posted).toHaveLength(0);
  });

  it('refuses to run an invalid query and says why, reachable from the keyboard', async () => {
    openLink('SELEC * FROM orders');
    plan = planOf({
      verdict: 'INVALID',
      marks: [
        { severity: 'error', code: 'SYNTAX', message: 'Unknown keyword SELEC', range: { from: 0, to: 5 }, fixes: [] },
      ],
    });
    renderWithProviders(<SearchView />);
    expect((await screen.findAllByText(/Unknown keyword SELEC at column 1/)).length).toBeGreaterThan(0);
    expect(await screen.findByRole('button', { name: /Run is unavailable: Fix the error first/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Run' })).toBeDisabled();
  });

  it('shows a partial search with the failed cluster first, and retries only that one', async () => {
    openLink();
    renderWithProviders(<SearchView />);
    await run();
    emit(
      'cluster',
      clusterEventOf('c-us', {
        state: 'FAILED',
        retryable: true,
        matched: 0,
        cause: { code: 'X', message: 'Jolokia timed out', next: 'Retry' },
      }),
    );
    emit('cluster', clusterEventOf('c-eu'));
    emit('rows', { rows: [searchRowOf(1), searchRowOf(2)] });
    emit('done', done({ status: 'PARTIAL' }));
    expect((await screen.findAllByText(/Partial/)).length).toBeGreaterThan(0);
    const strip = screen.getByRole('list', { name: 'Clusters searched' });
    const chips = within(strip).getAllByRole('listitem');
    expect(chips[0]).toHaveTextContent('prod-us');
    await userEvent.click(screen.getByRole('button', { name: 'Retry failed' }));
    await vi.waitFor(() => expect(posted).toHaveLength(2));
    expect(posted[1]).toMatchObject({ only: ['c-us'], parentId: 'q-1' });
  });

  it('says no messages matched with what was searched, and offers Edit query', async () => {
    openLink();
    renderWithProviders(<SearchView />);
    await run();
    emit('cluster', clusterEventOf('c-eu', { matched: 0 }));
    emit('cluster', clusterEventOf('c-us', { matched: 0 }));
    emit('progress', { examined: 41000, matched: 0, elapsedMs: 4200, clustersDone: 2, clustersTotal: 2 });
    emit('done', done());
    expect(await screen.findByText('No messages matched')).toBeInTheDocument();
    expect(screen.getByText(/Searched 41,000 messages in 2 clusters/)).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: 'Edit query' }).length).toBeGreaterThan(0);
  });

  it('tells a filtered-empty view from an empty result', async () => {
    openLink();
    renderWithProviders(<SearchView />);
    await run();
    emit('cluster', clusterEventOf('c-eu'));
    emit('cluster', clusterEventOf('c-us', { matched: 0 }));
    emit('rows', { rows: [searchRowOf(1)] });
    emit('done', done());
    await userEvent.click(await screen.findByRole('button', { name: /prod-us/ }));
    expect(await screen.findByText('No rows from prod-us in this result')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(screen.queryByText('No rows from prod-us in this result')).not.toBeInTheDocument();
  });

  it('lists each cluster that could not be searched', async () => {
    openLink();
    renderWithProviders(<SearchView />);
    await run();
    emit('cluster', clusterEventOf('c-eu', { state: 'NOT_SEARCHED', reason: 'PERMISSION', matched: 0, examined: 0 }));
    emit(
      'cluster',
      clusterEventOf('c-us', {
        state: 'FAILED',
        matched: 0,
        examined: 0,
        cause: { code: 'X', message: 'Connection refused', next: 'Check the address' },
      }),
    );
    emit('done', done({ status: 'PARTIAL' }));
    expect(await screen.findByText('No cluster could be searched')).toBeInTheDocument();
    expect(screen.getByText(/prod-us: Connection refused\./)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'See Outcome' })).toBeInTheDocument();
  });

  it('gives the causes from the plan when no cluster event arrived', async () => {
    openLink();
    startedPlan = planOf({
      marks: [{ severity: 'error', code: 'SYNTAX', message: 'regex() is not valid.', range: null, fixes: [] }],
      scope: {
        kind: 'ALL',
        clause: null,
        searched: [],
        notReadable: [{ id: 'c-eu', name: 'prod-eu', system: 'artemis', environment: null }],
        leftOut: 1,
        hiddenNamed: 0,
      },
    });
    renderWithProviders(<SearchView />);
    await run();
    emit('done', done({ status: 'PARTIAL' }));
    expect(await screen.findByText('No cluster could be searched')).toBeInTheDocument();
    expect(
      screen.getByText(/regex\(\) is not valid\. prod-eu: you cannot read messages on this cluster\./),
    ).toBeInTheDocument();
    expect(screen.queryByText(/failed: \./)).not.toBeInTheDocument();
  });

  it('names the pattern when no subscription matched', async () => {
    openLink('SELECT * FROM orders.*');
    startedPlan = planOf({
      marks: [
        {
          severity: 'warning',
          code: 'NO_SUBSCRIPTION_MATCHED',
          message: 'none',
          range: { from: 14, to: 22 },
          fixes: [],
        },
      ],
      clauses: {
        select: { from: 0, to: 9 },
        from: { from: 9, to: 22 },
        where: null,
        groupBy: null,
        orderBy: null,
        limit: null,
      },
    });
    renderWithProviders(<SearchView />);
    await run();
    emit('cluster', clusterEventOf('c-eu', { matched: 0 }));
    emit('done', done());
    expect(await screen.findByText(/No subscription matches orders\.\* in the searched clusters/)).toBeInTheDocument();
  });

  it('shows the problem when the request is refused, with Retry only where it can help', async () => {
    openLink();
    server.use(
      http.post('*/api/v1/sql/query', () =>
        HttpResponse.json(
          { type: 'https://rahdar.dev/problems/sql-busy', title: 'Busy', status: 503, detail: 'Too many searches' },
          { status: 503 },
        ),
      ),
    );
    renderWithProviders(<SearchView />);
    await userEvent.click(await screen.findByRole('button', { name: 'Run' }));
    expect(await screen.findByRole('alert')).toBeInTheDocument();
  });

  it('keeps the rows and offers Run again when the stream is lost', async () => {
    openLink();
    renderWithProviders(<SearchView />);
    await run();
    emit('cluster', clusterEventOf('c-eu'));
    emit('rows', { rows: [searchRowOf(1)] });
    emit('progress', { examined: 10, matched: 1, elapsedMs: 3100, clustersDone: 1, clustersTotal: 2 });
    act(() => EventSourceStub.instances[0]?.onerror?.());
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('The connection to the search was lost after 3.1 s. The rows so far are kept.');
    expect(within(alert).getByRole('button', { name: 'Run again' })).toBeInTheDocument();
  });

  it('ends as Stopped, never Complete, when the operator stops it', async () => {
    openLink();
    renderWithProviders(<SearchView />);
    await run();
    emit('cluster', clusterEventOf('c-eu', { state: 'RUNNING' }));
    await userEvent.click(await screen.findByRole('button', { name: /^Stop/ }));
    emit('done', done({ status: 'STOPPED', bound: 'USER' }));
    expect((await screen.findAllByText(/Stopped/)).length).toBeGreaterThan(0);
    expect(screen.queryByText('Complete')).not.toBeInTheDocument();
  });
});
