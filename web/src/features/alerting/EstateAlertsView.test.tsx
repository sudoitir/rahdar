import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it } from 'vitest';

import { manifestHandler } from '../../test/manifest.ts';
import { renderAppAt } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { ARTEMIS_KINDS, ARTEMIS_SYSTEM } from '../../test/wire.ts';
import { paged } from '../../kernel/api/paging.ts';

/** The estate's Alerts page (alerting spec): what fires across clusters, through the composed app. */
const cluster = (id: string, name: string) => ({
  id,
  name,
  health: 'OK',
  nodeCount: 1,
  updatedAt: '2026-01-01T00:00:00Z',
  environmentId: null,
  system: ARTEMIS_SYSTEM,
  kinds: ARTEMIS_KINDS,
});

const firing = (seq: number, clusterId: string | null, ruleName: string) => ({
  seq,
  ruleId: `r${seq}`,
  clusterId,
  ruleName,
  subjectKey: 'orders',
  severity: 'CRITICAL',
  value: 42,
  startedAt: '2026-12-01T10:00:00Z',
  resolvedAt: null,
});

let lastQuery: URLSearchParams | null = null;

function serve(rows: ReturnType<typeof firing>[], status = 200) {
  server.use(
    http.get('*/api/v1/alerts/firing', ({ request }) => {
      lastQuery = new URL(request.url).searchParams;
      if (status !== 200) return HttpResponse.json({ title: 'Forbidden', status }, { status });
      const cluster = lastQuery.get('cluster');
      const data = cluster ? rows.filter((r) => r.clusterId === cluster) : rows;
      return HttpResponse.json(paged(data));
    }),
  );
}

describe('the estate Alerts page', () => {
  beforeEach(() => {
    lastQuery = null;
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
      http.get('*/api/v1/alerts/firing/counts', () => HttpResponse.json(paged([]))),
      http.get('*/api/v1/clusters', () =>
        HttpResponse.json(paged([cluster('c1', 'prod-emea'), cluster('c2', 'prod-us')])),
      ),
      http.get('*/api/v1/environments', () => HttpResponse.json(paged([]))),
    );
  });

  it('lists what fires across clusters, each leading to its cluster, and the installation in words', async () => {
    serve([firing(2, 'c1', 'Backlog high'), firing(1, null, 'Database slow')]);
    renderAppAt('/alerts');

    expect(await screen.findByRole('heading', { level: 1, name: 'Alerts' })).toBeInTheDocument();
    const grid = await screen.findByRole('grid', { name: 'Firing alerts' });
    await within(grid).findByText('Backlog high');
    expect(within(grid).getByRole('link', { name: 'prod-emea' })).toHaveAttribute('href', '/clusters/c1/alerts');
    // The installation is named in the cluster column, and its rule carries the installation mark.
    expect(within(grid).getAllByText('Installation').length).toBeGreaterThan(0);
    expect(within(grid).getByText('Database slow')).toBeInTheDocument();
  });

  it('says nothing is firing, as distinct from a filter that matches nothing', async () => {
    serve([]);
    renderAppAt('/alerts');

    expect(await screen.findByText('Nothing is firing')).toBeInTheDocument();
    expect(screen.getByText(/on the 2 clusters you may read/)).toBeInTheDocument();
  });

  it('narrows to one cluster in the address, and offers to clear a filter that matches nothing', async () => {
    serve([firing(2, 'c1', 'Backlog high')]);
    const user = userEvent.setup();
    const { router } = renderAppAt('/alerts?cluster=c2');

    expect(await screen.findByText('Nothing is firing on prod-us')).toBeInTheDocument();
    expect(lastQuery?.get('cluster')).toBe('c2');
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    await waitFor(() => expect(router.state.location.search).toEqual({}));
    expect(await screen.findByText('Backlog high')).toBeInTheDocument();
  });

  it('compares the week with the one before, and leads to what still fires', async () => {
    serve([]);
    const row = (subjectKey: string, change: string, over: object = {}) => ({
      clusterId: 'c1',
      ruleId: 'r1',
      ruleName: 'Backlog high',
      subjectKey,
      severity: 'WARNING',
      firings: 3,
      firingsBefore: 1,
      seconds: 7200,
      secondsBefore: 600,
      openSeq: null,
      change,
      ...over,
    });
    server.use(
      http.get('*/api/v1/alerts/week', () =>
        HttpResponse.json({
          from: '2026-12-01T00:00:00Z',
          to: '2026-12-08T00:00:00Z',
          comparable: true,
          more: false,
          rows: [row('orders', 'WORSE', { openSeq: 7 }), row('billing', 'GONE', { firings: 0, seconds: 0 })],
        }),
      ),
    );
    const { router } = renderAppAt('/alerts');
    await userEvent.setup().click(await screen.findByRole('tab', { name: 'This week' }));

    const grid = await screen.findByRole('grid', { name: 'Alerts this week' });
    expect(await within(grid).findByText('Worse')).toBeInTheDocument();
    expect(within(grid).getByText('3×, 2h')).toBeInTheDocument();
    expect(within(grid).getByText('Still firing')).toBeInTheDocument();
    expect(within(grid).getByRole('link', { name: /Backlog high/ })).toHaveAttribute('href', '/alerts/7');
    expect(within(grid).getByText('Gone')).toBeInTheDocument();
    expect(within(grid).getByText('None')).toBeInTheDocument();
    expect(router.state.location.search).toEqual({ view: 'week' });
  });

  it('names the permission when the viewer may read alerts nowhere', async () => {
    serve([], 403);
    renderAppAt('/alerts');

    expect(await screen.findByText(/alert:read permission, on a cluster or on all of them/)).toBeInTheDocument();
    expect(screen.queryByRole('grid', { name: 'Firing alerts' })).not.toBeInTheDocument();
  });

  it('says why the firings could not be read, and retries', async () => {
    let failing = true;
    server.use(
      http.get('*/api/v1/alerts/firing', () =>
        failing
          ? HttpResponse.json({ title: 'Error', detail: 'The alert store is down.' }, { status: 500 })
          : HttpResponse.json(paged([firing(3, 'c2', 'Consumers gone')])),
      ),
    );
    const user = userEvent.setup();
    renderAppAt('/alerts');

    expect(await screen.findByText('The alert store is down.')).toBeInTheDocument();
    failing = false;
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('Consumers gone')).toBeInTheDocument();
  });

  it('keeps the filter for a linked cluster the viewer may not read, and leads back to the rest', async () => {
    let refuse = true;
    server.use(
      http.get('*/api/v1/alerts/firing', () =>
        refuse
          ? HttpResponse.json({ title: 'Not Found', status: 404 }, { status: 404 })
          : HttpResponse.json(paged([firing(4, 'c1', 'Backlog high')])),
      ),
    );
    const user = userEvent.setup();
    const { router } = renderAppAt('/alerts?cluster=c2');

    expect(await screen.findByText('You may not read alerts on prod-us')).toBeInTheDocument();
    expect(screen.getByRole('group', { name: 'Alert filters' })).toBeInTheDocument();
    refuse = false;
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    await waitFor(() => expect(router.state.location.search).toEqual({}));
    expect(await screen.findByText('Backlog high')).toBeInTheDocument();
  });
});
