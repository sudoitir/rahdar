import { beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { EstateSeries, EstateOverview as Overview } from './api.ts';
import { estateSeries, measure, overview, row, TOTALS } from './fixtures.ts';

const router = vi.hoisted(() => ({ search: {} as Record<string, unknown>, navigate: vi.fn() }));

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useSearch: () => router.search,
  useNavigate: () => router.navigate,
  Link: ({
    children,
    to,
    search,
    ...rest
  }: {
    children: React.ReactNode;
    to?: string;
    search?: Record<string, string>;
    className?: string;
    'aria-label'?: string;
  }) => (
    <a href={`${to ?? ''}${search ? `?${new URLSearchParams(search)}` : ''}`} {...rest}>
      {children}
    </a>
  ),
}));

const { EstateOverview } = await import('./EstateOverview.tsx');

beforeEach(() => {
  router.search = {};
  router.navigate.mockReset();
});

/** Answers the overview with `body` (or `fail` for a 500) and the history with `series`, counting every request. */
function mockReads(body: () => Overview | 'fail', series: () => EstateSeries | 'fail' = () => estateSeries()) {
  const hits = { overview: 0, series: 0 };
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/estate/overview', () => {
      hits.overview += 1;
      const result = body();
      return result === 'fail'
        ? HttpResponse.json({ title: 'Error', detail: 'The estate could not be read.' }, { status: 500 })
        : HttpResponse.json(result);
    }),
    http.get('*/api/v1/estate/series', () => {
      hits.series += 1;
      const result = series();
      return result === 'fail'
        ? HttpResponse.json({ title: 'Error', detail: 'The history could not be read.' }, { status: 500 })
        : HttpResponse.json(result);
    }),
  );
  return hits;
}

describe('the Dashboard', () => {
  it('says it is loading, then nothing needs attention only after a whole read of one cluster', async () => {
    mockReads(() => overview());
    renderWithProviders(<EstateOverview />);

    expect(screen.getByText('Loading the estate')).toBeInTheDocument();
    expect(await screen.findByText(/Nothing needs attention across 1 cluster\./)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Find across clusters' })).toBeInTheDocument();
    const totals = screen.getByRole('region', { name: 'Totals' });
    expect(within(totals).getByText('120')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'prod-emea' })).toHaveAttribute('href', '/clusters/c1');
    expect(screen.getByRole('group', { name: 'Dashboard' })).toBeInTheDocument();
  });

  it('lays the panels out in the order of the questions an operator asks', async () => {
    mockReads(() => overview());
    renderWithProviders(<EstateOverview />);
    await screen.findByText(/Nothing needs attention/);

    const headings = screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent);
    expect(headings).toEqual([
      'Needs attention',
      'Over time',
      'Throughput',
      'Backlog',
      'Clusters by system',
      'Top backlogs',
      'Stalled subscriptions',
      'Recent changes',
    ]);
  });

  it('puts the contributors switch in the Over time header, labelled', async () => {
    mockReads(() => overview());
    renderWithProviders(<EstateOverview />);
    await screen.findByText(/Nothing needs attention/);
    const region = screen.getByRole('region', { name: 'Over time' });
    expect(within(region).getByRole('switch', { name: 'Show the largest contributors' })).toBeInTheDocument();
  });

  it('never animates a finding in: nothing on the page is marked as new arrival', async () => {
    mockReads(() => overview());
    const { container } = renderWithProviders(<EstateOverview />);
    await screen.findByText(/Nothing needs attention/);
    expect(container.querySelector('[data-new]')).toBeNull();
  });

  it('reads the whole estate with two requests, however many clusters there are', async () => {
    const many = Array.from({ length: 20 }, (_, i) => row(`k${i}`, `cluster-${i}`));
    const hits = mockReads(() =>
      overview({
        totals: { ...TOTALS, clusters: 20 },
        systems: [
          { system: { id: 'artemis', name: 'Apache ActiveMQ Artemis' }, clusters: many.slice(0, 10) },
          { system: { id: 'kafka', name: 'Apache Kafka' }, clusters: many.slice(10) },
        ],
      }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByRole('link', { name: 'cluster-19' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 3, name: /Apache Kafka/ })).toBeInTheDocument();
    expect(screen.getByText(/Nothing needs attention across 20 clusters\./)).toBeInTheDocument();
    await new Promise((resolve) => setTimeout(resolve, 150));
    expect(hits).toEqual({ overview: 1, series: 1 });
  });

  it('never writes 0 for an unreachable cluster, and says it is unreachable rather than degraded', async () => {
    const down = row('c9', 'dark-site', {
      health: 'DEGRADED',
      reachability: 'UNREACHABLE',
      healthCause: 'No broker has answered since 09:00.',
      healthNotes: ['No broker has answered since 09:00.'],
      backlog: measure(null, 'UNAVAILABLE', 'The cluster is not answering.'),
      inFlight: measure(null, 'UNAVAILABLE', 'The cluster is not answering.'),
      consumers: null,
      firingAlerts: null,
      nodes: { total: 2, reachable: 0 },
      rate: { ...row('x', 'x').rate, state: 'RESTRICTED', reason: 'You may read part of this cluster.', points: [] },
      freshness: { asOf: new Date(Date.now() - 600_000).toISOString(), state: 'STALE', reason: null },
      deadLetters: { state: 'NOT_APPLICABLE', count: null, reason: 'Kafka has no dead-letter destinations.' },
    });
    mockReads(() =>
      overview({
        totals: {
          ...TOTALS,
          backlog: measure(null, 'UNAVAILABLE', 'No cluster could be read.'),
          inFlight: measure(null, 'UNAVAILABLE', 'No cluster could be read.'),
          consumers: measure(null, 'UNAVAILABLE', 'No cluster could be read.'),
          deadLetters: measure(null, 'UNAVAILABLE', 'No cluster could be read.'),
          firingAlerts: { state: 'WITHHELD', count: null, clusters: null, reason: 'You may read no alerts.' },
        },
        systems: [{ system: { id: 'kafka', name: 'Apache Kafka' }, clusters: [down] }],
        partial: true,
        partialReasons: ['dark-site is not answering.'],
      }),
    );
    renderWithProviders(<EstateOverview />);

    const card = (await screen.findByRole('link', { name: 'dark-site' })).closest('li') as HTMLElement;
    expect(within(card).getByText('Unreachable')).toBeInTheDocument();
    expect(within(card).queryByText('Degraded')).not.toBeInTheDocument();
    expect(within(card).getAllByText('Unavailable').length).toBeGreaterThanOrEqual(3);
    expect(within(card).getByText('Not applicable')).toBeInTheDocument();
    // The withheld figure is the control that explains itself, reachable by keyboard.
    expect(within(card).getByRole('button', { name: /^Withheld: .*alert:read/ })).toBeInTheDocument();
    expect(within(card).getByText('Figures 10m old')).toBeInTheDocument();
    const totals = screen.getByRole('region', { name: 'Totals' });
    expect(within(totals).getAllByText('Unavailable')).toHaveLength(4);
    expect(within(totals).queryByText('0')).not.toBeInTheDocument();
    expect(screen.queryByText(/Nothing needs attention/)).not.toBeInTheDocument();
    expect(screen.getByText(/the read is incomplete: dark-site is not answering\./)).toBeInTheDocument();
  });

  it('marks an estimate in words with its reason', async () => {
    mockReads(() =>
      overview({
        totals: { ...TOTALS, backlog: measure(900, 'ESTIMATE', 'edge-eu could not be read and is left out.') },
      }),
    );
    renderWithProviders(<EstateOverview />);

    const totals = await screen.findByRole('region', { name: 'Totals' });
    expect(
      within(totals).getByRole('button', { name: /^Estimate: see why: Estimate: edge-eu could not be read/ }),
    ).toBeInTheDocument();
    expect(within(totals).getByText('≈ 900')).toBeInTheDocument();
  });

  it('lists what needs attention and opens each in its own view', async () => {
    mockReads(() =>
      overview({
        attention: {
          items: [
            {
              kind: 'ALERT',
              severity: 'critical',
              clusterId: 'c1',
              clusterName: 'prod-emea',
              subject: 'prod-emea',
              words: '2 alerts firing',
              since: null,
              target: { view: 'alerts', id: 'c1' },
            },
            {
              kind: 'APPROVAL',
              severity: 'info',
              clusterId: null,
              clusterName: null,
              subject: 'Purge orders',
              words: 'Waiting for your decision',
              since: null,
              target: { view: 'approval', id: 'a1' },
            },
          ],
          truncated: 0,
        },
      }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('2 alerts firing')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open prod-emea' })).toHaveAttribute('href', '/alerts?cluster=c1');
    expect(screen.getByRole('link', { name: 'Open Purge orders' })).toHaveAttribute('href', '/operations/a1');
    expect(screen.queryByText(/Nothing needs attention/)).not.toBeInTheDocument();
  });

  it('lists the top backlogs and stalled subscriptions on their own clusters, and recent changes in the audit', async () => {
    const cluster = { id: 'c1', name: 'prod-emea', system: 'artemis' };
    mockReads(() =>
      overview({
        topBacklogs: {
          items: [{ cluster, subscriptionId: 's1', name: 'orders', destination: 'orders', backlog: measure(9000) }],
          truncated: 2,
        },
        stalled: {
          items: [
            {
              cluster,
              subscriptionId: 's2',
              name: 'billing',
              verdict: 'NO_CONSUMERS',
              cause: 'Its consumers stopped taking messages.',
              depth: 10,
              consumers: 1,
            },
          ],
          truncated: 0,
        },
        recentChanges: {
          state: 'OK',
          reason: null,
          items: [
            {
              id: 7,
              ts: new Date().toISOString(),
              clusterId: 'c1',
              clusterName: 'prod-emea',
              username: 'alice',
              action: 'Purged',
              targetName: 'orders',
              outcome: 'SUCCEEDED',
            },
          ],
        },
      }),
    );
    renderWithProviders(<EstateOverview />);

    const orders = await screen.findByRole('link', { name: 'orders' });
    expect(orders).toHaveAttribute('href', '/clusters/c1/subscriptions?subscription=s1');
    expect(screen.getByRole('link', { name: 'billing' })).toHaveAttribute(
      'href',
      '/clusters/c1/subscriptions?subscription=s2',
    );
    expect(screen.getByText('Its consumers stopped taking messages.')).toBeInTheDocument();
    expect(screen.getByText('No consumers')).toBeInTheDocument();
    expect(screen.getByText('2 more not shown.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Purged orders' })).toHaveAttribute('href', '/clusters/c1/audit?event=7');
  });

  it('says recent changes are restricted rather than empty', async () => {
    mockReads(() =>
      overview({ recentChanges: { state: 'RESTRICTED', reason: 'You may read no cluster’s audit.', items: [] } }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('You may read no cluster’s audit.')).toBeInTheDocument();
    expect(screen.queryByText(/No change has been audited/)).not.toBeInTheDocument();
  });

  it('says alerting is off, in the tile and on the cluster, and never counts firing alerts', async () => {
    mockReads(() =>
      overview({
        alertingEnabled: false,
        totals: {
          ...TOTALS,
          firingAlerts: {
            state: 'OFF',
            count: null,
            clusters: null,
            reason: 'Alerting is turned off in this installation.',
          },
        },
        systems: [
          {
            system: { id: 'artemis', name: 'Apache ActiveMQ Artemis' },
            clusters: [
              row('c1', 'prod-emea', {
                health: 'DEGRADED',
                healthNotes: ['A node is down.'],
                healthCause: 'A node is down.',
              }),
            ],
          },
        ],
      }),
    );
    renderWithProviders(<EstateOverview />);

    const totals = await screen.findByRole('region', { name: 'Totals' });
    expect(within(totals).getByText('Off')).toBeInTheDocument();
    expect(within(totals).getByText('Alerting is turned off in this installation.')).toBeInTheDocument();
    expect(screen.queryByText(/alerts? firing/)).not.toBeInTheDocument();
    expect(
      screen.getByRole('button', { name: /Off: Alerting is turned off in this installation\./ }),
    ).toBeInTheDocument();
  });

  it('says consumer health is off instead of listing stalled subscriptions', async () => {
    mockReads(() => overview({ consumerHealthEnabled: false }));
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('Consumer health is turned off in this installation.')).toBeInTheDocument();
    expect(screen.queryByText('No subscription is stalled.')).not.toBeInTheDocument();
  });

  it('teaches what a cluster is and offers to register one when the estate is empty', async () => {
    mockReads(() => overview({ totals: { ...TOTALS, clusters: 0 }, systems: [] }));
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('No clusters yet')).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Register cluster' })).toHaveAttribute('href', '/clusters/new');
  });

  it('says why the estate could not be read, with no zeros, and retries', async () => {
    let failing = true;
    mockReads(() => (failing ? 'fail' : overview()));
    const user = userEvent.setup();
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('The estate could not be read.')).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Totals' })).not.toBeInTheDocument();
    failing = false;
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(screen.getByText(/Nothing needs attention across 1 cluster/)).toBeInTheDocument());
  });

  it('states a failed refresh in the toolbar and keeps the last read on screen', async () => {
    let failing = false;
    mockReads(() => (failing ? 'fail' : overview()));
    const { client } = renderWithProviders(<EstateOverview />);
    await screen.findByText(/Nothing needs attention/);
    expect(screen.getByText(/all 1 cluster current/)).toBeInTheDocument();

    failing = true;
    await client.refetchQueries({ queryKey: ['estate', 'overview'] });
    expect(await screen.findByText(/The latest read failed · showing the read from/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'prod-emea' })).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: 'Retry' }).length).toBeGreaterThan(0);
  });

  it('keeps the overview when only the history fails, and says so inside the charts', async () => {
    mockReads(
      () => overview(),
      () => 'fail',
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText(/Nothing needs attention across 1 cluster/)).toBeInTheDocument();
    expect(await screen.findAllByText('The history could not be read.')).toHaveLength(2);
    expect(screen.getByRole('region', { name: 'Totals' })).toBeInTheDocument();
  });
});
