import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { waitFor } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

const navigate = vi.fn();
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
}));

const { EstatePalette } = await import('./EstatePalette.tsx');

const FOUND = {
  items: [
    {
      kind: 'subscription',
      kindLabel: 'Queue',
      name: 'orders',
      destination: 'orders',
      cluster: { id: 'c1', name: 'prod-emea', system: 'artemis' },
    },
    {
      kind: 'destination',
      kindLabel: 'Topic',
      name: 'orders.created',
      destination: null,
      cluster: { id: 'c2', name: 'events', system: 'kafka' },
    },
  ],
  truncated: 3,
};

function mockFind() {
  const requests: string[] = [];
  server.use(
    http.get('*/api/v1/estate/find', ({ request }) => {
      requests.push(new URL(request.url).search);
      return HttpResponse.json(FOUND);
    }),
  );
  return requests;
}

type Report = (
  groups: { group: string; actions: { label: string; description?: string; onClick?: () => void }[] }[],
) => void;

describe('the estate palette', () => {
  it('finds across clusters, names the kind and the cluster, and opens the match on its own cluster', async () => {
    const requests = mockFind();
    const report = vi.fn<Report>();
    renderWithProviders(<EstatePalette query="orders" opened report={report as never} />);

    await waitFor(() => expect(report.mock.calls.at(-1)?.[0]).toHaveLength(1));
    const [group] = report.mock.calls.at(-1)![0];
    expect(group.group).toBe('Across clusters');
    expect(group.actions.map((a) => a.label)).toEqual([
      'orders',
      'orders.created',
      '3 more match across clusters. Show all subscriptions matching "orders"',
    ]);
    expect(group.actions[0].description).toBe('Queue · prod-emea');
    expect(group.actions[1].description).toBe('Topic · events');
    expect(requests).toHaveLength(1);

    group.actions[0].onClick?.();
    expect(navigate).toHaveBeenLastCalledWith({ to: '/clusters/c1/subscriptions', search: { q: 'orders' } });
    group.actions[1].onClick?.();
    expect(navigate).toHaveBeenLastCalledWith({ to: '/clusters/c2/destinations', search: { q: 'orders.created' } });
    group.actions[2].onClick?.();
    expect(navigate).toHaveBeenLastCalledWith({ to: '/subscriptions', search: { q: 'orders' } });
  });

  it('searches nothing while closed or with fewer than two characters', async () => {
    const requests = mockFind();
    const report = vi.fn<Report>();
    renderWithProviders(<EstatePalette query="orders" opened={false} report={report as never} />);
    renderWithProviders(<EstatePalette query="o" opened report={report as never} />);

    await waitFor(() => expect(report).toHaveBeenCalledWith([]));
    await new Promise((resolve) => setTimeout(resolve, 100));
    expect(requests).toHaveLength(0);
  });
});
