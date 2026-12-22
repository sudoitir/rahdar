import { beforeEach, describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';
import type { FiringAlert } from '../../kernel/lanes/api.ts';
import type { EstateSeries, EstateOverview as Overview } from './api.ts';
import {
  backlogRow,
  estateSeries,
  measure,
  metricSeries,
  overview,
  points,
  row,
  silentNode,
  STANDING,
  TOTALS,
} from './fixtures.ts';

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

const alert = (over: Partial<FiringAlert> = {}): FiringAlert => ({
  seq: 1,
  ruleId: 'r1',
  clusterId: 'c1',
  ruleName: 'Backlog growing',
  subjectKey: 'subscription:orders',
  severity: 'WARNING',
  value: 1,
  startedAt: new Date().toISOString(),
  resolvedAt: null,
  ...over,
});

/**
 * Answers the overview with `body` (or `fail` for a 500), the history with `series` and the names of the firing alerts
 * with `firing`, counting every request. Anything else the page asked for would be an unhandled request.
 */
function mockReads(
  body: () => Overview | 'fail',
  series: () => EstateSeries | 'fail' = () => estateSeries(),
  firing: () => FiringAlert[] | 'fail' = () => [],
) {
  const hits = { overview: 0, series: 0, firing: 0, others: 0 };
  const failed = (detail: string) => HttpResponse.json({ title: 'Error', detail }, { status: 500 });
  server.use(
    http.get('*/api/v1/auth/me', () =>
      HttpResponse.json({
        id: 'u1',
        username: 'op',
        mustChangePassword: false,
        grants: [{ scopeType: 'GLOBAL', scopeId: null, permissions: ['*'] }],
      }),
    ),
    http.get('*/api/v1/clusters/*', () => {
      hits.others += 1;
      return failed('The Dashboard asks no cluster by itself.');
    }),
    http.get('*/api/v1/estate/overview', () => {
      hits.overview += 1;
      const result = body();
      return result === 'fail' ? failed('The estate could not be read.') : HttpResponse.json(result);
    }),
    http.get('*/api/v1/estate/series', () => {
      hits.series += 1;
      const result = series();
      return result === 'fail' ? failed('The history could not be read.') : HttpResponse.json(result);
    }),
    http.get('*/api/v1/alerts/firing', () => {
      hits.firing += 1;
      const result = firing();
      if (result === 'fail') return failed('The alerts could not be read.');
      return HttpResponse.json({ data: result, page: 1, pageSize: 50, count: result.length, hasNext: false });
    }),
  );
  return hits;
}

const artemis = { id: 'artemis', name: 'Apache ActiveMQ Artemis' };
const HEALTHY = /is healthy\.|are healthy\./;
const lineOf = (name: string) =>
  within(screen.getByRole('region', { name: 'Clusters' }))
    .getByRole('link', { name })
    .closest('li') as HTMLElement;

describe('the Dashboard', () => {
  it('says it is loading, then that the cluster is healthy only after a whole read of it', async () => {
    mockReads(() => overview());
    renderWithProviders(<EstateOverview />);

    expect(screen.getByText('Loading the estate')).toBeInTheDocument();
    expect(await screen.findByText('prod-emea is healthy.')).toBeInTheDocument();
    expect(screen.getByText(/^2 of 2 nodes answer, read at /)).toBeInTheDocument();
    const line = lineOf('prod-emea');
    expect(within(line).getByText('120')).toBeInTheDocument();
    expect(within(line).getByText('6')).toBeInTheDocument();
    expect(within(line).getByText('5.5')).toBeInTheDocument();
    expect(within(line).getByRole('link', { name: 'prod-emea' })).toHaveAttribute('href', '/clusters/c1');
    expect(screen.queryByRole('list', { name: 'What is not shown' })).not.toBeInTheDocument();
  });

  it('lays the sections out in the order of the questions an operator asks', async () => {
    mockReads(() => overview());
    renderWithProviders(<EstateOverview />);
    await screen.findByText(HEALTHY);

    expect(screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent)).toEqual([
      'Clusters',
      'Messages a second',
      'Messages waiting',
      'Largest backlogs',
      'What happened',
    ]);
  });

  it('never animates a finding in: nothing on the page is marked as new arrival', async () => {
    mockReads(() => overview());
    const { container } = renderWithProviders(<EstateOverview />);
    await screen.findByText(HEALTHY);
    expect(container.querySelector('[data-new]')).toBeNull();
  });

  it('reads the whole estate with three requests, however many clusters there are and however many are in trouble', async () => {
    const many = Array.from({ length: 20 }, (_, i) =>
      row(`k${i}`, `cluster-${i}`, {
        health: 'DEGRADED',
        reachability: 'PARTIAL',
        nodes: { total: 2, reachable: 1 },
        silentNodes: [silentNode(`node-${i}`)],
      }),
    );
    const hits = mockReads(() =>
      overview({
        totals: { ...TOTALS, clusters: 20 },
        systems: [
          { system: artemis, clusters: many.slice(0, 10) },
          { system: { id: 'kafka', name: 'Apache Kafka' }, clusters: many.slice(10) },
        ],
      }),
    );
    renderWithProviders(<EstateOverview />);

    await screen.findByRole('link', { name: 'cluster-19' });
    expect(within(lineOf('cluster-19')).getByText('Kafka')).toBeInTheDocument();
    await new Promise((resolve) => setTimeout(resolve, 150));
    expect(hits).toEqual({ overview: 1, series: 1, firing: 1, others: 0 });
  });

  it('keeps a long list of trouble from hiding the clusters, and opens it by keyboard', async () => {
    const nodes = Array.from({ length: 16 }, (_, i) => silentNode(`node-${i}`));
    mockReads(() =>
      overview({
        systems: [
          {
            system: artemis,
            clusters: [row('c1', 'prod-emea', { health: 'DEGRADED', reachability: 'PARTIAL', silentNodes: nodes })],
          },
        ],
      }),
    );
    const user = userEvent.setup();
    renderWithProviders(<EstateOverview />);

    const all = await screen.findByRole('button', { name: 'Show all 15' });
    expect(all).toHaveAttribute('aria-expanded', 'false');
    const list = all.previousElementSibling as HTMLElement;
    expect(within(list).getAllByRole('listitem')).toHaveLength(10);
    all.focus();
    await user.keyboard('{Enter}');
    expect(within(list).getAllByRole('listitem')).toHaveLength(15);
    expect(screen.getByRole('button', { name: 'Show fewer' })).toHaveFocus();
  });

  it('draws the clusters that need attention first in a large estate, and counts the rest', async () => {
    const many = Array.from({ length: 40 }, (_, i) => row(`k${i}`, `cluster-${i}`));
    many.push(row('bad', 'broken', { health: 'DEGRADED', healthNotes: ['The backup is not caught up.'] }));
    mockReads(() => overview({ totals: { ...TOTALS, clusters: 41 }, systems: [{ system: artemis, clusters: many }] }));
    renderWithProviders(<EstateOverview />);

    await screen.findByRole('link', { name: '17 more clusters' });
    expect(lineOf('broken')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '17 more clusters' })).toHaveAttribute('href', '/clusters');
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
      arriving: { perSecond: null, state: 'UNAVAILABLE', reason: 'No node answers now.', atLeast: false },
      leaving: { perSecond: null, state: 'RESTRICTED', reason: 'You may read part of this cluster.', atLeast: false },
      freshness: { asOf: new Date(Date.now() - 600_000).toISOString(), state: 'STALE', reason: null },
      silentNodes: [silentNode('a'), silentNode('b')],
    });
    mockReads(() =>
      overview({
        totals: {
          ...TOTALS,
          backlog: measure(null, 'UNAVAILABLE', 'No cluster could be read.'),
          firingAlerts: { state: 'WITHHELD', count: null, clusters: null, reason: 'You may read no alerts.' },
        },
        systems: [{ system: { id: 'kafka', name: 'Apache Kafka' }, clusters: [down] }],
        attention: {
          items: [
            {
              kind: 'CLUSTER_UNREACHABLE',
              severity: 'critical',
              clusterId: 'c9',
              clusterName: 'dark-site',
              subject: 'dark-site',
              words: 'Unreachable: no broker answers.',
              since: new Date(Date.now() - 601_000).toISOString(),
              sinceKind: 'FIRST_SEEN',
              target: { view: 'cluster', id: 'c9' },
            },
          ],
          truncated: 0,
        },
        partial: true,
        partialReasons: ['dark-site is not answering.'],
      }),
    );
    renderWithProviders(<EstateOverview />);

    // The cluster is one cause, said once, with how long it is known to have lasted; never "degraded".
    expect(await screen.findByRole('link', { name: 'dark-site has not answered for at least 10 min' })).toHaveAttribute(
      'href',
      '/clusters/c9/topology',
    );
    expect(screen.getByText('none of its 2 nodes')).toBeInTheDocument();
    expect(screen.queryByText(/[Dd]egraded/)).not.toBeInTheDocument();
    const line = lineOf('dark-site');
    expect(within(line).getByText('Unreachable')).toBeInTheDocument();
    expect(within(line).getByText('Kafka')).toBeInTheDocument();
    expect(within(line).getByText('Read 10 min ago')).toBeInTheDocument();
    // What is not known explains itself, reachable by keyboard.
    expect(
      within(line).getByRole('button', { name: /^Unavailable ?: The cluster is not answering\.$/ }),
    ).toBeInTheDocument();
    expect(within(line).getByRole('button', { name: /^Unknown ?: No node answers now\.$/ })).toBeInTheDocument();
    expect(within(line).getByRole('button', { name: /^Withheld ?: You may read part/ })).toBeInTheDocument();
    expect(within(line).queryByText('0')).not.toBeInTheDocument();
    const missing = screen.getByRole('list', { name: 'What is not shown' });
    expect(within(missing).getByText('You may read no alerts.')).toBeInTheDocument();
    expect(within(missing).getByText(/^Alerts of dark-site are withheld: they need alert:read/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /^Unavailable ?: No cluster could be read/ })).toBeInTheDocument();
    expect(screen.queryByText(HEALTHY)).not.toBeInTheDocument();
    expect(screen.getByText(/dark-site is not answering\./)).toBeInTheDocument();
  });

  it('never calls a cluster healthy after a partial read, or while its alert has no name yet', async () => {
    mockReads(() => overview({ partial: true, partialReasons: ['Held operations could not be read.'] }));
    const { unmount } = renderWithProviders(<EstateOverview />);
    expect(await screen.findByText('Not every cluster could be read')).toBeInTheDocument();
    expect(screen.getByText(/Held operations could not be read\./)).toBeInTheDocument();
    unmount();

    mockReads(() =>
      overview({ systems: [{ system: artemis, clusters: [row('c1', 'prod-emea', { firingAlerts: 2 })] }] }),
    );
    renderWithProviders(<EstateOverview />);
    expect(await screen.findByText('prod-emea needs attention')).toBeInTheDocument();
    expect(screen.queryByText(HEALTHY)).not.toBeInTheDocument();
  });

  it('says a system that reports no rates reports none, never as zero', async () => {
    const none = {
      perSecond: null,
      state: 'NOT_REPORTED' as const,
      reason: 'RabbitMQ does not report messages added.',
      atLeast: false,
    };
    mockReads(() =>
      overview({
        systems: [
          {
            system: { id: 'rabbitmq', name: 'RabbitMQ' },
            clusters: [row('c1', 'checkout', { arriving: none, leaving: none })],
          },
        ],
      }),
    );
    renderWithProviders(<EstateOverview />);
    await screen.findByText(HEALTHY);
    const line = lineOf('checkout');
    expect(within(line).queryByText('0')).not.toBeInTheDocument();
    expect(within(line).queryByText('Unknown')).not.toBeInTheDocument();
  });

  it('marks an estimate in words with its reason', async () => {
    mockReads(() =>
      overview({
        totals: { ...TOTALS, backlog: measure(900, 'ESTIMATE', 'edge-eu could not be read and is left out.') },
        systems: [
          {
            system: artemis,
            clusters: [row('c1', 'prod-emea', { backlog: measure(900, 'ESTIMATE', 'Lag is an estimate.') })],
          },
        ],
      }),
    );
    renderWithProviders(<EstateOverview />);

    const chart = await screen.findByRole('region', { name: 'Messages waiting' });
    expect(within(chart).getByRole('button', { name: /^Estimate ?: edge-eu could not be read/ })).toBeInTheDocument();
    expect(
      within(lineOf('prod-emea')).getByRole('button', { name: /^≈\u00a0?\s?900 ?: Lag is an estimate\.$/ }),
    ).toBeInTheDocument();
  });

  it('opens with the node that does not answer, for how long, and what it is to the others', async () => {
    const node = silentNode('payments-b2', { peers: [{ name: 'payments-b1', serving: true }], role: 'BACKUP' });
    mockReads(
      () =>
        overview({
          systems: [
            {
              system: artemis,
              clusters: [
                row('c1', 'payments', {
                  health: 'DEGRADED',
                  reachability: 'PARTIAL',
                  nodes: { total: 2, reachable: 1 },
                  healthNotes: ['payments-b2 is unreachable.', 'The backup is not caught up.'],
                  silentNodes: [node],
                }),
              ],
            },
          ],
        }),
      undefined,
      () => [
        alert({ seq: 4, subjectKey: `node:${node.id}`, ruleName: 'Node down', severity: 'CRITICAL' }),
        alert({ seq: 5, subjectKey: `node:${node.id}`, ruleName: 'Clock skew', startedAt: '2026-01-01T00:00:00Z' }),
      ],
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByRole('link', { name: 'payments-b2 has not answered for 7 min' })).toHaveAttribute(
      'href',
      '/clusters/c1/topology',
    );
    expect(screen.getByText('standby of payments-b1, on payments')).toBeInTheDocument();
    expect(within(lineOf('payments')).getByText('1 of 2 answer')).toBeInTheDocument();
    // The note that repeats it is not said again; the one that does not is, and so is the older alert on the node.
    expect(screen.queryByText(/is unreachable/)).not.toBeInTheDocument();
    expect(screen.getByText('The backup is not caught up')).toBeInTheDocument();
    expect(screen.queryByText(/[Nn]ode down/)).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getAllByText(/[Cc]lock skew/).length).toBeGreaterThan(0));
    const happened = screen.getByRole('region', { name: 'What happened' });
    expect(within(happened).getByText('stopped answering')).toBeInTheDocument();
  });

  it('lists what needs attention and opens each in its own view', async () => {
    mockReads(
      () =>
        overview({
          systems: [{ system: artemis, clusters: [row('c1', 'prod-emea', { firingAlerts: 2 })] }],
          attention: {
            items: [
              {
                kind: 'ALERT',
                severity: 'warning',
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
                words: 'Waiting for your decision. Requested by alice.',
                since: null,
                target: { view: 'approval', id: 'a1' },
              },
            ],
            truncated: 3,
          },
        }),
      undefined,
      () => 'fail',
    );
    renderWithProviders(<EstateOverview />);

    // The alerts have no names to show, so their count still says something is wrong, and that the names are missing.
    expect(await screen.findByRole('link', { name: 'prod-emea: 2 alerts firing' })).toHaveAttribute(
      'href',
      '/alerts?cluster=c1',
    );
    expect(screen.getByText('The names of the firing alerts could not be read.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Purge orders' })).toHaveAttribute('href', '/approvals/a1');
    expect(screen.getByText('Waiting for your decision. Requested by alice')).toBeInTheDocument();
    expect(screen.getByText('3 more need attention.')).toBeInTheDocument();
    expect(screen.queryByText(HEALTHY)).not.toBeInTheDocument();
  });

  it('names an alert of the installation itself, which belongs to no cluster', async () => {
    mockReads(
      () => overview(),
      undefined,
      () => [alert({ clusterId: null, subjectKey: 'rahdar', ruleName: 'Storage quota' })],
    );
    renderWithProviders(<EstateOverview />);
    expect(await screen.findByRole('link', { name: 'Storage quota, on this installation' })).toHaveAttribute(
      'href',
      '/alerts',
    );
  });

  it('lists the top backlogs and stalled subscriptions on their own clusters, and recent changes in the audit', async () => {
    const billing = {
      ...backlogRow('s2', 'billing', {
        backlog: measure(10),
        consumers: 1,
        standing: { ...STANDING, verdict: 'STALLED', cause: 'Its consumers stopped taking messages.' },
      }),
      alerts: [],
    };
    const abandoned = {
      ...backlogRow('s3', 'abandoned', {
        backlog: measure(5),
        consumers: 0,
        standing: { ...STANDING, verdict: 'NO_CONSUMERS' },
      }),
      alerts: [],
    };
    mockReads(() =>
      overview({
        systems: [{ system: artemis, clusters: [row('c1', 'prod-emea', { stalledSubscriptions: 2 })] }],
        topBacklogs: {
          items: [backlogRow('s1', 'orders', { standing: { ...STANDING, net: 2.5 } }), backlogRow('s2', 'billing')],
          truncated: 2,
        },
        troubled: { items: [billing, abandoned], truncated: 1 },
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
              action: 'PURGE_SUBSCRIPTION',
              targetName: 'invoices',
              outcome: 'IN_DOUBT',
            },
          ],
        },
      }),
    );
    renderWithProviders(<EstateOverview />);

    const waiting = await screen.findByRole('region', { name: 'Also waiting' });
    expect(within(waiting).getByRole('link', { name: 'orders' })).toHaveAttribute(
      'href',
      '/clusters/c1/subscriptions?subscription=s1',
    );
    expect(within(waiting).getByText('Growing 2.5/s')).toBeInTheDocument();
    // What is in trouble is said once, above.
    expect(within(waiting).queryByRole('link', { name: 'billing' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'billing has stalled, 10 waiting' })).toHaveAttribute(
      'href',
      '/clusters/c1/subscriptions?subscription=s2',
    );
    expect(screen.getByRole('link', { name: 'abandoned' })).toHaveAttribute(
      'href',
      '/clusters/c1/subscriptions?subscription=s3',
    );
    expect(screen.getByText('No consumers')).toBeInTheDocument();
    expect(screen.getByText('1 more subscription needs you.')).toBeInTheDocument();
    expect(within(waiting).getByRole('link', { name: '2 more' })).toHaveAttribute('href', '/subscriptions?sort=-depth');
    const happened = screen.getByRole('region', { name: 'What happened' });
    const change = within(happened).getByRole('link', { name: 'invoices' });
    expect(change).toHaveAttribute('href', '/clusters/c1/audit?event=7');
    expect(change.closest('li')).toHaveTextContent('invoices purged, outcome unknown');
    expect(within(happened).getByText('alice')).toBeInTheDocument();
  });

  it('says in one line how many dead letters and expired messages rest, and on which clusters', async () => {
    const resting = (count: number, expired: number | null) => ({
      deadLetters: { state: 'OK' as const, count, reason: null, expired },
    });
    let clusters = [row('c1', 'prod-emea', resting(4210, 955)), row('c2', 'prod-apac')];
    let totals = { ...TOTALS, deadLetters: measure(4210), expired: measure(955) };
    mockReads(() => overview({ systems: [{ system: artemis, clusters }], totals }));
    const { unmount } = renderWithProviders(<EstateOverview />);
    const one = (await screen.findByText('4,210')).closest('p')!;
    expect(one).toHaveTextContent('4,210 dead letters · 955 expired in prod-emea');
    expect(within(one).getByRole('link', { name: 'Dead letters in prod-emea' })).toHaveAttribute(
      'href',
      '/clusters/c1/dead-letters',
    );
    unmount();

    clusters = ['a', 'b', 'c', 'd', 'e'].map((id, i) => row(id, `cluster-${id}`, resting(10 - i, null)));
    totals = { ...TOTALS, deadLetters: measure(40), expired: measure(0) };
    renderWithProviders(<EstateOverview />);
    expect((await screen.findByText('40')).closest('p')).toHaveTextContent(
      '40 dead letters in cluster-a, cluster-b, cluster-c and 2 more',
    );
  });

  it('says nothing of dead letters where there are none', async () => {
    mockReads(() => overview());
    renderWithProviders(<EstateOverview />);
    await screen.findByRole('region', { name: 'Clusters' });
    expect(screen.queryByText(/dead letters/)).not.toBeInTheDocument();
  });

  it('names no columns over a list whose backlogs are all in trouble above', async () => {
    const billing = {
      ...backlogRow('s2', 'billing', { consumers: 0, standing: { ...STANDING, verdict: 'NO_CONSUMERS' } }),
      alerts: [],
    };
    mockReads(() =>
      overview({
        topBacklogs: { items: [backlogRow('s2', 'billing')], truncated: 9 },
        troubled: { items: [billing], truncated: 0 },
      }),
    );
    renderWithProviders(<EstateOverview />);

    const waiting = await screen.findByRole('region', { name: 'Also waiting' });
    expect(within(waiting).getByRole('link', { name: '9 more' })).toBeInTheDocument();
    expect(within(waiting).queryByText('State')).not.toBeInTheDocument();
    expect(within(waiting).queryByText('Waiting')).not.toBeInTheDocument();
  });

  it('names the clusters the backlog history leaves out, and never joins its line to a total that has them', async () => {
    const leftOut = [
      {
        cluster: { id: 'k', name: 'events', system: 'kafka' },
        cause: 'NO_SAMPLES' as const,
        reason: 'No samples yet.',
      },
    ];
    let left: typeof leftOut = [];
    mockReads(
      () => overview({ totals: { ...TOTALS, backlog: measure(50_000) } }),
      () =>
        estateSeries({
          metrics: [
            metricSeries('openbroker.enqueued', 'RATE'),
            metricSeries('openbroker.acknowledged', 'RATE'),
            metricSeries('openbroker.backlog', 'GAUGE', { leftOut: left }),
          ],
        }),
    );
    const { client } = renderWithProviders(<EstateOverview />);
    const chart = await screen.findByRole('region', { name: 'Messages waiting' });
    expect(await within(chart).findByText('50,000')).toBeInTheDocument();

    left = leftOut;
    await client.refetchQueries({ queryKey: ['estate', 'series'] });
    expect(
      await within(chart).findByRole('button', { name: /^2 of 3 clusters ?: Left out: 1\. events: No samples yet\.$/ }),
    ).toBeInTheDocument();
    expect(within(chart).queryByText('50,000')).not.toBeInTheDocument();
  });

  const inTrouble = (over: Partial<Overview['troubled']['items'][number]>) => ({
    ...backlogRow('kafka.group-topic/analytics/Page.Views', 'analytics', {
      kind: 'kafka.group-topic',
      destination: 'Page.Views',
    }),
    alerts: [1],
    ...over,
  });

  const deadLetterQueue = (name: string, waiting: number, over: Partial<typeof STANDING>) =>
    backlogRow(name, name, {
      backlog: measure(waiting),
      consumers: 0,
      standing: { ...STANDING, holds: 'DEAD_LETTERS', newDeadLetters: 0, ...over },
    });

  it('calls a cluster healthy whose only backlogs are dead letters and expired messages at rest', async () => {
    mockReads(() =>
      overview({
        topBacklogs: {
          items: [
            deadLetterQueue('DLQ', 4_210, { verdict: 'NO_CONSUMERS_EXPECTED' }),
            deadLetterQueue('ExpiryQueue', 955, { verdict: 'NO_CONSUMERS_EXPECTED', holds: 'EXPIRED' }),
          ],
          truncated: 0,
        },
      }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('prod-emea is healthy.')).toBeInTheDocument();
    const list = screen.getByRole('region', { name: 'Largest backlogs' });
    expect(within(list).getByText('Dead letters')).toBeInTheDocument();
    expect(within(list).getByText('Expired')).toBeInTheDocument();
    expect(screen.queryByText('No consumers')).not.toBeInTheDocument();
  });

  it('opens on new dead letters in one sentence, and says it once', async () => {
    const dlq = deadLetterQueue('DLQ', 4_210, { verdict: 'DEAD_LETTERS_ARRIVING', newDeadLetters: 12 });
    mockReads(() =>
      overview({
        systems: [{ system: artemis, clusters: [row('c1', 'prod-emea', { needsAttention: true })] }],
        troubled: { items: [{ ...dlq, alerts: [] }], truncated: 0 },
        attention: {
          items: [
            {
              kind: 'DEAD_LETTERS_ARRIVING',
              severity: 'warning',
              clusterId: 'c1',
              clusterName: 'prod-emea',
              subject: 'DLQ',
              words: '12 new dead letters, 4,210 waiting',
              since: null,
              target: { view: 'cluster', id: 'c1' },
            },
          ],
          truncated: 0,
        },
      }),
    );
    renderWithProviders(<EstateOverview />);

    const sentence = 'DLQ: 12 new dead letters, 4,210 waiting';
    expect(await screen.findAllByRole('link', { name: sentence })).toHaveLength(1);
    expect(screen.getByText('DLQ has new dead letters')).toBeInTheDocument();
    expect(screen.queryByText(HEALTHY)).not.toBeInTheDocument();
    expect(screen.queryByText(/stalled/)).not.toBeInTheDocument();
  });

  it('names the rule that fires on a steady group, and keeps the topic apart with its own letters', async () => {
    mockReads(
      () => overview({ troubled: { items: [inTrouble({})], truncated: 0 } }),
      undefined,
      () => [alert({ subjectKey: 'subscription:analytics', ruleName: 'Lag above limit' })],
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByRole('link', { name: 'analytics: lag above limit, 9,000 waiting' })).toBeInTheDocument();
    expect(screen.getByText('on Page.Views, in prod-emea')).toBeInTheDocument();
    const lead = screen.getByRole('region', { name: 'analytics' });
    expect(within(lead).getByText('prod-emea, on Page.Views')).toBeInTheDocument();
    expect(within(lead).getByText('Lag above limit')).toBeInTheDocument();
  });

  it('says a stall the server counts when no line of the page shows it', async () => {
    mockReads(
      () =>
        overview({
          systems: [{ system: artemis, clusters: [row('c1', 'prod-emea', { stalledSubscriptions: 1 })] }],
          troubled: { items: [inTrouble({})], truncated: 0 },
          attention: {
            items: [
              {
                kind: 'STALLED_SUBSCRIPTIONS',
                severity: 'warning',
                clusterId: 'c1',
                clusterName: 'prod-emea',
                subject: 'prod-emea',
                words: '1 subscription has stalled',
                since: null,
                target: { view: 'cluster', id: 'c1' },
              },
            ],
            truncated: 0,
          },
        }),
      undefined,
      () => [alert({ subjectKey: 'subscription:analytics' })],
    );
    renderWithProviders(<EstateOverview />);
    expect(await screen.findByText('1 subscription has stalled')).toBeInTheDocument();
  });

  it('marks the rates of a cluster that leave a silent node out as a floor, like its backlog', async () => {
    mockReads(() =>
      overview({
        totals: { ...TOTALS, nodes: { ...TOTALS.nodes, reachable: 1 } },
        systems: [
          {
            system: artemis,
            clusters: [
              row('c1', 'payments', {
                health: 'DEGRADED',
                reachability: 'PARTIAL',
                nodes: { total: 2, reachable: 1 },
                silentNodes: [{ ...silentNode('b2'), sinceKind: 'FIRST_SEEN' }],
                arriving: { perSecond: 6, state: 'OK', reason: null, atLeast: true },
                leaving: { perSecond: 5.5, state: 'OK', reason: null, atLeast: true },
              }),
            ],
          },
        ],
      }),
    );
    renderWithProviders(<EstateOverview />);
    await screen.findByRole('link', { name: /^b2 has not answered/ });
    expect(within(lineOf('payments')).getAllByText('≥')).toHaveLength(3);
    const chart = screen.getByRole('region', { name: 'Messages a second' });
    expect(await within(chart).findAllByText(/^≥/)).toHaveLength(2);
    // This silence was found and not seen to begin.
    expect(within(chart).getByText('b2 found not answering')).toBeInTheDocument();
  });

  it('never says that nothing else waits of a backlog nobody could read', async () => {
    mockReads(() =>
      overview({
        totals: { ...TOTALS, backlog: measure(null, 'UNAVAILABLE', 'No cluster reported a backlog.') },
        systems: [
          {
            system: artemis,
            clusters: [row('c1', 'prod-emea', { backlog: measure(null, 'UNAVAILABLE', 'It reports no backlog.') })],
          },
        ],
      }),
    );
    const { unmount } = renderWithProviders(<EstateOverview />);
    expect(await screen.findByText('Nothing else is known to wait.')).toBeInTheDocument();
    unmount();

    mockReads(() => overview());
    renderWithProviders(<EstateOverview />);
    expect(await screen.findByText('Nothing else waits.')).toBeInTheDocument();
  });

  it('counts the reasons on the health of a cluster that it was not given', async () => {
    mockReads(() =>
      overview({
        systems: [
          {
            system: artemis,
            clusters: [
              row('c1', 'prod-emea', {
                health: 'DEGRADED',
                healthNotes: ['The backup is not caught up.'],
                healthNotesTruncated: 3,
              }),
            ],
          },
        ],
      }),
    );
    renderWithProviders(<EstateOverview />);
    expect(await screen.findByText('3 more on the health of prod-emea.')).toBeInTheDocument();
  });

  it('announces the cause without the time it has lasted, so a reader is not told of it every minute', async () => {
    mockReads(() =>
      overview({
        systems: [
          {
            system: artemis,
            clusters: [row('c1', 'payments', { reachability: 'PARTIAL', silentNodes: [silentNode('b2')] })],
          },
        ],
      }),
    );
    renderWithProviders(<EstateOverview />);
    await screen.findByRole('link', { name: 'b2 has not answered for 7 min' });
    expect(screen.getByRole('status')).toHaveTextContent(/^b2 does not answer$/);
  });

  it('says recent changes are restricted rather than empty', async () => {
    mockReads(() =>
      overview({ recentChanges: { state: 'RESTRICTED', reason: 'You may read no cluster’s audit.', items: [] } }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('You may read no cluster’s audit.')).toBeInTheDocument();
    expect(screen.queryByText('Nothing has changed.')).not.toBeInTheDocument();
  });

  it('says alerting is off, still says what is wrong with the cluster, and never counts firing alerts', async () => {
    const hits = mockReads(() =>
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
            system: artemis,
            clusters: [
              row('c1', 'prod-emea', {
                health: 'DEGRADED',
                healthNotes: ['A queue is under-replicated.'],
                healthCause: 'A queue is under-replicated.',
                firingAlerts: null,
              }),
            ],
          },
        ],
      }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('Alerting is turned off in this installation.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'prod-emea: a queue is under-replicated' })).toBeInTheDocument();
    expect(screen.queryByText(/alerts? fir/)).not.toBeInTheDocument();
    // Off is not withheld.
    expect(screen.queryByText(/alert:read/)).not.toBeInTheDocument();
    expect(hits.firing).toBeLessThanOrEqual(1);
  });

  it('says consumer health is off instead of leaving the states of the backlogs out unexplained', async () => {
    mockReads(() =>
      overview({
        consumerHealthEnabled: false,
        topBacklogs: { items: [backlogRow('s1', 'orders', { standing: null })], truncated: 0 },
      }),
    );
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText('Consumer health is turned off in this installation.')).toBeInTheDocument();
    const waiting = screen.getByRole('region', { name: 'Largest backlogs' });
    expect(within(waiting).getByRole('link', { name: 'orders' })).toBeInTheDocument();
    expect(within(waiting).queryByText('State')).not.toBeInTheDocument();
    expect(within(waiting).queryByText('Steady')).not.toBeInTheDocument();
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
    expect(screen.queryByRole('region', { name: 'Clusters' })).not.toBeInTheDocument();
    failing = false;
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(screen.getByText(HEALTHY)).toBeInTheDocument());
  });

  it('states a failed refresh above everything and keeps the last read on screen', async () => {
    let failing = false;
    mockReads(() => (failing ? 'fail' : overview()));
    const { client } = renderWithProviders(<EstateOverview />);
    await screen.findByText(HEALTHY);
    expect(screen.queryByText(/^Not current/)).not.toBeInTheDocument();

    failing = true;
    await client.refetchQueries({ queryKey: ['estate', 'overview'] });
    expect(await screen.findByText(/^Not current: this was read at \d\d:\d\d:\d\d\./)).toBeInTheDocument();
    expect(lineOf('prod-emea')).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: 'Retry' }).length).toBeGreaterThan(0);
  });

  it('keeps the overview when only the history fails, and says so in both charts', async () => {
    let failing = true;
    mockReads(
      () => overview(),
      () => (failing ? 'fail' : estateSeries()),
    );
    const user = userEvent.setup();
    renderWithProviders(<EstateOverview />);

    expect(await screen.findByText(HEALTHY)).toBeInTheDocument();
    expect(await screen.findAllByText('The history could not be read.')).toHaveLength(2);
    expect(lineOf('prod-emea')).toBeInTheDocument();
    failing = false;
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(screen.queryByText('The history could not be read.')).not.toBeInTheDocument());
  });

  it('says which clusters a chart leaves out and why, and that there is nothing to draw when it leaves out all', async () => {
    const leftOut = [
      {
        cluster: { id: 'k', name: 'events', system: 'kafka' },
        cause: 'NOT_REPORTED' as const,
        reason: 'Not reported.',
      },
      { cluster: { id: 'w', name: 'shared', system: 'artemis' }, cause: 'WITHHELD' as const, reason: 'Partly read.' },
    ];
    let total = points(60);
    mockReads(
      () => overview(),
      () =>
        estateSeries({
          clusters: 5,
          metrics: [
            metricSeries('openbroker.enqueued', 'RATE', { leftOut, total, reason: 'No cluster reports a rate.' }),
            metricSeries('openbroker.acknowledged', 'RATE', { leftOut, total }),
            metricSeries('openbroker.backlog', 'GAUGE'),
          ],
        }),
    );
    const { client } = renderWithProviders(<EstateOverview />);

    expect(
      await screen.findByRole('button', {
        name: /^3 of 5 clusters ?: Left out: 2\. events: Not reported\. shared: Partly read\.$/,
      }),
    ).toBeInTheDocument();
    total = [];
    await client.refetchQueries({ queryKey: ['estate', 'series'] });
    expect(await screen.findByText('No cluster reports a rate.')).toBeInTheDocument();
  });
});
