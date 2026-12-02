import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { EstateClusterRow, EstateOverview as Overview } from './api.ts';

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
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

const measure = (value: number | null, accuracy: 'EXACT' | 'ESTIMATE' | 'UNAVAILABLE' = 'EXACT', reason?: string) => ({
  value,
  accuracy,
  reason: reason ?? null,
});
const RATE_OK = {
  state: 'OK' as const,
  reason: null,
  windowSeconds: 3600,
  stepSeconds: 300,
  points: [
    { ts: '2026-01-01T10:00:00Z', value: 2 },
    { ts: '2026-01-01T10:05:00Z', value: 6 },
  ],
};

function row(id: string, name: string, over: Partial<EstateClusterRow> = {}): EstateClusterRow {
  return {
    id,
    name,
    environmentId: null,
    health: 'OK',
    healthCause: null,
    reachability: 'REACHABLE',
    lastSeenAt: '2026-01-01T10:00:00Z',
    freshness: { asOf: '2026-01-01T10:00:00Z', state: 'LIVE', reason: null },
    nodes: { total: 2, reachable: 2 },
    backlog: measure(120),
    inFlight: 4,
    consumers: 3,
    subscriptions: 5,
    rate: RATE_OK,
    deadLetters: { state: 'OK', count: 0, reason: null },
    firingAlerts: 0,
    ...over,
  };
}

function overview(over: Partial<Overview> = {}): Overview {
  const clusters = [row('c1', 'prod-emea')];
  return {
    asOf: new Date().toISOString(),
    partial: false,
    partialReasons: [],
    totals: { clusters: 1, backlog: measure(120), inFlight: measure(4), consumers: measure(3) },
    systems: [{ system: { id: 'artemis', name: 'Apache ActiveMQ Artemis' }, clusters }],
    clustersTruncated: 0,
    attention: { items: [], truncated: 0 },
    topBacklogs: { items: [], truncated: 0 },
    stalled: { items: [], truncated: 0 },
    recentChanges: { state: 'OK', reason: null, items: [] },
    alertingEnabled: true,
    consumerHealthEnabled: true,
    ...over,
  };
}

/** Answers the overview with `body` (or `fail` for a 500), and counts every request made to it. */
function mockOverview(body: () => Overview | 'fail') {
  const hits = { count: 0 };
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
      hits.count += 1;
      const result = body();
      return result === 'fail'
        ? HttpResponse.json({ title: 'Error', detail: 'The estate could not be read.' }, { status: 500 })
        : HttpResponse.json(result);
    }),
  );
  return hits;
}

describe('the Dashboard', () => {
  it('says it is loading, then nothing needs attention after a whole read of one cluster', async () => {
    mockOverview(() => overview());
    renderWithProviders(<EstateOverview />);

    expect(screen.getByText('Loading the estate')).toBeInTheDocument();
    expect(await screen.findByText(/Nothing needs attention across 1 cluster\./)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Find across clusters' })).toBeInTheDocument();
    expect(screen.queryByText(/Updated/)).not.toBeInTheDocument();
    const totals = screen.getByRole('region', { name: 'Totals' });
    expect(within(totals).getByText('120')).toBeInTheDocument();
    expect(within(totals).getAllByText('Exact')).toHaveLength(4);
    const table = screen.getByRole('table', { name: 'Clusters' });
    expect(within(table).getByRole('link', { name: 'prod-emea' })).toHaveAttribute('href', '/clusters/c1');
    expect(within(table).getByText('Healthy')).toBeInTheDocument();
    expect(within(table).getByText('2 of 2 reachable')).toBeInTheDocument();
  });

  it('reads the whole estate with one request, however many clusters there are', async () => {
    const many = Array.from({ length: 20 }, (_, i) => row(`k${i}`, `cluster-${i}`));
    const hits = mockOverview(() =>
      overview({
        totals: { clusters: 20, backlog: measure(2400), inFlight: measure(80), consumers: measure(60) },
        systems: [
          { system: { id: 'artemis', name: 'Apache ActiveMQ Artemis' }, clusters: many.slice(0, 10) },
          { system: { id: 'kafka', name: 'Apache Kafka' }, clusters: many.slice(10) },
        ],
      }),
    );
    renderWithProviders(<EstateOverview />);

    const clusters = await screen.findByRole('table', { name: 'Clusters' });
    expect(screen.getAllByRole('table')).toHaveLength(1);
    const names = within(clusters)
      .getAllByRole('row')
      .slice(1)
      .map((r) => r.textContent ?? '');
    // One table, ordered by system and then name: Artemis rows come before Kafka rows.
    const firstKafka = names.findIndex((t: string) => t.includes('Apache Kafka'));
    const lastArtemis = names
      .map((t: string, i: number) => (t.includes('Apache ActiveMQ Artemis') ? i : -1))
      .reduce((a, b) => Math.max(a, b), -1);
    expect(firstKafka).toBeGreaterThan(lastArtemis);
    expect(screen.getByRole('link', { name: 'cluster-19' })).toBeInTheDocument();
    expect(screen.getByText(/Nothing needs attention across 20 clusters\./)).toBeInTheDocument();
    await new Promise((resolve) => setTimeout(resolve, 150));
    expect(hits.count).toBe(1);
  });

  it('never writes 0 for an unreachable cluster, and says it is unreachable rather than degraded', async () => {
    const down = row('c9', 'dark-site', {
      health: 'DEGRADED',
      reachability: 'UNREACHABLE',
      healthCause: 'No broker has answered since 09:00.',
      backlog: measure(null, 'UNAVAILABLE', 'The cluster is not answering.'),
      inFlight: null,
      consumers: null,
      firingAlerts: null,
      rate: { ...RATE_OK, state: 'RESTRICTED', reason: 'You may read part of this cluster.', points: [] },
      freshness: { asOf: new Date(Date.now() - 600_000).toISOString(), state: 'STALE', reason: null },
      deadLetters: { state: 'NOT_APPLICABLE', count: null, reason: 'Kafka has no dead-letter destinations.' },
    });
    mockOverview(() =>
      overview({
        totals: {
          clusters: 1,
          backlog: measure(null, 'UNAVAILABLE', 'No cluster could be read.'),
          inFlight: measure(null, 'UNAVAILABLE', 'No cluster could be read.'),
          consumers: measure(null, 'UNAVAILABLE', 'No cluster could be read.'),
        },
        systems: [{ system: { id: 'kafka', name: 'Apache Kafka' }, clusters: [down] }],
        partial: true,
        partialReasons: ['dark-site is not answering.'],
      }),
    );
    renderWithProviders(<EstateOverview />);

    const table = await screen.findByRole('table', { name: 'Clusters' });
    expect(within(table).getByText('Unreachable')).toBeInTheDocument();
    expect(within(table).queryByText('Degraded')).not.toBeInTheDocument();
    expect(within(table).queryByText('0')).not.toBeInTheDocument();
    expect(within(table).getAllByText('Unavailable').length).toBeGreaterThanOrEqual(3);
    expect(within(table).getByText('Not applicable')).toBeInTheDocument();
    // The withheld figure is the control that explains itself, reachable by keyboard.
    expect(within(table).getByRole('button', { name: /^Withheld: .*alert:read/ })).toBeInTheDocument();
    expect(within(table).getByText(/Stale, 10m old/)).toBeInTheDocument();
    const totals = screen.getByRole('region', { name: 'Totals' });
    expect(within(totals).getAllByText('Unavailable')).toHaveLength(3);
    expect(within(totals).queryByText('0')).not.toBeInTheDocument();
    expect(screen.queryByText(/Nothing needs attention/)).not.toBeInTheDocument();
    expect(screen.getByText(/the read is incomplete: dark-site is not answering\./)).toBeInTheDocument();
  });

  it('does not say Estimate twice when the reason already starts with it', async () => {
    mockOverview(() =>
      overview({
        totals: {
          clusters: 1,
          backlog: measure(900, 'ESTIMATE', 'Estimated from 6 subscriptions.'),
          inFlight: measure(4),
          consumers: measure(3),
        },
      }),
    );
    renderWithProviders(<EstateOverview />);
    expect(await screen.findByText('Estimated from 6 subscriptions.')).toBeInTheDocument();
  });

  it('marks an estimate in words with its reason', async () => {
    mockOverview(() =>
      overview({
        totals: {
          clusters: 3,
          backlog: measure(900, 'ESTIMATE', 'edge-eu could not be read and is left out.'),
          inFlight: measure(4),
          consumers: measure(3),
        },
      }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('Estimate · edge-eu could not be read and is left out.')).toBeInTheDocument();
    expect(screen.getByText('≈ 900')).toBeInTheDocument();
  });

  it('lists what needs attention and opens each in its own view', async () => {
    mockOverview(() =>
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
              kind: 'CLUSTER_UNREACHABLE',
              severity: 'warning',
              clusterId: 'c2',
              clusterName: 'edge-eu',
              subject: 'edge-eu',
              words: 'Unreachable, last seen 09:00',
              since: null,
              target: { view: 'cluster', id: 'c2' },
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
          truncated: 4,
        },
      }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('2 alerts firing')).toBeInTheDocument();
    expect(screen.getByText('Critical')).toBeInTheDocument();
    expect(screen.getByText('Unreachable, last seen 09:00')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open prod-emea' })).toHaveAttribute('href', '/alerts?cluster=c1');
    expect(screen.getByRole('link', { name: 'Open edge-eu' })).toHaveAttribute('href', '/clusters/c2');
    expect(screen.getByRole('link', { name: 'Open Purge orders' })).toHaveAttribute('href', '/approvals/a1');
    expect(screen.getByText(/4 more findings are not shown/)).toBeInTheDocument();
    expect(screen.queryByText(/Nothing needs attention/)).not.toBeInTheDocument();
  });

  it('lists the top backlogs and stalled subscriptions on their own clusters, and recent changes in the audit', async () => {
    const cluster = { id: 'c1', name: 'prod-emea', system: 'artemis' };
    mockOverview(() =>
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
    expect(screen.queryByText(/NO_CONSUMERS/)).not.toBeInTheDocument();
    expect(screen.getByText('2 more not shown.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Purged orders' })).toHaveAttribute('title', 'Purged orders');
    expect(screen.getByRole('link', { name: 'Purged orders' })).toHaveAttribute('href', '/clusters/c1/audit?event=7');
  });

  it('says recent changes are restricted rather than empty', async () => {
    mockOverview(() =>
      overview({ recentChanges: { state: 'RESTRICTED', reason: 'You may read no cluster’s audit.', items: [] } }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('You may read no cluster’s audit.')).toBeInTheDocument();
    expect(screen.queryByText(/No change has been audited/)).not.toBeInTheDocument();
  });

  it('says the Alerts cell is off, with the reason, when alerting is turned off', async () => {
    mockOverview(() => overview({ alertingEnabled: false }));
    renderWithProviders(<EstateOverview />);

    expect(
      await screen.findByRole('button', { name: /Off: Alerting is turned off in this installation\./ }),
    ).toBeInTheDocument();
  });

  it('says consumer health is off instead of listing stalled subscriptions', async () => {
    mockOverview(() => overview({ consumerHealthEnabled: false }));
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('Consumer health is turned off in this installation.')).toBeInTheDocument();
    expect(screen.queryByText('No subscription is stalled.')).not.toBeInTheDocument();
  });

  it('says recent changes could not be read rather than showing none', async () => {
    mockOverview(() =>
      overview({ recentChanges: { state: 'UNAVAILABLE', reason: 'The recent changes could not be read.', items: [] } }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('The recent changes could not be read.')).toBeInTheDocument();
    expect(screen.queryByText(/No change has been audited/)).not.toBeInTheDocument();
  });

  it('teaches what a cluster is and offers to register one when the estate is empty', async () => {
    mockOverview(() =>
      overview({
        totals: { clusters: 0, backlog: measure(0), inFlight: measure(0), consumers: measure(0) },
        systems: [],
      }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('No clusters yet')).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Register cluster' })).toHaveAttribute('href', '/clusters/new');
  });

  it('says why the estate could not be read, and retries', async () => {
    let failing = true;
    mockOverview(() => (failing ? 'fail' : overview()));
    const user = userEvent.setup();
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('The estate could not be read.')).toBeInTheDocument();
    failing = false;
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(screen.getByText(/Nothing needs attention across 1 cluster/)).toBeInTheDocument());
  });
});
