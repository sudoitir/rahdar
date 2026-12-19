import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { HealthSummary } from './HealthSummary.tsx';

const base = {
  verdict: 'Degraded',
  tone: 'warning',
  facts: ['5 of 6 nodes answered', 'degraded since 11:52 (first seen)'],
  notes: [],
} as const;

describe('HealthSummary', () => {
  it('says the verdict in words with its facts, in a region named Health', () => {
    renderWithProviders(<HealthSummary {...base} />);
    const region = screen.getByRole('region', { name: 'Health' });
    expect(within(region).getByText('Degraded')).toBeVisible();
    expect(within(region).getByText('5 of 6 nodes answered · degraded since 11:52 (first seen)')).toBeVisible();
  });

  it('lists the notes under Why, and says "and N more" as plain text, not a link', () => {
    renderWithProviders(
      <HealthSummary {...base} notes={['broker-3 did not answer: connection refused']} notesMore={2} />,
    );
    expect(
      within(screen.getByRole('list', { name: 'Why' })).getByText('broker-3 did not answer: connection refused'),
    ).toBeVisible();
    expect(screen.getByText('and 2 more')).toBeVisible();
    expect(screen.queryByRole('link', { name: /more/ })).not.toBeInTheDocument();
  });

  it('offers at most one action', () => {
    renderWithProviders(<HealthSummary {...base} action={{ label: 'Open Topology', to: '/clusters/c1/topology' }} />);
    const link = screen.getByRole('link', { name: 'Open Topology' });
    expect(link).toHaveAttribute('href', '/clusters/c1/topology');
    expect(screen.getAllByRole('link')).toHaveLength(1);
  });

  it('shows the freshness sentence only when given one', () => {
    const { rerender } = renderWithProviders(<HealthSummary {...base} freshness="Figures last read 4 min ago." />);
    expect(screen.getByText('Figures last read 4 min ago.')).toBeVisible();
    rerender(<HealthSummary {...base} />);
    expect(screen.queryByText(/last read/)).not.toBeInTheDocument();
  });

  it('keeps the verdict, and only the verdict, in a polite live region that changes only with the verdict', () => {
    const { rerender } = renderWithProviders(<HealthSummary {...base} />);
    const live = screen.getByText('Degraded').closest('[aria-live]');
    expect(live).toHaveAttribute('aria-live', 'polite');
    expect(live).toHaveTextContent(/^Degraded$/);
    // A refresh with other facts leaves the announced text and its node alone.
    rerender(<HealthSummary {...base} facts={['4 of 6 nodes answered']} />);
    expect(screen.getByText('Degraded').closest('[aria-live]')).toBe(live);
    expect(live).toHaveTextContent(/^Degraded$/);
    rerender(<HealthSummary {...base} verdict="Critical" tone="danger" />);
    expect(live).toHaveTextContent(/^Critical$/);
  });

  it('is busy and names what loads while loading, with no verdict', () => {
    renderWithProviders(<HealthSummary {...base} loading />);
    expect(screen.getByRole('heading', { level: 2, name: 'Health' })).toBeInTheDocument();
    expect(screen.getByText("Loading the cluster's overview")).toBeInTheDocument();
    expect(screen.queryByText('Degraded')).not.toBeInTheDocument();
  });

  it('takes another title and heading level', () => {
    renderWithProviders(<HealthSummary {...base} title="Review" headingLevel={3} />);
    expect(screen.getByRole('heading', { level: 3, name: 'Review' })).toBeInTheDocument();
  });

  it('shows the open items as their own marker beside the verdict, so a healthy verdict never reads as all-clear', () => {
    renderWithProviders(
      <HealthSummary
        {...base}
        verdict="Healthy"
        verdictLabel="Cluster"
        tone="neutral"
        attention={[
          { severity: 'critical', count: 3, atLeast: false },
          { severity: 'warning', count: 2, atLeast: true },
        ]}
      />,
    );
    const region = screen.getByRole('region', { name: 'Health' });
    const terms = within(region)
      .getAllByRole('term')
      .map((term) => term.textContent);
    expect(terms).toEqual(['Cluster', 'Open items']);
    const definitions = within(region)
      .getAllByRole('definition')
      .map((value) => value.textContent);
    expect(definitions).toEqual(['Healthy', '3 criticalat least 2 warning']);
    expect(within(region).getByText('3 critical')).toBeVisible();
    expect(within(region).getByText('at least 2 warning')).toBeVisible();
  });

  it('says None for an empty list that is complete, and nothing for an incomplete one', () => {
    const { rerender } = renderWithProviders(<HealthSummary {...base} verdictLabel="Cluster" attention={[]} />);
    expect(screen.getByText('None')).toBeVisible();
    rerender(<HealthSummary {...base} verdictLabel="Cluster" attention={null} />);
    expect(screen.queryByText('Open items')).not.toBeInTheDocument();
  });
});
