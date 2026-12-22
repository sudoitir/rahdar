import type { CSSProperties } from 'react';
import { describe, expect, it } from 'vitest';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { screen, within } from '@testing-library/react';

import { contentWidth, Frame, renderThemed, settle } from '../../test/browser.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { RouteView } from './api.ts';
import { routeColumns } from './columns.ts';

/** The routes as Chromium lays them out: where a message goes is the answer of the page, so its names are whole. */
const route = (name: string, from: string, to: string, over: object = {}): RouteView =>
  ({
    id: `artemis.divert/${name}`,
    kind: 'artemis.divert',
    kindLabel: { singular: 'Divert', plural: 'Diverts' },
    name,
    routeClass: 'FORWARD',
    source: `artemis.address/${from}`,
    target: `artemis.address/${to}`,
    nativeAttributes: { exclusive: 'false' },
    nodesPresent: 2,
    nodesTotal: 3,
    perNode: [],
    owner: null,
    drift: null,
    ...over,
  }) as RouteView;

const ROUTES = [
  route('orders-audit-copy', 'ORDERS.inbound', 'AUDIT.trail'),
  route('shipping-priority-copy', 'SHIPPING.events', 'SHIPPING.priority', {
    nativeAttributes: { exclusive: 'false', filter: 'priority > 6' },
  }),
  route('audit-archive-dc2', 'AUDIT.trail', 'AUDIT.archive', {
    routeClass: 'LINK',
    kindLabel: { singular: 'Bridge', plural: 'Bridges' },
    nativeAttributes: { started: 'true', connected: 'false' },
  }),
];

const PAGE = { display: 'contents', '--as-cell-bleed': 1 } as CSSProperties;

describe('the routes', () => {
  it.each([1280, 1440, 1920])('name both ends in full in a window %i px wide', async (width) => {
    renderThemed(
      <QueryClientProvider client={new QueryClient()}>
        <Frame width={contentWidth(width)}>
          <div style={PAGE}>
            <DataTable
              label="Routes"
              columns={routeColumns('c1').map((c) => (c.id === 'action' ? { ...c, cell: undefined } : c))}
              data={ROUTES}
              rowKey={(r) => r.id}
              empty={null}
            />
          </div>
        </Frame>
      </QueryClientProvider>,
      'light',
    );
    const grid = await screen.findByRole('grid');
    const heads = within(grid).getAllByRole('columnheader');
    await settle(() => heads.map((h) => h.getBoundingClientRect().width).join());
    const ends = within(grid).getByLabelText('from SHIPPING.events to SHIPPING.priority');
    expect(ends.querySelectorAll('[data-clip]')).toHaveLength(2);
    expect(ends.querySelector('[data-clipped]')).toBeNull();
    // Nor does an end run under the next column.
    expect(ends.scrollWidth).toBeLessThanOrEqual(ends.clientWidth);
  });
});
