import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import type { EstateClusterRow } from './api.ts';
import { measure, overview, row, TOTALS } from './fixtures.ts';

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

const { ClusterGrid } = await import('./ClusterGrid.tsx');

beforeEach(() => {
  router.search = {};
  router.navigate.mockReset();
});

const ARTEMIS = { id: 'artemis', name: 'Apache ActiveMQ Artemis' };
const KAFKA = { id: 'kafka', name: 'Apache Kafka' };

const healthy = (n: number, prefix = 'quiet') =>
  Array.from({ length: n }, (_, i) => row(`${prefix}${i}`, `${prefix}-${String(i).padStart(3, '0')}`));

function show(clusters: EstateClusterRow[], extra: Parameters<typeof overview>[0] = {}) {
  const view = overview({
    totals: { ...TOTALS, clusters: clusters.length },
    systems: [{ system: ARTEMIS, clusters }],
    ...extra,
  });
  return renderWithProviders(<ClusterGrid overview={view} now={Date.now()} />);
}

/** What the search function a navigate call was given makes of an empty search. */
const written = (call = 0) => {
  const { search } = router.navigate.mock.calls[call][0] as { search: (prev: Record<string, unknown>) => unknown };
  return search({});
};

describe('the clusters by system', () => {
  it('labels all four filters visibly, so they read on one line', () => {
    show(healthy(2));

    expect(screen.getByRole('combobox', { name: 'System' })).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: 'Environment' })).toBeInTheDocument();
    expect(screen.getByRole('radiogroup', { name: 'Health' })).toBeInTheDocument();
    expect(screen.getByRole('radiogroup', { name: 'View' })).toBeInTheDocument();
    expect(screen.getByText('2 of 2 clusters')).toBeInTheDocument();
  });

  it('lists the clusters that need attention first, as cards, and the healthy ones after them as tiles', () => {
    show([
      ...healthy(3),
      row('bad', 'zz-degraded', {
        health: 'DEGRADED',
        healthCause: 'A node is down.',
        healthNotes: ['A node is down.', 'Disk is 90% full.'],
      }),
    ]);

    const links = screen
      .getAllByRole('link')
      .map((l) => l.textContent)
      .filter((name) => name !== 'Open clusters');
    expect(links[0]).toBe('zz-degraded');
    expect(links.slice(1)).toEqual(['quiet-000', 'quiet-001', 'quiet-002']);
    expect(
      screen.getByRole('heading', { level: 3, name: /Apache ActiveMQ Artemis\s*4 clusters, 1 needs attention/ }),
    ).toBeInTheDocument();
    expect(screen.getByText('A node is down.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '1 more cause' })).toBeInTheDocument();
  });

  it('never calls a cluster with a firing alert or a stalled subscription healthy', () => {
    show([
      row('a', 'alerting', { firingAlerts: 1 }),
      row('s', 'stalling', { needsAttention: true, stalledSubscriptions: 1 }),
      ...healthy(1),
    ]);

    const card = (name: string) => screen.getByRole('link', { name }).closest('li') as HTMLElement;
    expect(within(card('alerting')).getByText('Warning')).toBeInTheDocument();
    expect(within(card('stalling')).getByText('Warning')).toBeInTheDocument();
    expect(within(card('alerting')).queryByText('Healthy')).toBeNull();
    expect(within(card('stalling')).queryByText('Healthy')).toBeNull();
    expect(
      screen.getByRole('heading', { level: 3, name: /Apache ActiveMQ Artemis\s*3 clusters, 2 need attention/ }),
    ).toBeInTheDocument();
  });

  it('never gives a stale cluster a bare OK: the badge says it is stale and how long', () => {
    show([
      row('old', 'edge', {
        freshness: { asOf: new Date(Date.now() - 4 * 60_000).toISOString(), state: 'STALE', reason: null },
      }),
    ]);
    const card = screen.getByRole('link', { name: 'edge' }).closest('li') as HTMLElement;
    expect(within(card).getByText(/^Stale · 4m/)).toBeInTheDocument();
    expect(within(card).queryByText('Healthy')).not.toBeInTheDocument();
    expect(within(card).getByText('Health when last read: Healthy')).toBeInTheDocument();
  });

  it('says a Kafka cluster has no dead letters and does not report messages in flight or added', () => {
    show([
      row('k', 'events', {
        health: 'DEGRADED',
        healthNotes: ['3 under-replicated partitions'],
        healthCause: '3 under-replicated partitions',
        inFlight: measure(null, 'UNAVAILABLE', 'Not reported by Apache Kafka.'),
        deadLetters: { state: 'NOT_APPLICABLE', count: null, reason: 'Kafka has no dead-letter destinations.' },
        rate: {
          ...row('x', 'x').rate,
          state: 'NOT_REPORTED',
          reason: 'Apache Kafka does not report messages added.',
          points: [],
        },
      }),
    ]);
    const card = screen.getByRole('link', { name: 'events' }).closest('li') as HTMLElement;
    expect(within(card).getByText('Not applicable')).toBeInTheDocument();
    expect(within(card).getByText('Not reported by Apache Kafka')).toBeInTheDocument();
    expect(within(card).getByText(/^Not reported: Apache Kafka does not report messages added\./)).toBeInTheDocument();
  });

  it('never reads 0 for what an unreachable cluster could not report', () => {
    show([
      row('d', 'dark', {
        reachability: 'UNREACHABLE',
        health: 'DEGRADED',
        healthCause: 'No answer for 12 min',
        consumers: null,
        backlog: measure(null, 'UNAVAILABLE', 'No answer.'),
        inFlight: measure(null, 'UNAVAILABLE', 'No answer.'),
        nodes: { total: 2, reachable: 1 },
      }),
    ]);
    const card = screen.getByRole('link', { name: 'dark' }).closest('li') as HTMLElement;
    expect(within(card).getAllByText('Unavailable').length).toBeGreaterThanOrEqual(3);
    expect(within(card).getByText('Unreachable')).toBeInTheDocument();
  });

  it('shows more than twelve clusters that need attention as one-line tiles after twelve cards', () => {
    const bad = Array.from({ length: 14 }, (_, i) =>
      row(`b${i}`, `broken-${String(i).padStart(2, '0')}`, { health: 'DEGRADED', healthCause: 'A node is down.' }),
    );
    const { container } = show(bad);
    expect(container.querySelectorAll('li')).toHaveLength(14);
    expect(screen.getAllByText('A node is down.')).toHaveLength(14);
    expect(screen.getAllByRole('definition', { hidden: false }).length).toBeGreaterThan(0);
    // Twelve cards carry the facts list; the other two are tiles without one.
    expect(screen.getAllByText('Dead letters')).toHaveLength(12);
  });

  it('folds each system’s healthy clusters above 96 into one line, and the control keeps its place', async () => {
    const user = userEvent.setup();
    show(healthy(100));

    expect(screen.queryByRole('link', { name: 'quiet-000' })).not.toBeInTheDocument();
    expect(
      screen.getByText(/100 healthy Apache ActiveMQ Artemis clusters: all reachable and live · backlog 12,000/),
    ).toBeInTheDocument();
    const control = screen.getByRole('button', { name: 'Show 100' });
    expect(control).toHaveAttribute('aria-expanded', 'false');
    await user.click(control);
    expect(screen.getByRole('link', { name: 'quiet-000' })).toBeInTheDocument();
    const hide = screen.getByRole('button', { name: 'Hide' });
    expect(hide).toBe(control);
    expect(hide).toHaveAttribute('aria-expanded', 'true');
    expect(hide).toHaveFocus();
  });

  it('keeps 96 healthy clusters open', () => {
    show(healthy(96));
    expect(screen.getByRole('link', { name: 'quiet-000' })).toBeInTheDocument();
  });

  it('folds on ?healthy=hide and opens on ?healthy=show whatever the number', () => {
    router.search = { healthy: 'hide' };
    const first = show(healthy(3));
    expect(screen.queryByRole('link', { name: 'quiet-000' })).not.toBeInTheDocument();
    first.unmount();
    router.search = { healthy: 'show' };
    show(healthy(100));
    expect(screen.getByRole('link', { name: 'quiet-000' })).toBeInTheDocument();
  });

  it('says a filter matched nothing, and clears it', async () => {
    const user = userEvent.setup();
    router.search = { health: 'attention' };
    show(healthy(2));
    expect(screen.getByText('No cluster matches these filters')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(written()).toEqual({ system: undefined, env: undefined, health: undefined });
  });

  it('holds the view in the address and shows the table on ?view=table', async () => {
    const user = userEvent.setup();
    show(healthy(2));
    await user.click(screen.getByRole('radio', { name: 'Table' }));
    expect(written()).toEqual({ view: 'table' });
  });

  it('shows every cluster, with its environment, in one table on ?view=table', () => {
    router.search = { view: 'table' };
    show([row('c1', 'prod-emea', { environmentId: 'e1' })], { environments: [{ id: 'e1', name: 'production' }] });
    const table = screen.getByRole('table', { name: 'Clusters' });
    expect(within(table).getByRole('link', { name: 'prod-emea' })).toBeInTheDocument();
    expect(within(table).getByText('production')).toBeInTheDocument();
  });

  it('narrows to a system through the address', async () => {
    const user = userEvent.setup();
    const view = overview({
      totals: { ...TOTALS, clusters: 2 },
      systems: [
        { system: ARTEMIS, clusters: [row('a', 'orders')] },
        { system: KAFKA, clusters: [row('k', 'events')] },
      ],
    });
    renderWithProviders(<ClusterGrid overview={view} now={Date.now()} />);
    await user.selectOptions(screen.getByRole('combobox', { name: 'System' }), 'kafka');
    expect(written()).toEqual({ system: 'kafka' });
  });

  it('states the bound and the cut when 12 of 212 clusters are not listed', () => {
    const cut = healthy(200);
    show(cut, { totals: { ...TOTALS, clusters: 212 }, clustersTruncated: 12 });
    expect(screen.getByText('200 of 212 clusters')).toBeInTheDocument();
    expect(screen.getByText('200 of 212 clusters are shown')).toBeInTheDocument();
    expect(screen.getByText(/The most urgent are listed first\. 12 more are not listed here/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Show 200' })).toBeInTheDocument();
  });
});
