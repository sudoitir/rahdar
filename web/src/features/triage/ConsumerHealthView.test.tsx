import { describe, expect, it, vi } from 'vitest';
import { http, HttpResponse } from 'msw';
import { screen, within } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { server } from '../../test/setup.ts';

let currentSearch: Record<string, unknown> = {};
const navigateSpy = vi.fn();

vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useParams: () => ({ clusterId: 'c1' }),
  useSearch: () => currentSearch,
  useNavigate: () => navigateSpy,
  // Subscription names are links (ADR-0107); this view is rendered without a router here.
  Link: ({ children, ...rest }: { children: React.ReactNode }) => <a {...(rest as object)}>{children}</a>,
}));

const { ConsumerHealthView } = await import('./ConsumerHealthView.tsx');

function row(over: Record<string, unknown> = {}) {
  const subscription = (over.subscription as string | undefined) ?? 'artemis.queue/orders';
  return {
    name: subscription.slice(subscription.lastIndexOf('/') + 1),
    destination: 'artemis.address/orders',
    subscription: 'artemis.queue/orders',
    kindLabel: { singular: 'Queue', plural: 'Queues' },
    verdict: 'HEALTHY',
    severity: 0,
    cause: 'Keeping up with what arrives.',
    source: 'DERIVED',
    brokerConsumerName: null,
    depth: 0,
    consumers: 3,
    delivering: 0,
    scheduled: 0,
    paused: false,
    depthSlopePerSecond: 0,
    addRate: 1,
    ackRate: 1,
    netRate: 0,
    ackRatePerConsumer: 0.33,
    drainEtaSeconds: null,
    asOf: '2026-09-20T10:00:00Z',
    sampleSpanSeconds: 30,
    stale: false,
    nodesPresent: 1,
    nodesTotal: 1,
    ...over,
  };
}

function page(rows: unknown[]) {
  return { data: rows, count: rows.length, page: 1, pageSize: 200 };
}

function withCluster(system = 'artemis') {
  server.use(
    http.get('*/api/v1/clusters/c1', () => HttpResponse.json({ system: { id: system }, topology: { nodes: [] } })),
  );
}

describe('ConsumerHealthView', () => {
  it('names each verdict in words, so colour is never the only signal', async () => {
    currentSearch = {};
    withCluster();
    server.use(
      http.get('*/api/v1/clusters/c1/consumer-health', () =>
        HttpResponse.json(
          page([
            row({
              subscription: 'artemis.queue/broken',
              verdict: 'NO_CONSUMERS',
              severity: 4,
              consumers: 0,
              depth: 9000,
            }),
            row({ subscription: 'artemis.queue/stuck', verdict: 'STALLED', severity: 4, delivering: 30, depth: 5000 }),
            row({ subscription: 'artemis.queue/DLQ', verdict: 'DEAD_LETTERS_ARRIVING', severity: 4 }),
            row({
              subscription: 'artemis.queue/DLQ.old',
              verdict: 'NO_CONSUMERS_EXPECTED',
              severity: 1,
              holds: 'DEAD_LETTERS',
            }),
            row({
              subscription: 'artemis.queue/ExpiryQueue',
              verdict: 'NO_CONSUMERS_EXPECTED',
              severity: 1,
              holds: 'EXPIRED',
            }),
          ]),
        ),
      ),
    );

    renderWithProviders(<ConsumerHealthView />);

    expect(await screen.findByText('No consumers')).toBeInTheDocument();
    expect(screen.getByText('Stalled')).toBeInTheDocument();
    expect(screen.getByText('New dead letters')).toBeInTheDocument();
    expect(screen.getByText('Dead letters')).toBeInTheDocument();
    expect(screen.getByText('Expired')).toBeInTheDocument();
    // What rests needs nobody.
    expect(screen.getByText(/^3 of 5 on this page need attention/)).toBeInTheDocument();
  });

  it('tells a RabbitMQ queue of one name in two virtual hosts apart, by kind, host and whole id', async () => {
    currentSearch = {};
    withCluster('rabbitmq');
    server.use(
      http.get('*/api/v1/clusters/c1/consumer-health', () =>
        HttpResponse.json(
          page([
            row({
              subscription: 'rabbitmq.quorum-queue/%2F/orders',
              destination: null,
              kindLabel: { singular: 'Quorum queue', plural: 'Quorum queues' },
            }),
            row({
              subscription: 'rabbitmq.classic-queue/shop/orders',
              destination: null,
              kindLabel: { singular: 'Classic queue', plural: 'Classic queues' },
            }),
          ]),
        ),
      ),
    );

    renderWithProviders(<ConsumerHealthView />);

    expect(await screen.findByText('Quorum queue')).toBeInTheDocument();
    expect(screen.getByText('Classic queue')).toBeInTheDocument();
    expect(screen.getByRole('columnheader', { name: /Virtual host/ })).toBeInTheDocument();
    expect(screen.queryByRole('columnheader', { name: /Destination/ })).not.toBeInTheDocument();
    expect(screen.getByText('shop')).toBeInTheDocument();
    expect(screen.getByText('/')).toBeInTheDocument();
    expect(screen.getAllByText('orders')).toHaveLength(2);
  });

  it('is one page with a single h1, and says it is reading while the rows load', async () => {
    currentSearch = {};
    withCluster();
    server.use(
      http.get('*/api/v1/clusters/c1/consumer-health', () =>
        HttpResponse.json(page([row({ subscription: 'artemis.queue/quiet' })])),
      ),
    );

    renderWithProviders(<ConsumerHealthView />);

    expect(screen.getAllByRole('heading', { level: 1 })).toHaveLength(1);
    expect(screen.getByRole('heading', { level: 1, name: 'Consumer health' })).toBeInTheDocument();
    expect(screen.getByText('Reading subscription health…')).toBeInTheDocument();
    expect(await screen.findByText('Nothing on this page needs attention')).toBeInTheDocument();
  });

  it('distinguishes an unmeasured subscription from a healthy one', async () => {
    currentSearch = {};
    withCluster();
    server.use(
      http.get('*/api/v1/clusters/c1/consumer-health', () =>
        HttpResponse.json(
          page([
            row({
              subscription: 'artemis.queue/new-subscription',
              verdict: 'INSUFFICIENT_DATA',
              severity: 0,
              ackRate: null,
              addRate: null,
            }),
          ]),
        ),
      ),
    );

    renderWithProviders(<ConsumerHealthView />);

    // Stated as unmeasured, and never as healthy.
    expect(await screen.findByText('Not measured')).toBeInTheDocument();
    expect(screen.queryByText('Healthy')).not.toBeInTheDocument();
  });

  it('says that a backlog is unavailable, and never that it is zero', async () => {
    currentSearch = {};
    withCluster();
    server.use(
      http.get('*/api/v1/clusters/c1/consumer-health', () =>
        HttpResponse.json(page([row({ verdict: 'INSUFFICIENT_DATA', depth: null })])),
      ),
    );
    renderWithProviders(<ConsumerHealthView />);
    expect(await screen.findByRole('gridcell', { name: 'Unavailable' })).toBeInTheDocument();
  });

  it('states an unmeasured rate rather than rendering it as zero', async () => {
    currentSearch = {};
    withCluster();
    server.use(
      http.get('*/api/v1/clusters/c1/consumer-health', () =>
        HttpResponse.json(
          page([row({ subscription: 'artemis.queue/quiet', ackRate: null, depthSlopePerSecond: null })]),
        ),
      ),
    );

    renderWithProviders(<ConsumerHealthView />);

    // "0.00 msg/s" would read as "throughput stopped", which is a different fact.
    // It says so of what is acknowledged and of the trend; the depth is known, and it is zero.
    expect(await screen.findAllByText('not measured')).toHaveLength(2);
    expect(screen.getByText('nothing waits')).toBeInTheDocument();
    expect(screen.queryByText('0.00 msg/s')).not.toBeInTheDocument();
  });

  it('says a node was unreachable rather than presenting an absence as health', async () => {
    currentSearch = {};
    server.use(
      http.get('*/api/v1/clusters/c1', () =>
        HttpResponse.json({
          system: { id: 'artemis' },
          topology: { nodes: [{ endpoints: [{ name: 'node-2', lastError: 'connection refused' }] }] },
        }),
      ),
      http.get('*/api/v1/clusters/c1/consumer-health', () => HttpResponse.json(page([]))),
    );

    renderWithProviders(<ConsumerHealthView />);

    expect(await screen.findByText(/node-2 could not be reached/)).toBeInTheDocument();
    expect(screen.getByText(/did not answer the last scrape, so this view is incomplete/)).toBeInTheDocument();
  });

  it('reports a failed read rather than an empty cluster', async () => {
    currentSearch = {};
    withCluster();
    server.use(
      http.get('*/api/v1/clusters/c1/consumer-health', () =>
        HttpResponse.json({ title: 'Upstream unavailable', detail: 'the database did not answer' }, { status: 502 }),
      ),
    );

    renderWithProviders(<ConsumerHealthView />);

    // The failure names its cause and offers a retry, and is not reported as an empty cluster.
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Rahdar failed to complete the request');
    expect(within(alert).getByRole('button', { name: 'Retry' })).toBeInTheDocument();
    expect(screen.queryByText('No subscriptions to report on yet')).not.toBeInTheDocument();
  });

  it('offers to clear a filter that matched nothing', async () => {
    currentSearch = { q: 'nope' };
    withCluster();
    server.use(http.get('*/api/v1/clusters/c1/consumer-health', () => HttpResponse.json(page([]))));

    renderWithProviders(<ConsumerHealthView />);

    expect(await screen.findByText(/No subscription matches "nope"/)).toBeInTheDocument();
  });

  it('says which node hides its queues, and never that there are none', async () => {
    withCluster();
    const gap = {
      certain: true,
      reason: 'broker-1 does not let this account list its queues',
      grant: "Access to listQueues for the account's role",
      snippet: '<access method="listQueues"/>',
    };
    server.use(http.get('*/api/v1/clusters/c1/consumer-health', () => HttpResponse.json({ ...page([]), gaps: [gap] })));
    currentSearch = {};
    const { unmount } = renderWithProviders(<ConsumerHealthView />);
    expect(await screen.findByText('No subscriptions where Rahdar could look')).toBeInTheDocument();
    expect(screen.getByText(gap.reason)).toBeInTheDocument();
    expect(screen.queryByText(/^No subscriptions( on this page)?$/)).not.toBeInTheDocument();
    unmount();

    currentSearch = { q: 'nope' };
    renderWithProviders(<ConsumerHealthView />);
    expect(await screen.findByRole('region', { name: 'No subscription matches "nope"' })).toHaveTextContent(
      'There may be others.',
    );
    expect(screen.getByRole('button', { name: 'Clear filters' })).toBeInTheDocument();
  });
});
