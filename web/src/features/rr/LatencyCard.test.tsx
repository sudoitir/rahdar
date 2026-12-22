import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen } from '@testing-library/react';

import { ledger } from '../../test/features.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import { KAFKA_KINDS, KAFKA_SYSTEM } from '../../test/wire.ts';
import { LatencyCard } from './LatencyCard.tsx';

vi.mock('@tanstack/react-router', async (actual) => ({
  ...(await actual<typeof import('@tanstack/react-router')>()),
  Link: ({ to, children }: { to: string; children: React.ReactNode }) => <a href={to}>{children}</a>,
}));

function serve(state: 'AVAILABLE' | 'REFUSED') {
  server.use(
    http.get('*/api/v1/clusters/c1', () =>
      HttpResponse.json({
        id: 'c1',
        name: 'orders',
        system: KAFKA_SYSTEM,
        kinds: KAFKA_KINDS,
        topology: { clusterId: 'c1', nodes: [] },
        features: ledger({
          'request-reply': { label: 'Requests', group: 'observe', state, reason: 'The account may not browse.' },
        }),
      }),
    ),
    http.get('*/api/v1/clusters/c1/rr/stats', () => HttpResponse.json({ destinations: [] })),
  );
}

describe('LatencyCard', () => {
  it('says the broker refuses tracing to the account, not that there are no flows yet', async () => {
    serve('REFUSED');
    renderWithProviders(<LatencyCard clusterId="c1" />);

    expect(await screen.findByText('The account may not browse.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'See what to grant' })).toBeInTheDocument();
    expect(screen.queryByText('No completed flows yet')).toBeNull();
  });

  it('shows the latency when tracing is allowed', async () => {
    serve('AVAILABLE');
    renderWithProviders(<LatencyCard clusterId="c1" />);

    expect(await screen.findByText('No completed flows yet')).toBeInTheDocument();
  });
});
