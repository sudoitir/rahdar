import { Notifications } from '@mantine/notifications';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { paged } from '../../kernel/api/paging.ts';
import { ledger } from '../../test/features.ts';
import { holdByKeyboard } from '../../test/hold.ts';
import { manifestHandler } from '../../test/manifest.ts';
import { renderAppAt, renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM } from '../../test/wire.ts';
import { notify } from '../../ui/notify.ts';
import { AddToBoard } from './AddToBoard.tsx';
import type { Board, BoardRequest, Panel } from './api.ts';
import { panelOf } from './ready.ts';

const ID = '01a2a95c-43fc-709d-ae6c-1e4ebb3a06e8';
const CLUSTER = {
  id: 'c1',
  name: 'eu-west',
  health: 'OK',
  reachability: 'REACHABLE',
  nodeCount: 1,
  updatedAt: '2026-01-01T00:00:00Z',
  environmentId: null,
  system: ARTEMIS_SYSTEM,
  kinds: ARTEMIS_KINDS,
  features: {},
};
const PANELS: Panel[] = [
  panelOf({ id: 'a', kind: 'FIGURE', title: 'Waiting' }),
  panelOf({ id: 'b', kind: 'CHART', title: 'By queue', splitBy: 'SUBSCRIPTION' }),
  panelOf({ id: 'c', kind: 'TOP', title: 'Largest' }),
];
const board = (over: Partial<Board> = {}): Board =>
  ({
    id: ID,
    name: 'Order flow',
    range: '6h',
    panels: PANELS,
    audience: 'PRIVATE',
    owner: 'op',
    mine: true,
    updatedAt: '2026-01-01T00:00:00Z',
    ...over,
  }) as Board;

let saved: BoardRequest[];
let deleted: string[];

function serve(boards: Board[]) {
  server.use(
    http.get('*/api/v1/boards', () => HttpResponse.json(paged(boards))),
    http.get('*/api/v1/boards/:id', ({ params }) => {
      const found = boards.find((b) => b.id === params.id);
      return found ? HttpResponse.json(found) : HttpResponse.json({ status: 404, title: 'Not found' }, { status: 404 });
    }),
    http.put('*/api/v1/boards/:id', async ({ request }) => {
      const draft = (await request.json()) as BoardRequest;
      saved.push(draft);
      return HttpResponse.json(board(draft as Partial<Board>));
    }),
    http.post('*/api/v1/boards', async ({ request }) => {
      const draft = (await request.json()) as BoardRequest;
      saved.push(draft);
      boards.push(board(draft as Partial<Board>));
      return HttpResponse.json(board(draft as Partial<Board>), { status: 201 });
    }),
    http.delete('*/api/v1/boards/:id', ({ params }) => {
      deleted.push(String(params.id));
      return new HttpResponse(null, { status: 204 });
    }),
  );
}

const titles = () => screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent);

describe('a board', () => {
  beforeEach(() => {
    saved = [];
    deleted = [];
    server.use(
      manifestHandler(),
      http.get('*/api/v1/auth/me', () =>
        HttpResponse.json({
          id: 'u1',
          username: 'op',
          mustChangePassword: false,
          grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
        }),
      ),
      http.get('*/api/v1/clusters', () => HttpResponse.json(paged([CLUSTER]))),
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({ ...CLUSTER, topology: { nodes: [] }, features: ledger() }),
      ),
      http.get('*/api/v1/metrics/query', ({ request }) => {
        const asked = new URL(request.url).searchParams;
        const [from, to] = [asked.get('from')!, asked.get('to')!];
        const split = asked.get('splitBy');
        const point = { ts: new Date(Math.floor(Date.parse(to) / 60_000) * 60_000 - 60_000).toISOString(), value: 42 };
        return HttpResponse.json({
          metric: asked.get('metric'),
          splitBy: split,
          from,
          to,
          step: 'PT1M',
          series: [
            {
              cluster: split === 'TOTAL' ? null : { id: 'c1', name: 'eu-west', system: 'artemis' },
              subscription: split === 'SUBSCRIPTION' ? { name: 'orders', within: null, id: null } : null,
              partial: false,
              points: [point],
              before: null,
            },
          ],
          more: split === 'SUBSCRIPTION' ? 3 : 0,
          notReported: [],
          unknownClusters: 0,
        });
      }),
    );
  });

  it('shows its panels, and says what a panel leaves out', async () => {
    serve([board()]);
    renderAppAt(`/boards/${ID}`);
    expect(await screen.findByRole('heading', { level: 1, name: 'Order flow' })).toBeInTheDocument();
    expect(titles()).toEqual(['Waiting', 'By queue', 'Largest']);
    expect((await screen.findAllByText('3 more not drawn')).length).toBeGreaterThan(0);
    // A subscription that is gone is a name and not a link to nothing.
    expect(screen.queryByRole('link', { name: 'orders' })).not.toBeInTheDocument();
  });

  it('is changed with the keyboard alone: a panel is moved, another removed, and both are saved', async () => {
    const user = userEvent.setup();
    serve([board()]);
    renderAppAt(`/boards/${ID}?edit=true`);
    const handle = await screen.findByRole('button', { name: 'Move Largest' });
    handle.focus();
    await user.keyboard('{ArrowLeft}');
    expect(titles()).toEqual(['Waiting', 'Largest', 'By queue']);
    expect(screen.getByText('Largest, 2 of 3')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Move Largest' })).toHaveFocus());

    screen.getByRole('button', { name: 'More for Waiting' }).focus();
    await user.keyboard('{Enter}');
    (await screen.findByRole('menuitem', { name: 'Remove' })).focus();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(titles()).toEqual(['Largest', 'By queue']));

    screen.getByRole('button', { name: 'Save' }).focus();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(saved).toHaveLength(1));
    expect(saved[0].panels?.map((p) => p.id)).toEqual(['c', 'b']);
    expect(await screen.findByRole('button', { name: 'Edit' })).toBeInTheDocument();
  });

  it('asks before changes are lost, and keeps them when told to', async () => {
    const user = userEvent.setup();
    serve([board()]);
    renderAppAt(`/boards/${ID}?edit=true`);
    await user.click(await screen.findByRole('button', { name: 'Add panel' }));
    expect(titles()).toContain('Messages waiting');
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    const dialog = await screen.findByRole('dialog', { name: 'Discard your changes?' });
    await user.click(within(dialog).getByRole('button', { name: 'Keep editing' }));
    expect(titles()).toContain('Messages waiting');

    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    await user.click(await screen.findByRole('button', { name: 'Discard changes' }));
    expect(await screen.findByRole('button', { name: 'Edit' })).toBeInTheDocument();
    expect(saved).toHaveLength(0);
  });

  it('is deleted by holding, from the keyboard', async () => {
    const user = userEvent.setup();
    serve([board({ audience: 'EVERYONE' })]);
    const { router } = renderAppAt(`/boards/${ID}`);
    await user.click(await screen.findByRole('button', { name: 'More for this board' }));
    await user.click(await screen.findByRole('menuitem', { name: /Rename, share or delete/ }));
    await user.click(await screen.findByRole('button', { name: 'Delete board' }));
    expect(await screen.findByText(/Everyone loses it too/)).toBeInTheDocument();
    await holdByKeyboard(screen.getByRole('button', { name: /Delete board/ }));
    await waitFor(() => expect(deleted).toEqual([ID]));
    await waitFor(() => expect(router.state.location.pathname).toBe('/boards'));
  });

  it("offers a copy of someone else's board, not its settings", async () => {
    const user = userEvent.setup();
    serve([board({ mine: false, owner: 'ada', audience: 'EVERYONE' })]);
    renderAppAt(`/boards/${ID}?edit=true`);
    expect(await screen.findByText('By ada')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Copy to edit' }));
    await waitFor(() => expect(saved).toHaveLength(1));
    expect(saved[0]).toMatchObject({ name: 'Order flow', audience: 'PRIVATE' });
  });

  it('says so when there is no such board', async () => {
    serve([]);
    renderAppAt(`/boards/${ID}`);
    expect(await screen.findByText('There is no such board')).toBeInTheDocument();
  });

  it('is made by name on the list, and one from a file is taken only when it holds a board', async () => {
    const user = userEvent.setup();
    serve([]);
    const failed = vi.spyOn(notify, 'failed');
    const { container } = renderAppAt('/boards');
    expect(await screen.findByRole('link', { name: 'Every cluster' })).toBeInTheDocument();
    const input = container.querySelector<HTMLInputElement>('input[type="file"]')!;
    await user.upload(input, new File(['{}'], 'x.json', { type: 'application/json' }));
    await waitFor(() =>
      expect(failed).toHaveBeenCalledWith(expect.objectContaining({ cause: 'It does not hold a board.' })),
    );
    expect(saved).toHaveLength(0);

    await user.click(screen.getByRole('button', { name: 'New board' }));
    const dialog = await screen.findByRole('dialog', { name: 'New board' });
    await user.click(within(dialog).getByRole('button', { name: 'Create' }));
    expect(within(dialog).getByText('Name the board.')).toBeInTheDocument();
    await user.type(within(dialog).getByRole('textbox', { name: 'Name' }), 'Mine');
    await user.click(within(dialog).getByRole('button', { name: 'Create' }));
    await waitFor(() => expect(saved[0]).toMatchObject({ name: 'Mine', audience: 'PRIVATE', panels: [] }));
    expect(await screen.findByText('Nothing on this board yet')).toBeInTheDocument();
  });

  /** Opens a panel's settings, and gives the field of that name. */
  async function field(user: ReturnType<typeof userEvent.setup>, panel: string, name: string) {
    await user.click(await screen.findByRole('button', { name: `Edit ${panel}` }));
    return screen.findByRole('textbox', { name });
  }
  const conflict = {
    type: 'https://rahdar.dev/problems/board-changed',
    status: 409,
    title: 'Changed',
    detail: 'Changed.',
  };

  it('saves a title that was typed a moment ago', async () => {
    const user = userEvent.setup();
    serve([board()]);
    renderAppAt(`/boards/${ID}?edit=true`);
    const title = await field(user, 'Waiting', 'Title');
    await user.clear(title);
    await user.type(title, 'Orders waiting');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(saved[0]?.panels[0].title).toBe('Orders waiting'));
  });

  it('takes a limit with a fraction', async () => {
    const user = userEvent.setup();
    serve([board()]);
    renderAppAt(`/boards/${ID}?edit=true`);
    await user.type(await field(user, 'Waiting', 'Warning at'), '0.5');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(saved[0]?.panels[0].warnAt).toBe(0.5));
  });

  it('keeps what was changed while the save was on its way', async () => {
    const user = userEvent.setup();
    serve([board()]);
    let answer = () => {};
    server.use(
      http.put('*/api/v1/boards/:id', async ({ request }) => {
        const draft = (await request.json()) as BoardRequest;
        saved.push(draft);
        await new Promise<void>((resolve) => (answer = resolve));
        return HttpResponse.json(board({ ...(draft as Partial<Board>), updatedAt: '2026-01-02T00:00:00Z' }));
      }),
    );
    renderAppAt(`/boards/${ID}?edit=true`);
    (await screen.findByRole('button', { name: 'Move Largest' })).focus();
    await user.keyboard('{ArrowLeft}');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(saved).toHaveLength(1));
    screen.getByRole('button', { name: 'Move Largest' }).focus();
    await user.keyboard('{ArrowLeft}');
    answer();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled());
    expect(titles()).toEqual(['Largest', 'Waiting', 'By queue']);
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(saved).toHaveLength(2));
    expect(saved[1].updatedAt).toBe('2026-01-02T00:00:00Z');
    expect(saved[1].panels.map((p) => p.id)).toEqual(['c', 'a', 'b']);
    answer();
  });

  it('does not write over a board that was changed somewhere else, nor share it again', async () => {
    const user = userEvent.setup();
    const failed = vi.spyOn(notify, 'failed');
    const boards = [board({ audience: 'EVERYONE' })];
    serve(boards);
    renderAppAt(`/boards/${ID}?edit=true`);
    (await screen.findByRole('button', { name: 'Move Largest' })).focus();
    await user.keyboard('{ArrowLeft}');

    boards[0] = board({ audience: 'PRIVATE', updatedAt: '2026-01-02T00:00:00Z' });
    server.use(
      http.put(
        '*/api/v1/boards/:id',
        async ({ request }) => {
          saved.push((await request.json()) as BoardRequest);
          return HttpResponse.json(conflict, { status: 409 });
        },
        { once: true },
      ),
    );
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(failed).toHaveBeenCalled());
    expect(saved[0].updatedAt).toBe('2026-01-01T00:00:00Z');
    expect(titles()).toEqual(['Waiting', 'Largest', 'By queue']);

    // Saved once more it is a decision, and what the other change said of its sharing stays.
    await waitFor(async () => {
      await user.click(screen.getByRole('button', { name: 'Save' }));
      expect(saved.at(-1)?.audience).toBe('PRIVATE');
    });
    failed.mockRestore();
  });

  it('says of alerts it cannot read that they are not known', async () => {
    server.use(http.get('*/api/v1/alerts/firing', () => HttpResponse.json(paged([]))));
    serve([
      board({
        panels: [
          panelOf({ id: 'x', kind: 'ALERTS', title: 'Hidden', clusters: ['gone'] }),
          panelOf({ id: 'y', kind: 'ALERTS', title: 'Quiet', clusters: ['c1'] }),
        ],
      }),
    ]);
    renderAppAt(`/boards/${ID}`);
    const panel = (name: string) => within(screen.getByRole('heading', { name }).closest('li')!);
    await screen.findByText('1 cluster is gone or hidden');
    expect(panel('Hidden').queryByText('Nothing fires.')).not.toBeInTheDocument();
    expect(panel('Quiet').getByText('Nothing fires.')).toBeInTheDocument();
  });

  it('leaves a panel of a newer release undrawn', async () => {
    serve([board({ panels: [{ ...panelOf({ id: 'n', kind: 'CHART' }), kind: 'UNKNOWN' }] })]);
    renderAppAt(`/boards/${ID}`);
    expect(await screen.findByText(/A newer release made this panel/)).toBeInTheDocument();
  });
});

describe('a chart of another page', () => {
  beforeEach(() => {
    saved = [];
    server.use(http.get('*/api/v1/clusters', () => HttpResponse.json(paged([CLUSTER]))));
  });

  it('goes to the end of a board of your own, saying what it is about', async () => {
    serve([board(), board({ id: 'b2', name: 'Of somebody else', mine: false })]);
    renderWithProviders(
      <>
        <Notifications />
        <AddToBoard
          title="Messages waiting"
          charts={[{ metric: 'openbroker.backlog', clusterId: 'c1', subscription: 'orders' }]}
        />
      </>,
    );
    await userEvent.click(screen.getByRole('button', { name: 'Add Messages waiting to a board' }));
    const choice = await screen.findByRole('menuitem', { name: 'Order flow' });
    expect(screen.queryByRole('menuitem', { name: 'Of somebody else' })).not.toBeInTheDocument();
    await userEvent.click(choice);

    await waitFor(() => expect(saved).toHaveLength(1));
    expect(saved[0].panels.slice(0, -1)).toEqual(PANELS);
    expect(saved[0].updatedAt).toBe('2026-01-01T00:00:00Z');
    expect(saved[0].panels.at(-1)).toMatchObject({
      kind: 'CHART',
      metric: 'openbroker.backlog',
      clusters: ['c1'],
      name: '"orders"',
      title: 'Messages waiting · orders',
    });
    // The menu is gone by then, and the answer is still told.
    expect(await screen.findByText(/Messages waiting to board "Order flow"/)).toBeInTheDocument();
  });
});
