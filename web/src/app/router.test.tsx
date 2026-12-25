import { describe, expect, it } from 'vitest';
import { ledger } from '../test/features.ts';
import { http, HttpResponse } from 'msw';
import userEvent from '@testing-library/user-event';
import { act, screen, waitFor } from '@testing-library/react';

import { manifestHandler } from '../test/manifest.ts';
import { renderAppAt } from '../test/render.tsx';
import { server } from '../test/setup.ts';
import { paged } from '../kernel/api/paging.ts';

/** What the shell reads on every cluster screen: the operator, the rail, the cluster's header and the palette. */
function mockShell() {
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
    http.get('*/api/v1/clusters/c1/subscriptions', () =>
      HttpResponse.json({ data: [], count: 0, page: 1, pageSize: 50 }),
    ),
  );
}

describe('the composed route tree', () => {
  it("reaches the page explaining a disabled feature at that feature's own address", async () => {
    mockShell();
    server.use(manifestHandler(['transfer']));

    renderAppAt('/clusters/c1/transfers');

    expect(
      await screen.findByRole('heading', { name: 'transfer is disabled on this installation' }),
    ).toBeInTheDocument();
    expect(screen.getByText('rahdar.features.transfer.enabled=true')).toBeInTheDocument();
    // The place, in the header, still frames the page: the cluster's switcher, contributed by the clusters feature.
    expect(await screen.findByRole('button', { name: /^Cluster prod-eu/ })).toBeInTheDocument();
  });

  it('brings the time looked at to the next page that takes one, and drops it when the operator does', async () => {
    mockShell();
    server.use(
      http.get('*/api/v1/clusters/c1/metrics', () =>
        HttpResponse.json({ from: '', to: '', step: 'PT1M', truncated: false, series: [] }),
      ),
      http.get('*/api/v1/clusters/c1/audit', () => HttpResponse.json({ data: [], count: 0, page: 1, pageSize: 100 })),
    );
    globalThis.sessionStorage.clear();
    const from = '2026-12-20T14:00:00.000Z';
    const to = '2026-12-20T14:20:00.000Z';
    const { router } = renderAppAt(`/clusters/c1/metrics?from=${from}&to=${to}`);
    const shownTime = /^2026-12-20 .+ to /;
    const user = userEvent.setup();
    const at = () => router.state.location;

    expect(await screen.findByRole('button', { name: shownTime })).toBeInTheDocument();
    await user.click(await screen.findByRole('link', { name: 'Audit' }));
    await waitFor(() => expect(at().pathname).toBe('/clusters/c1/audit'));
    expect(at().search).toEqual({ from, to });
    expect(screen.getByRole('link', { name: 'Audit' })).toHaveAttribute('aria-current', 'page');

    // A page without a time has none in its address, and the window waits for the next page that has.
    await act(() => router.navigate({ to: '/clusters/c1/subscriptions' as never }));
    expect(at().search).toEqual({});
    await act(() => router.navigate({ to: '/clusters/c1/audit' as never }));
    expect(at().search).toEqual({ from, to });

    // A link to one event finds it whenever it happened.
    await act(() => router.navigate({ to: '/clusters/c1/audit' as never, search: { parentId: 7 } as never }));
    expect(at().search).toEqual({ parentId: 7 });
    await act(() => router.navigate({ to: '/clusters/c1/audit' as never }));

    await user.click(await screen.findByRole('button', { name: shownTime }));
    await user.click(await screen.findByRole('button', { name: 'Any time' }));
    await waitFor(() => expect(at().search).toEqual({}));
    await user.click(screen.getByRole('link', { name: 'Metrics' }));
    await waitFor(() => expect(at().pathname).toBe('/clusters/c1/metrics'));
    expect(at().search).toEqual({});
  });

  it('routes a page a feature adds outside any cluster', async () => {
    renderAppAt('/change-password');

    expect(await screen.findByRole('heading', { name: 'Change your password' })).toBeInTheDocument();
  });
});
