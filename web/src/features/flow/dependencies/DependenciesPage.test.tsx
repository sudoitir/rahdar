import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { paged } from '../../../kernel/api/paging.ts';
import { ledger } from '../../../test/features.ts';
import { manifestHandler } from '../../../test/manifest.ts';
import { renderAppAt } from '../../../test/render.tsx';
import { server } from '../../../test/setup.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM } from '../../../test/wire.ts';
import { VIEW } from './fixtures.ts';

const CLUSTER = {
  id: 'c1',
  name: 'eu',
  health: 'OK',
  reachability: 'REACHABLE',
  nodeCount: 1,
  updatedAt: '2026-01-01T00:00:00Z',
  environmentId: null,
  system: ARTEMIS_SYSTEM,
  kinds: ARTEMIS_KINDS,
  features: {},
};

let asked: URLSearchParams[];

function answer(view: object) {
  server.use(
    http.get('*/api/v1/dependencies', ({ request }) => {
      asked.push(new URL(request.url).searchParams);
      return HttpResponse.json(view);
    }),
  );
}

const SHOP = '/dependencies?type=APPLICATION&name=shop&by=CLIENT_ID';

describe('the Dependencies page', () => {
  beforeEach(() => {
    asked = [];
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
      http.get('*/api/v1/dependencies/applications', () =>
        HttpResponse.json({
          items: [{ name: 'shop', namedBy: 'CLIENT_ID', clusterId: null, clusters: ['eu', 'us'] }],
          cut: false,
        }),
      ),
      http.get('*/api/v1/estate/catalog', () => HttpResponse.json({ items: paged([]), tags: [], owners: [] })),
    );
    answer(VIEW);
  });

  it('starts from an application found by keyboard', async () => {
    const user = userEvent.setup();
    renderAppAt('/dependencies');
    expect(await screen.findByText('Choose where to start')).toBeVisible();
    expect(asked).toHaveLength(0);

    await user.type(screen.getByRole('textbox', { name: 'Start from' }), 'sho');
    await screen.findByRole('option', { name: /shop/ });
    await user.keyboard('{ArrowDown}{Enter}');

    expect(
      await screen.findByRole('heading', { name: 'Without shop: 1 application, 2 destinations, 1 subscription' }),
    ).toBeVisible();
    expect(Object.fromEntries(asked[0])).toEqual({
      direction: 'AFTER',
      type: 'APPLICATION',
      name: 'shop',
      namedBy: 'CLIENT_ID',
    });
  });

  it('asks the other way', async () => {
    const user = userEvent.setup();
    renderAppAt(SHOP);
    await user.click(await screen.findByRole('radio', { name: 'What it needs' }));
    await waitFor(() => expect(asked.at(-1)!.get('direction')).toBe('BEFORE'));
    expect(await screen.findByRole('heading', { name: /^shop needs/ })).toBeVisible();
  });

  it('lists the same things as rows, opens one beside them, and starts from it', async () => {
    const user = userEvent.setup();
    renderAppAt(`${SHOP}&view=table`);
    const grid = await screen.findByRole('grid', { name: 'Dependencies' });
    expect(within(grid).queryByRole('link', { name: 'shop' })).toBeNull();
    await user.click((await within(grid).findAllByRole('link', { name: 'billing/orders' }))[0]);

    const pane = await screen.findByRole('region', { name: 'Selected' });
    expect(within(pane).getByRole('link', { name: 'orders' })).toBeVisible();
    await user.click(within(pane).getByRole('button', { name: 'Start from this' }));
    await waitFor(() => expect(asked.at(-1)!.get('name')).toBe('billing/orders'));
    expect(asked.at(-1)!.get('clusterId')).toBe('c1');
  });

  it('says what may be missing, also when nothing was found', async () => {
    answer({
      ...VIEW,
      things: [VIEW.things[0]],
      links: [],
      clusters: [{ ...VIEW.clusters[0], incomplete: true }],
      partial: true,
    });
    renderAppAt(SHOP);
    expect(await screen.findByText('Nothing seen depends on shop')).toBeVisible();
    expect(screen.getByText(/Not every connection was read on eu/)).toBeVisible();
    expect(screen.getByText(/You may not read everything/)).toBeVisible();
  });

  it('names an application that gives no name, and offers no question about it', async () => {
    const user = userEvent.setup();
    const things = VIEW.things.map((t) =>
      t.type === 'APPLICATION' && !t.start ? { ...t, name: '', namedBy: 'NOTHING', clusterId: 'c1' } : t,
    );
    answer({ ...VIEW, things });
    renderAppAt(`${SHOP}&view=table`);
    const grid = await screen.findByRole('grid', { name: 'Dependencies' });
    await user.click(within(grid).getAllByRole('link', { name: 'Unnamed application' })[0]);
    const pane = await screen.findByRole('region', { name: 'Selected' });
    expect(within(pane).queryByRole('button', { name: 'Start from this' })).toBeNull();
  });

  it('shows a refusal with a way to ask again', async () => {
    server.use(
      http.get('*/api/v1/dependencies', () =>
        HttpResponse.json({ title: 'Too many', status: 429, detail: 'Try again shortly.' }, { status: 429 }),
      ),
    );
    renderAppAt(SHOP);
    expect(await screen.findByText(/Try again shortly/)).toBeVisible();
  });
});
