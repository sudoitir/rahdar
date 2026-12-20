import { describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { bucketGrid } from '../../kernel/metrics/axis.ts';
import { renderWithProviders } from '../../test/render.tsx';
import { ApiError } from '../../kernel/api/request.ts';
import { estateSeries, metricSeries, points, SERIES_TO } from './fixtures.ts';
import { gaps, gridRows, leftOutSummary, seriesGrid } from './trendData.ts';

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

const { Trends, SplitToggle } = await import('./Trends.tsx');

const read = (data = estateSeries(), over = {}) => ({
  data,
  isPending: false,
  error: null,
  refetch: () => {},
  ...over,
});

describe('the history rows', () => {
  it('lays every series on the same grid, with null rows where a bucket is missing', () => {
    const series = estateSeries({
      metrics: [metricSeries('openbroker.enqueued', 'RATE', { total: points(60, () => 5, { skip: [10, 11] }) })],
    });
    const grid = seriesGrid(series);
    expect(grid).toHaveLength(60);
    const rows = gridRows(grid, [
      { name: 'added', points: series.metrics[0].total },
      { name: 'acked', points: [] },
    ]);
    expect(rows).toHaveLength(60);
    expect(rows.filter((r) => r.added === null)).toHaveLength(2);
    expect(rows.every((r) => r.acked === null)).toBe(true);
    expect(rows.map((r) => r.ts)).toEqual(grid);
  });

  it('shifts the previous window onto the current axis', () => {
    const series = estateSeries();
    const grid = seriesGrid(series);
    const previous = series.metrics[0].previous;
    const rows = gridRows(grid, [{ name: 'p', points: previous, shiftMs: 3_600_000 }]);
    expect(rows.every((r) => r.p !== null)).toBe(true);
  });

  it('finds the stretches with no samples, for the shaded areas', () => {
    const grid = bucketGrid(SERIES_TO - 600_000, SERIES_TO, 60);
    const rows = gridRows(grid, [{ name: 'v', points: points(10, () => 1, { skip: [0, 1, 5] }) }]);
    expect(gaps(rows, 'v', 60_000)).toHaveLength(2);
  });

  it('says what was left out, by cause', () => {
    const metric = metricSeries('openbroker.enqueued', 'RATE', {
      leftOut: [
        {
          cluster: { id: 'a', name: 'a', system: 'kafka' },
          cause: 'NOT_REPORTED',
          reason: 'Kafka does not report it.',
        },
        { cluster: { id: 'b', name: 'b', system: 'kafka' }, cause: 'WITHHELD', reason: 'Partly readable.' },
      ],
      leftOutTruncated: 3,
    });
    expect(leftOutSummary(metric)).toBe(
      '5 clusters left out: 1 not reported by their system, 1 withheld (you read only some of their subscriptions), 3 more not listed',
    );
  });
});

describe('the Over time panels', () => {
  it('shows both panels with their coverage notes, and what a cluster left out was', async () => {
    const user = userEvent.setup();
    const data = estateSeries({
      clusters: 5,
      metrics: [
        metricSeries('openbroker.enqueued', 'RATE', {
          leftOut: [
            {
              cluster: { id: 'k', name: 'events', system: 'kafka' },
              cause: 'NOT_REPORTED',
              reason: 'Kafka does not report messages added.',
            },
            {
              cluster: { id: 'w', name: 'shared', system: 'artemis' },
              cause: 'WITHHELD',
              reason: 'You read only some of its subscriptions.',
            },
          ],
        }),
        metricSeries('openbroker.acknowledged', 'RATE'),
        metricSeries('openbroker.backlog', 'GAUGE', { accuracy: 'ESTIMATE', reason: 'includes Kafka lag.' }),
      ],
    });
    renderWithProviders(<Trends read={read(data)} range="1h" />);

    expect(screen.getByRole('heading', { level: 2, name: 'Throughput' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: 'Backlog' })).toBeInTheDocument();
    expect(screen.getByText(/2 clusters left out: 1 not reported by their system, 1 withheld/)).toBeInTheDocument();
    expect(screen.getByText('Estimate: includes Kafka lag.')).toBeInTheDocument();
    expect(screen.getByText('3 of 5 clusters')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Which clusters were left out' }));
    expect(screen.getByText(/events: Kafka does not report messages added\./)).toBeInTheDocument();
    expect(screen.getByText(/shared: You read only some of its subscriptions\./)).toBeInTheDocument();
  });

  it('says each unit once above its plot and lists the lines in a legend under it', () => {
    const data = estateSeries({
      clusters: 3,
      metrics: [
        metricSeries('openbroker.enqueued', 'RATE'),
        metricSeries('openbroker.acknowledged', 'RATE'),
        metricSeries('openbroker.backlog', 'GAUGE', { accuracy: 'ESTIMATE', reason: 'includes Kafka lag.' }),
      ],
    });
    renderWithProviders(<Trends read={read(data)} range="1h" />);

    expect(screen.getByText('Messages per second')).toBeInTheDocument();
    expect(screen.getByText('Messages, estimated')).toBeInTheDocument();
    const [throughput] = screen.getAllByRole('list', { name: 'Legend' });
    expect(
      within(throughput)
        .getAllByRole('listitem')
        .map((i) => i.textContent),
    ).toEqual(['Added/s', 'Acked/s', expect.stringMatching(/^Added, /)]);
  });

  it('opens and closes its inline actions with aria-expanded', async () => {
    const user = userEvent.setup();
    renderWithProviders(<Trends read={read()} range="1h" />);

    const [toggle] = screen.getAllByRole('button', { name: 'Show this window as a table' });
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    await user.click(toggle);
    expect(screen.getAllByRole('button', { name: 'Hide the table' })[0]).toHaveAttribute('aria-expanded', 'true');
  });

  it('shows a missing bucket as a row that says there are no samples, never as zero', async () => {
    const user = userEvent.setup();
    const data = estateSeries({
      metrics: [
        metricSeries('openbroker.enqueued', 'RATE', { total: points(60, () => 5, { skip: [20] }) }),
        metricSeries('openbroker.acknowledged', 'RATE'),
        metricSeries('openbroker.backlog', 'GAUGE'),
      ],
    });
    renderWithProviders(<Trends read={read(data)} range="1h" />);
    const [open] = screen.getAllByRole('button', { name: 'Show this window as a table' });
    await user.click(open);
    const table = await screen.findByRole('table', { name: 'Throughput' });
    expect(within(table).getAllByText('No samples').length).toBeGreaterThanOrEqual(1);
    expect(within(table).getAllByRole('row')).toHaveLength(61);
  });

  it('says why there is no comparison when the previous window is under-sampled', () => {
    const data = estateSeries({
      metrics: [
        metricSeries('openbroker.enqueued', 'RATE', { previousCoverage: 0.2 }),
        metricSeries('openbroker.acknowledged', 'RATE'),
        metricSeries('openbroker.backlog', 'GAUGE'),
      ],
    });
    renderWithProviders(<Trends read={read(data)} range="1h" />);
    expect(screen.getByText('No comparison: the previous hour is not fully sampled')).toBeInTheDocument();
  });

  it('says every cluster was left out when nothing could be plotted', () => {
    const everyone = [
      { cluster: { id: 'a', name: 'a', system: 'artemis' }, cause: 'WITHHELD' as const, reason: 'Partly readable.' },
    ];
    const data = estateSeries({
      clusters: 1,
      metrics: (['openbroker.enqueued', 'openbroker.acknowledged'] as const)
        .map((m) => metricSeries(m, 'RATE', { total: [], previous: [], accuracy: 'UNAVAILABLE', leftOut: everyone }))
        .concat(
          metricSeries('openbroker.backlog', 'GAUGE', {
            total: [],
            previous: [],
            accuracy: 'UNAVAILABLE',
            leftOut: everyone,
          }),
        ),
    });
    renderWithProviders(<Trends read={read(data)} range="1h" />);
    expect(screen.getAllByText(/1 cluster left out: 1 withheld/)).toHaveLength(2);
    expect(screen.getAllByText('Nothing to plot in this window')).toHaveLength(2);
    expect(screen.getAllByText(/Every cluster was left out/)).toHaveLength(2);
  });

  it('says the history could not be read, in the charts alone', () => {
    const error = new ApiError(500, { title: 'Error', detail: 'The history could not be read.' });
    renderWithProviders(<Trends read={{ data: undefined, isPending: false, error, refetch: vi.fn() }} range="1h" />);
    expect(screen.getAllByText('The history could not be read.')).toHaveLength(2);
  });
});

describe('the Over time header', () => {
  it('holds the contributors switch, labelled, in the header of both panels', () => {
    renderWithProviders(
      <Trends
        read={read(estateSeries({ metrics: [] }))}
        range="1h"
        control={<SplitToggle checked={false} clusters={5} onChange={() => {}} />}
      />,
    );
    const region = screen.getByRole('region', { name: 'Over time' });
    expect(within(region).getByRole('switch', { name: 'Show the largest contributors' })).toBeInTheDocument();
    expect(within(region).getByRole('heading', { level: 2, name: 'Throughput' })).toBeInTheDocument();
  });
});

describe('the split toggle', () => {
  it('is off and says why with one cluster', () => {
    renderWithProviders(<SplitToggle checked={false} clusters={1} onChange={() => {}} />);
    expect(screen.getByRole('switch', { name: 'Show the largest contributors' })).toBeDisabled();
    expect(screen.getByText('Only one cluster reports throughput')).toBeInTheDocument();
  });

  it('switches on with several clusters', async () => {
    const onChange = vi.fn();
    renderWithProviders(<SplitToggle checked={false} clusters={5} onChange={onChange} />);
    await userEvent.click(screen.getByRole('switch', { name: 'Show the largest contributors' }));
    expect(onChange).toHaveBeenCalledWith(true);
  });
});
