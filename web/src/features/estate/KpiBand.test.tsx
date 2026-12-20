import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { estateSeries, measure, metricSeries, overview, TOTALS } from './fixtures.ts';
import { KpiBand } from './KpiBand.tsx';
import type { SeriesRead } from './Trends.tsx';

const noHistory: SeriesRead = { data: undefined, isPending: true, error: null, refetch: () => {} };
const history = (backlogOver = {}) => ({
  data: estateSeries({
    metrics: [
      metricSeries('openbroker.enqueued', 'RATE'),
      metricSeries('openbroker.acknowledged', 'RATE'),
      metricSeries('openbroker.backlog', 'GAUGE', backlogOver),
    ],
  }),
  isPending: false,
  error: null,
  refetch: () => {},
});

function band(totals = TOTALS, read = noHistory) {
  renderWithProviders(<KpiBand overview={overview({ totals })} read={read} range="1h" />);
  return screen.getByRole('region', { name: 'Totals' });
}

describe('the KPI band', () => {
  it('shows seven tiles', () => {
    const totals = band();
    expect(
      within(totals)
        .getAllByRole('term')
        .map((t) => t.textContent),
    ).toEqual(['Clusters', 'Nodes reachable', 'Backlog', 'In flight', 'Consumers', 'Dead letters', 'Firing alerts']);
  });

  it('says Off, never a count, when alerting is off', () => {
    const totals = band({
      ...TOTALS,
      firingAlerts: {
        state: 'OFF',
        count: null,
        clusters: null,
        reason: 'Alerting is turned off in this installation.',
      },
    });
    expect(within(totals).getByText('Off')).toBeInTheDocument();
    expect(within(totals).queryByText(/firing/)).not.toBeInTheDocument();
  });

  it('says Withheld with its reason when the viewer may not read the alerts', () => {
    const totals = band({
      ...TOTALS,
      firingAlerts: { state: 'WITHHELD', count: null, clusters: null, reason: 'You may read none of these alerts.' },
    });
    expect(within(totals).getByText('Withheld')).toBeInTheDocument();
    expect(within(totals).getByText('You may read none of these alerts.')).toBeInTheDocument();
  });

  it('says Unavailable with the reason, never 0, for a total nobody could read', () => {
    const totals = band({
      ...TOTALS,
      consumers: measure(null, 'UNAVAILABLE', 'No cluster could be read.'),
    });
    expect(within(totals).getByText('Unavailable')).toBeInTheDocument();
    expect(within(totals).getByText('No cluster could be read.')).toBeInTheDocument();
  });

  it('says an estimate is one, with its reason, and names clusters left out of an exact figure', () => {
    const totals = band({
      ...TOTALS,
      backlog: measure(1_820_000, 'ESTIMATE', 'Kafka lag.'),
      inFlight: measure(6375, 'EXACT', 'Excludes 8 clusters whose system does not report messages in flight.'),
    });
    expect(within(totals).getByText(/^≈ 1\.8/)).toBeInTheDocument();
    expect(within(totals).getByText('Estimate: Kafka lag.')).toBeInTheDocument();
    expect(within(totals).getByRole('button', { name: /^Excludes 8 clusters/ })).toBeInTheDocument();
  });

  it('keeps a long caption to a few words and puts the full detail behind a button, in words', async () => {
    const detail =
      'events: 6 subscriptions report an estimated backlog; rabbit: 5 subscriptions report an estimated backlog.';
    const totals = band({
      ...TOTALS,
      backlog: measure(252_900, 'ESTIMATE', detail),
      deadLetters: measure(348, 'EXACT', 'Excludes 1 cluster whose system keeps no default dead-letter destinations.'),
    });
    const estimate = within(totals).getByRole('button', { name: /^Estimate: see why/ });
    expect(estimate).toHaveAccessibleName(`Estimate: see why: Estimate: ${detail}`);
    expect(within(totals).getByRole('button', { name: /^Excludes 1 cluster/ })).toBeInTheDocument();
    expect(within(totals).queryByText(detail)).not.toBeInTheDocument();
    await userEvent.click(estimate);
    expect(await screen.findByText(`Estimate: ${detail}`, { selector: 'p' })).toBeInTheDocument();
  });

  it('counts the clusters by health, in words', () => {
    const totals = band({
      ...TOTALS,
      clusters: 24,
      health: { ok: 21, degraded: 2, critical: 0, unknown: 0, unreachable: 1, needsAttention: 3 },
    });
    expect(within(totals).getByText('3 need attention · 21 healthy')).toBeInTheDocument();
    expect(within(totals).getByText('2 Degraded · 1 Unreachable')).toBeInTheDocument();
  });

  it('compares the backlog with the previous window only when both are at least 80% sampled', () => {
    const covered = band(TOTALS, history());
    expect(within(covered).getByText(/up 7% vs previous 1h/)).toBeInTheDocument();
  });

  it('drops the comparison below 80% coverage, and does not invent a change', () => {
    const totals = band(TOTALS, history({ previousCoverage: 0.79 }));
    expect(within(totals).queryByText(/vs previous/)).not.toBeInTheDocument();
  });
});
