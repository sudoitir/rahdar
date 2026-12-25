import { beforeEach, describe, expect, it } from 'vitest';
import { http, HttpResponse } from 'msw';
import userEvent from '@testing-library/user-event';
import { act, screen, waitFor, within } from '@testing-library/react';

import { ledger } from '../test/features.ts';
import { renderAppAt } from '../test/render.tsx';
import { server } from '../test/setup.ts';
import { paged } from '../kernel/api/paging.ts';
import type { SavedView, SavedViewRequest } from '../kernel/views/api.ts';

const REFUSED = '01a2a738-af61-7d84-a16b-000000000001';
const THEIRS = '01a2a738-af61-7d84-a16b-000000000002';

const view = (over: Partial<SavedView>): SavedView => ({
  id: REFUSED,
  name: 'Refused',
  page: 'cluster/audit',
  search: { outcome: 'FAILURE' },
  tables: {},
  audience: 'PRIVATE',
  owner: 'operator',
  mine: true,
  updatedAt: '2026-12-24T08:00:00Z',
  ...over,
});

let kept: SavedView[] = [];
let asked: string[] = [];

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  kept = [];
  asked = [];
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'operator',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/clusters', () =>
      HttpResponse.json(
        paged([
          {
            id: 'c1',
            name: 'prod-eu',
            system: { id: 'artemis', name: 'Apache ActiveMQ Artemis' },
            health: 'OK',
            nodeCount: 2,
          },
        ]),
      ),
    ),
    http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'prod-eu',
        topology: { nodes: [] },
        health: { level: 'OK', splitBrain: 'NONE', notes: [] },
        features: ledger(),
      }),
    ),
    http.get('*/api/v1/clusters/c1/audit', ({ request }) => {
      asked.push(new URL(request.url).search);
      return HttpResponse.json({ data: [], count: 0, page: 1, pageSize: 100 });
    }),
    http.get('*/api/v1/views', () => HttpResponse.json(paged(kept))),
    http.post('*/api/v1/views', async ({ request }) => {
      const draft = (await request.json()) as SavedViewRequest;
      const made = view({ ...draft, id: `${THEIRS.slice(0, -1)}${kept.length + 2}` } as Partial<SavedView>);
      kept.push(made);
      return HttpResponse.json(made, { status: 201 });
    }),
    http.put('*/api/v1/views/:id', async ({ request, params }) => {
      const draft = (await request.json()) as SavedViewRequest;
      kept = kept.map((one) => (one.id === params.id ? view({ ...one, ...draft } as Partial<SavedView>) : one));
      return HttpResponse.json(kept.find((one) => one.id === params.id));
    }),
  );
});

describe('saved views', () => {
  it('saves the filter of a page under a name, by keyboard, and shows it as the open view', async () => {
    const { router } = renderAppAt('/clusters/c1/audit?outcome=FAILURE');
    const user = userEvent.setup();
    const trigger = await screen.findByRole('button', { name: 'Views' });
    act(() => trigger.focus());
    await user.keyboard('{Enter}');
    act(() => screen.getByRole('menuitem', { name: 'Save as a new view…' }).focus());
    await user.keyboard('{Enter}');
    const dialog = await screen.findByRole('dialog', { name: 'Save view' });
    await user.type(within(dialog).getByRole('textbox', { name: 'Name' }), 'Refused{Enter}');

    expect(await screen.findByRole('button', { name: 'View: Refused' })).toBeInTheDocument();
    expect(kept[0]).toMatchObject({ page: 'cluster/audit', search: { outcome: 'FAILURE' }, audience: 'PRIVATE' });
    expect(router.state.location.search).toEqual({ outcome: 'FAILURE', saved: THEIRS });
  });

  it('fills a link in before the page asks for anything, and says when the page has moved on from the view', async () => {
    kept = [view({})];
    const { router } = renderAppAt(`/clusters/c1/audit?saved=open.${REFUSED}`);
    expect(await screen.findByRole('button', { name: 'View: Refused' })).toBeInTheDocument();
    await waitFor(() => expect(asked.length).toBeGreaterThan(0));
    expect(asked.every((search) => search.includes('FAILURE'))).toBe(true);

    await act(() =>
      router.navigate({ to: '.', search: ((prev: object) => ({ ...prev, outcome: 'SUCCESS' })) as never }),
    );
    const trigger = await screen.findByRole('button', { name: 'View: Refused, changed' });
    const user = userEvent.setup();
    await user.click(trigger);
    await user.click(await screen.findByRole('menuitem', { name: 'Save changes' }));
    expect(await screen.findByRole('button', { name: 'View: Refused' })).toBeInTheDocument();
    expect(kept[0].search).toEqual({ outcome: 'SUCCESS' });
    expect(router.state.location.search).toEqual({ outcome: 'SUCCESS', saved: REFUSED });
  });

  it('keeps the time of the page out of a view until it is asked to hold one', async () => {
    renderAppAt('/clusters/c1/audit?outcome=FAILURE&range=6h');
    const user = userEvent.setup();
    for (const [name, timed] of [
      ['Any time', false],
      ['Six hours', true],
    ] as const) {
      await user.click(await screen.findByRole('button', { name: /^View/ }));
      await user.click(await screen.findByRole('menuitem', { name: 'Save as a new view…' }));
      const dialog = await screen.findByRole('dialog', { name: 'Save view' });
      if (timed) await user.click(within(dialog).getByRole('checkbox', { name: 'Always show the last 6 hours' }));
      await user.type(within(dialog).getByRole('textbox', { name: 'Name' }), `${name}{Enter}`);
      expect(await screen.findByRole('button', { name: `View: ${name}` })).toBeInTheDocument();
    }
    expect(kept.map((one) => one.search)).toEqual([{ outcome: 'FAILURE' }, { outcome: 'FAILURE', range: '6h' }]);
  });

  it('still opens the page when the views do not answer', async () => {
    server.use(http.get('*/api/v1/views', () => HttpResponse.json({}, { status: 503 })));
    renderAppAt(`/clusters/c1/audit?saved=open.${REFUSED}`);
    await waitFor(() => expect(asked.length).toBeGreaterThan(0));
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Views' }));
    expect(await screen.findByText('The views could not be read.')).toBeInTheDocument();
  });

  it('opens a page with the chosen view, but leaves an address that says something as it is', async () => {
    kept = [view({})];
    localStorage.setItem('as:view:default:cluster.audit', REFUSED);
    localStorage.setItem('as:preferences:owner', 'u1');
    localStorage.setItem('as:preferences:unsent:u1', JSON.stringify({ 'as:view:default:cluster.audit': REFUSED }));
    const { router } = renderAppAt('/clusters/c1/metrics');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('link', { name: 'Audit' }));
    await waitFor(() => expect(router.state.location.search).toEqual({ outcome: 'FAILURE', saved: REFUSED }));

    await user.click(await screen.findByRole('button', { name: 'View: Refused' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Close view' }));
    await waitFor(() => expect(router.state.location.search).toEqual({ saved: 'none' }));

    await act(() => router.navigate({ to: '/clusters/c1/metrics' }));
    await act(() => router.navigate({ to: '/clusters/c1/audit', search: { event: 7 } as never }));
    await waitFor(() => expect(router.state.location.search).toEqual({ event: 7 }));
  });

  it('leaves a link to a time alone, also on the way back to it', async () => {
    kept = [view({})];
    localStorage.setItem('as:view:default:cluster.audit', REFUSED);
    localStorage.setItem('as:preferences:owner', 'u1');
    localStorage.setItem('as:preferences:unsent:u1', JSON.stringify({ 'as:view:default:cluster.audit': REFUSED }));
    const { router } = renderAppAt('/clusters/c1/audit?range=6h');
    await waitFor(() => expect(asked.length).toBeGreaterThan(0));
    expect(router.state.location.search).toEqual({ range: '6h' });
    await act(() => router.navigate({ to: '/clusters/c1/metrics' }));
    act(() => router.history.back());
    await waitFor(() => expect(router.state.location.pathname).toBe('/clusters/c1/audit'));
    expect(await screen.findByRole('button', { name: 'Views' })).toBeInTheDocument();
    expect(router.state.location.search).toEqual({ range: '6h' });
  });

  it('does not put a view that comes late under a page already drawn', async () => {
    localStorage.setItem('as:view:default:cluster.audit', REFUSED);
    localStorage.setItem('as:preferences:owner', 'u1');
    localStorage.setItem('as:preferences:unsent:u1', JSON.stringify({ 'as:view:default:cluster.audit': REFUSED }));
    let answer = () => {};
    const held = new Promise<void>((resolve) => (answer = resolve));
    server.use(
      http.get('*/api/v1/views', async () => {
        await held;
        return HttpResponse.json(paged([view({})]));
      }),
    );
    const { router } = renderAppAt('/clusters/c1/audit');
    const trigger = await screen.findByRole('button', { name: 'Views' }, { timeout: 5000 });
    answer();
    const user = userEvent.setup();
    await user.click(trigger);
    expect(await screen.findByRole('menuitem', { name: /Refused/ })).toBeInTheDocument();
    expect(router.state.location.search).toEqual({});
  });

  it('says so when the view is gone or not shared with the reader', async () => {
    renderAppAt(`/clusters/c1/audit?saved=${THEIRS}`);
    expect(await screen.findByRole('button', { name: 'View not available' })).toBeInTheDocument();
  });

  it("offers no change of someone else's view, only a copy of one's own", async () => {
    kept = [view({ id: THEIRS, name: 'Nights', mine: false, owner: 'elena', audience: 'EVERYONE' })];
    renderAppAt(`/clusters/c1/audit?outcome=SUCCESS&saved=${THEIRS}`);
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'View: Nights, changed' }));
    expect(await screen.findByRole('menuitem', { name: 'Save as a new view…' })).toBeInTheDocument();
    expect(screen.queryByRole('menuitem', { name: 'Save changes' })).toBeNull();
    expect(screen.queryByRole('menuitem', { name: 'Rename, share or delete…' })).toBeNull();
  });
});
