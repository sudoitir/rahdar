import { describe, expect, it, vi } from 'vitest';
import { Notifications } from '@mantine/notifications';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';

import { cursorPaged, paged } from '../../kernel/api/paging.ts';
import { holdButton } from '../../test/hold.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

import type { SavedSearch, SearchHistoryPage } from './api.ts';
import { collapseRuns, groupByDay, QueriesDrawer } from './QueriesDrawer.tsx';

const mine: SavedSearch = {
  id: 's1',
  name: 'Failed orders',
  query: "SELECT * FROM orders.*\nWHERE status = 'FAILED'",
  visibility: 'PRIVATE',
  owner: { id: 'u1', name: 'Ana' },
  mine: true,
  updatedAt: '2026-12-18T10:00:00Z',
  hiddenClusters: 0,
};
const theirs: SavedSearch = {
  ...mine,
  id: 's2',
  name: 'Dead letters',
  query: 'SELECT * FROM DLQ',
  visibility: 'SHARED',
  owner: { id: 'u2', name: 'Bo' },
  mine: false,
  hiddenClusters: 1,
};

function open(onLoad = vi.fn(), onDeleted = vi.fn()) {
  renderWithProviders(
    <>
      <Notifications />
      <QueriesDrawer
        opened
        onClose={vi.fn()}
        onLoad={onLoad}
        onDeleted={onDeleted}
        systems={new Set(['kafka'])}
        instant
      />
    </>,
  );
  return onLoad;
}

describe('QueriesDrawer', () => {
  it('loads a saved query into the editor without running anything', async () => {
    let ran = 0;
    server.use(
      http.get('/api/v1/sql/saved', () => HttpResponse.json(paged([mine, theirs]))),
      http.post('/api/v1/sql/query', () => {
        ran += 1;
        return HttpResponse.json({}, { status: 202 });
      }),
    );
    const onLoad = open();
    await userEvent.click(await screen.findByRole('button', { name: /^Failed orders/ }));
    expect(onLoad).toHaveBeenCalledWith(mine.query, expect.objectContaining({ id: 's1' }));
    expect(ran).toBe(0);
  });

  it("offers the menu on the caller's own rows only, and states the hidden clusters", async () => {
    server.use(http.get('/api/v1/sql/saved', () => HttpResponse.json(paged([mine, theirs]))));
    open();
    expect(await screen.findByRole('button', { name: 'Actions for "Failed orders"' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Actions for "Dead letters"' })).not.toBeInTheDocument();
    expect(screen.getByText('1 hidden cluster')).toBeInTheDocument();
    expect(screen.getByText('Saved by Bo')).toBeInTheDocument();
  });

  it('deletes a private query at once, and puts it back with Undo', async () => {
    let list = [mine];
    const made: unknown[] = [];
    server.use(
      http.get('/api/v1/sql/saved', () => HttpResponse.json(paged(list))),
      http.delete('/api/v1/sql/saved/s1', () => {
        list = [];
        return new HttpResponse(null, { status: 204 });
      }),
      http.post('/api/v1/sql/saved', async ({ request }) => {
        made.push(await request.json());
        list = [{ ...mine, id: 's9' }];
        return HttpResponse.json(list[0], { status: 201 });
      }),
    );
    const onDeleted = vi.fn();
    open(vi.fn(), onDeleted);
    await userEvent.click(await screen.findByRole('button', { name: 'Actions for "Failed orders"' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Delete' }));
    expect(await screen.findByText('Deleted the query "Failed orders"')).toBeInTheDocument();
    expect(await screen.findByText('No saved queries yet')).toBeInTheDocument();
    expect(onDeleted).toHaveBeenCalledWith('s1');

    await userEvent.click(screen.getByRole('button', { name: 'Undo' }));
    expect(await screen.findByText('Put back the query "Failed orders"')).toBeInTheDocument();
    expect(made).toEqual([{ name: mine.name, query: mine.query, visibility: 'PRIVATE' }]);
    expect(await screen.findByRole('button', { name: 'Actions for "Failed orders"' })).toBeInTheDocument();
  });

  it('deletes a shared query only when the button is held', async () => {
    let deleted = 0;
    server.use(
      http.get('/api/v1/sql/saved', () => HttpResponse.json(paged([{ ...mine, visibility: 'SHARED' as const }]))),
      http.delete('/api/v1/sql/saved/s1', () => {
        deleted += 1;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    open();
    await userEvent.click(await screen.findByRole('button', { name: 'Actions for "Failed orders"' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Delete' }));
    const dialog = await screen.findByRole('dialog', { name: /Delete saved query "Failed orders"/ });
    const hold = within(dialog).getByRole('button', { name: 'Delete 1 saved query' });
    await userEvent.click(hold);
    expect(deleted).toBe(0);
    await holdButton(hold);
    await vi.waitFor(() => expect(deleted).toBe(1));
  });

  it('teaches when nothing is saved', async () => {
    server.use(http.get('/api/v1/sql/saved', () => HttpResponse.json(paged([]))));
    open();
    expect(await screen.findByText('No saved queries yet')).toBeInTheDocument();
  });

  it('teaches when nothing ran in 30 days, and keeps the history on the server', async () => {
    const page: SearchHistoryPage = cursorPaged([]);
    server.use(
      http.get('/api/v1/sql/saved', () => HttpResponse.json(paged([]))),
      http.get('/api/v1/sql/history', () => HttpResponse.json(page)),
    );
    open();
    await userEvent.click(screen.getByRole('tab', { name: 'History' }));
    expect(await screen.findByText('Nothing run in the last 30 days')).toBeInTheDocument();
  });

  it('loads a history entry without running it and clears the history only when held', async () => {
    let cleared = 0;
    const page: SearchHistoryPage = {
      data: [
        {
          id: 'h1',
          ranAt: new Date().toISOString(),
          query: 'SELECT * FROM orders',
          clusters: 3,
          rows: 12,
          outcome: 'PARTIAL',
          durationMs: 40,
        },
      ],
      pageSize: 50,
      hasNext: false,
      next: null,
    };
    server.use(
      http.get('/api/v1/sql/saved', () => HttpResponse.json(paged([]))),
      http.get('/api/v1/sql/history', () => HttpResponse.json(page)),
      http.delete('/api/v1/sql/history', () => {
        cleared += 1;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const onLoad = open();
    await userEvent.click(screen.getByRole('tab', { name: 'History' }));
    expect(await screen.findByRole('heading', { name: 'Today' })).toBeInTheDocument();
    expect(screen.getByText(/Partial · 12 rows · 3 clusters/)).toBeInTheDocument();
    expect(screen.getByText('Kept for 30 days on the server, visible only to you.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Clear history' }));
    const dialog = await screen.findByRole('dialog', { name: 'Clear history' });
    const hold = within(dialog).getByRole('button', { name: 'Delete 1 history entry' });
    await userEvent.click(hold);
    expect(cleared).toBe(0);
    await holdButton(hold);
    await vi.waitFor(() => expect(cleared).toBe(1));
    expect(onLoad).not.toHaveBeenCalled();
  });

  it('groups history by day', () => {
    const now = new Date('2026-12-19T12:00:00Z');
    const entry = (id: string, ranAt: string) => ({
      id,
      ranAt,
      query: 'q',
      clusters: 1,
      rows: 1,
      outcome: 'COMPLETE' as const,
      durationMs: 1,
    });
    const groups = groupByDay(
      [entry('a', '2026-12-19T09:00:00Z'), entry('b', '2026-12-18T09:00:00Z'), entry('c', '2026-12-10T09:00:00Z')],
      'utc',
      now,
    );
    expect(groups.map((g) => g.day)).toEqual(['Today', 'Yesterday', '10 Dec']);
  });

  it('collapses consecutive identical runs into one entry that stands for all of them', () => {
    const entry = (id: string, query: string) => ({
      id,
      query,
      ranAt: '2026-12-19T09:00:00Z',
      outcome: 'COMPLETE' as const,
      rows: 1,
      clusters: 1,
      durationMs: 1,
    });
    const runs = collapseRuns([entry('a', 'Q1'), entry('b', 'Q1'), entry('c', 'Q2'), entry('d', 'Q1')]);
    expect(runs.map((r) => r.ids)).toEqual([['a', 'b'], ['c'], ['d']]);
  });
});
