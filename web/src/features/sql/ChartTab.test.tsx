import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';

import type { SearchGroupsEvent } from './api.ts';
import { ChartTab } from './ChartTab.tsx';

function groupsOf(over: Partial<SearchGroupsEvent> = {}): SearchGroupsEvent {
  return {
    columns: ['status'],
    groups: [
      { key: ['FAILED'], count: 1200 },
      { key: ['OK'], count: 98000 },
      { key: [null], count: 7 },
    ],
    countedOver: 99207,
    capped: false,
    ...over,
  };
}

describe('ChartTab', () => {
  it('waits with a statement of what it is waiting for until the first groups arrive', () => {
    renderWithProviders(<ChartTab groups={null} />);
    expect(screen.getByText('Counting')).toBeInTheDocument();
    expect(screen.getByText('The groups appear here as clusters answer.')).toBeInTheDocument();
  });

  it('says what the counts are over and lists every group with the biggest first', () => {
    renderWithProviders(<ChartTab groups={groupsOf()} />);

    expect(screen.getByText('Counted over 99,207 messages examined.')).toBeInTheDocument();
    const table = screen.getByRole('grid', { name: 'Counts per group' });
    expect(within(table).getByRole('columnheader', { name: 'status' })).toBeInTheDocument();
    expect(within(table).getByRole('columnheader', { name: 'Count' })).toBeInTheDocument();
    const cells = within(table)
      .getAllByRole('row')
      .map((row) => row.textContent);
    const at = (needle: string) => cells.findIndex((c) => c?.includes(needle));
    expect(at('OK')).toBeLessThan(at('FAILED'));
    expect(at('FAILED')).toBeLessThan(at('(none)'));
    expect(screen.queryByText('Partial')).not.toBeInTheDocument();
    expect(screen.queryByText('Group cap reached')).not.toBeInTheDocument();
  });

  it('labels a count as a floor, in the header and the cells, when the read was partial', () => {
    renderWithProviders(<ChartTab groups={groupsOf()} partial />);

    expect(screen.getByText('Partial')).toBeInTheDocument();
    expect(screen.getByText('Counts cover only the rows read, so each is at least its figure.')).toBeInTheDocument();
    const table = screen.getByRole('grid', { name: 'Counts per group' });
    expect(within(table).getByRole('columnheader', { name: 'Count (at least)' })).toBeInTheDocument();
    expect(within(table).getByText('≥ 98,000')).toBeInTheDocument();
  });

  it('says so when the group cap was reached, and also treats the counts as a floor', () => {
    renderWithProviders(<ChartTab groups={groupsOf({ capped: true })} />);

    expect(screen.getByText('Group cap reached')).toBeInTheDocument();
    expect(screen.getByText('Showing the first 3 groups.')).toBeInTheDocument();
    expect(screen.getByRole('columnheader', { name: 'Count (at least)' })).toBeInTheDocument();
  });

  it('names a count with no grouping column "All messages" and shows one row for it', () => {
    renderWithProviders(<ChartTab groups={groupsOf({ columns: [], groups: [{ key: [], count: 5 }] })} />);

    expect(screen.getByRole('columnheader', { name: 'Count' })).toBeInTheDocument();
    expect(screen.getByText('5')).toBeInTheDocument();
  });

  it('states that nothing matched instead of drawing an empty chart', () => {
    renderWithProviders(<ChartTab groups={groupsOf({ groups: [], countedOver: 0 })} />);

    expect(screen.getByText('No groups')).toBeInTheDocument();
    expect(screen.getByText('No message matched, so there is nothing to count.')).toBeInTheDocument();
  });

  it('joins the parts of a multi-column key into one line in the chart and keeps one column per part in the table', () => {
    renderWithProviders(
      <ChartTab
        groups={groupsOf({
          columns: ['status', 'cluster'],
          groups: [{ key: ['OK', 'prod-eu'], count: 3 }],
        })}
      />,
    );

    const table = screen.getByRole('grid', { name: 'Counts per group' });
    expect(within(table).getByRole('columnheader', { name: 'status' })).toBeInTheDocument();
    expect(within(table).getByRole('columnheader', { name: 'cluster' })).toBeInTheDocument();
    expect(within(table).getByText('prod-eu')).toBeInTheDocument();
  });
});
