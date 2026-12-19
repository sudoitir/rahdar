import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { ActivityList, type ActivityRow } from './ActivityList.tsx';

const row = (over: Partial<ActivityRow> = {}): ActivityRow => ({
  id: 'a',
  at: '12:03',
  atTitle: '19 Dec 2026, 12:03 UTC',
  kind: 'Change',
  words: 'Purged orders.dlq',
  actor: 'maryam',
  outcome: { words: 'Succeeded', tone: 'neutral' },
  ...over,
});

describe('ActivityList', () => {
  it('lists rows in the order given with time, kind, sentence and actor', () => {
    renderWithProviders(
      <ActivityList
        rows={[row(), row({ id: 'b', at: '11:58', kind: 'Alert fired', words: 'Partitions offline', actor: null })]}
        notes={[]}
        links={[]}
      />,
    );
    const items = within(screen.getByRole('list', { name: 'Recent activity' })).getAllByRole('listitem');
    expect(items).toHaveLength(2);
    expect(items[0]).toHaveTextContent('12:03');
    expect(items[0]).toHaveTextContent('Change');
    expect(items[0]).toHaveTextContent('Purged orders.dlq');
    expect(items[0]).toHaveTextContent('by maryam');
    expect(items[1]).toHaveTextContent('Alert fired');
    expect(items[1]).not.toHaveTextContent('by');
  });

  it('gives the full date and time to assistive technology', () => {
    renderWithProviders(<ActivityList rows={[row()]} notes={[]} links={[]} />);
    expect(screen.getByText('19 Dec 2026, 12:03 UTC')).toBeInTheDocument();
  });

  it('puts a badge on a failure or a partly done change, and only the word on a success', () => {
    renderWithProviders(
      <ActivityList
        rows={[
          row({ id: 'f', outcome: { words: 'Failed', tone: 'danger' } }),
          row({ id: 'p', outcome: { words: 'Partly done', tone: 'warning' } }),
          row({ id: 's' }),
        ]}
        notes={[]}
        links={[]}
      />,
    );
    const [failed, partly, ok] = screen.getAllByRole('listitem');
    expect(failed.querySelector('[data-tone="danger"]')).toHaveTextContent('Failed');
    expect(partly.querySelector('[data-tone="warning"]')).toHaveTextContent('Partly done');
    expect(ok.querySelector('[data-tone]')).toBeNull();
    expect(ok).toHaveTextContent('Succeeded');
  });

  it('makes the sentence the link when the row opens somewhere', () => {
    renderWithProviders(
      <ActivityList
        rows={[row({ open: { label: 'Open', to: '/audit', search: { id: '1' } } })]}
        notes={[]}
        links={[]}
      />,
    );
    expect(screen.getByRole('link', { name: 'Purged orders.dlq' })).toHaveAttribute('href', '/audit?id=1');
  });

  it('says what would appear when there is no activity', () => {
    renderWithProviders(<ActivityList rows={[]} notes={[]} links={[]} />);
    expect(
      screen.getByText(
        'No recent activity. Console changes, alert firings and broker events on this cluster appear here.',
      ),
    ).toBeVisible();
    expect(screen.queryByRole('list', { name: 'Recent activity' })).not.toBeInTheDocument();
  });

  it('lists what could not be included and links to the whole history', () => {
    renderWithProviders(
      <ActivityList
        rows={[row()]}
        notes={['Broker events did not answer within 1.5 s.']}
        links={[
          { label: 'All changes in Audit', to: '/audit' },
          { label: 'All broker events', to: '/events' },
        ]}
      />,
    );
    expect(screen.getByText('Broker events did not answer within 1.5 s.')).toBeVisible();
    expect(screen.getByRole('link', { name: 'All changes in Audit' })).toHaveAttribute('href', '/audit');
    expect(screen.getByRole('link', { name: 'All broker events' })).toHaveAttribute('href', '/events');
  });

  it('says the list is incomplete, then why, instead of "No recent activity" when a source did not answer', () => {
    renderWithProviders(
      <ActivityList rows={[]} complete={false} notes={['Broker events could not be read.']} links={[]} />,
    );
    expect(screen.getByText('Recent activity is incomplete.')).toBeInTheDocument();
    expect(screen.queryByText(/No recent activity/)).not.toBeInTheDocument();
    expect(
      within(screen.getByRole('list', { name: 'Not included' })).getByText('Broker events could not be read.'),
    ).toBeInTheDocument();
  });
});
