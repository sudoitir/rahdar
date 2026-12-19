import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';

import { renderWithProviders } from '../../test/render.tsx';
import { AttentionList, type AttentionRow } from './AttentionList.tsx';

const row = (over: Partial<AttentionRow> = {}): AttentionRow => ({
  id: 'a',
  severity: 'critical',
  subject: 'Partitions offline',
  source: 'Kafka',
  words: '3 partitions of orders have no leader',
  since: 'since 11:58',
  open: { label: 'Open', to: '/clusters/c1/topology', search: { node: 'b3' } },
  ...over,
});

describe('AttentionList', () => {
  it('lists rows with severity words, source, sentence and when', () => {
    renderWithProviders(<AttentionList rows={[row()]} complete notes={[]} />);
    const list = screen.getByRole('list', { name: 'Needs attention' });
    const item = within(list).getByRole('listitem');
    for (const text of [
      'Critical',
      'Partitions offline',
      'Kafka',
      '3 partitions of orders have no leader',
      'since 11:58',
    ]) {
      expect(within(item).getByText(text)).toBeVisible();
    }
    expect(screen.getByText('1 item')).toBeVisible();
  });

  it('describes several items as most severe first', () => {
    renderWithProviders(
      <AttentionList rows={[row(), row({ id: 'b', severity: 'warning', subject: 'Backlog' })]} complete notes={[]} />,
    );
    expect(screen.getByText('2 items, most severe first')).toBeVisible();
    expect(screen.getByText('Warning')).toBeVisible();
  });

  it('names the subject in each Open link, which keeps its address and search', () => {
    renderWithProviders(<AttentionList rows={[row()]} complete notes={[]} />);
    const link = screen.getByRole('link', { name: 'Open Partitions offline' });
    expect(link).toHaveAttribute('href', '/clusters/c1/topology?node=b3');
  });

  it('keeps the Open column empty for a row without an action', () => {
    renderWithProviders(<AttentionList rows={[row({ open: null })]} complete notes={[]} />);
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
  });

  it('says nothing needs attention only when every source answered', () => {
    renderWithProviders(<AttentionList rows={[]} complete notes={[]} />);
    expect(screen.getByText('Nothing needs attention.')).toBeVisible();
    expect(screen.queryByText('1 item')).not.toBeInTheDocument();
  });

  it('says the list is incomplete, and why, when a source did not answer', () => {
    renderWithProviders(<AttentionList rows={[]} complete={false} notes={['Alerts did not answer within 1.5 s.']} />);
    expect(screen.getByText('Nothing reported needs attention, but this list is incomplete.')).toBeVisible();
    expect(screen.queryByText('Nothing needs attention.')).not.toBeInTheDocument();
    expect(
      within(screen.getByRole('list', { name: 'Not included' })).getByText('Alerts did not answer within 1.5 s.'),
    ).toBeVisible();
  });

  it('says how many are not shown', () => {
    renderWithProviders(<AttentionList rows={[row()]} more={3} complete notes={[]} />);
    expect(screen.getByText('and 3 more, not shown. The 1 most severe are listed.')).toBeVisible();
    expect(screen.getByText('4 items, most severe first')).toBeVisible();
  });

  it('announces new items politely once, and not on a refresh that adds none', () => {
    const { rerender } = renderWithProviders(<AttentionList rows={[row()]} complete notes={[]} />);
    const live = () => document.querySelector('[aria-live="polite"]');
    expect(live()).toHaveTextContent('');
    rerender(<AttentionList rows={[row(), row({ id: 'b', subject: 'Backlog' })]} complete notes={[]} />);
    expect(live()).toHaveTextContent('1 new item needs attention');
    rerender(<AttentionList rows={[row({ id: 'b', subject: 'Backlog' })]} complete notes={[]} />);
    expect(live()).toHaveTextContent('');
    rerender(
      <AttentionList
        rows={[row({ id: 'b', subject: 'Backlog' }), row({ id: 'c' }), row({ id: 'd' })]}
        complete
        notes={[]}
      />,
    );
    expect(live()).toHaveTextContent('2 new items need attention');
  });

  it('is busy while loading, with no rows and no claim', () => {
    renderWithProviders(<AttentionList rows={[]} complete loading notes={[]} />);
    expect(screen.getByText("Loading the cluster's overview")).toBeInTheDocument();
    expect(screen.queryByText('Nothing needs attention.')).not.toBeInTheDocument();
  });
});
