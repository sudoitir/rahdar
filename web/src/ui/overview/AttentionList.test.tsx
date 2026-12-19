import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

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
    // One total: the header says how many of it are listed, never a second number.
    expect(screen.getByText('4 items, the 1 most severe listed')).toBeVisible();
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

  it('shows the seven most severe, and every listed row on "Show 5 more", keeping the focus on the toggle', async () => {
    const user = userEvent.setup();
    const rows = Array.from({ length: 12 }, (_, i) => row({ id: String(i), subject: `orders.queue-${i}` }));
    renderWithProviders(<AttentionList rows={rows} more={5} complete notes={[]} />);
    const list = screen.getByRole('list', { name: 'Needs attention' });
    expect(within(list).getAllByRole('listitem')).toHaveLength(7);
    expect(screen.queryByText(/and 5 more, not shown/)).toBeNull();
    expect(screen.getByText('17 items, the 12 most severe listed')).toBeVisible();
    const toggle = screen.getByRole('button', { name: 'Show 5 more' });
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    await user.click(toggle);
    expect(within(list).getAllByRole('listitem')).toHaveLength(12);
    expect(screen.getByText('and 5 more, not shown. The 12 most severe are listed.')).toBeVisible();
    expect(toggle).toHaveAccessibleName('Show the 7 most severe');
    expect(toggle).toHaveFocus();
    await user.keyboard('{Enter}');
    expect(within(list).getAllByRole('listitem')).toHaveLength(7);
  });

  it('keeps the whole subject for assistive technology when it is shortened in the middle', () => {
    const subject = 'orders.segment-01.segment-02.segment-03.queue-17';
    renderWithProviders(<AttentionList rows={[row({ subject })]} complete notes={[]} />);
    expect(screen.getByText(subject)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: `Open ${subject}` })).toBeInTheDocument();
  });

  it('shows items that say the same thing of the same subject once, with how many there are', () => {
    const same = row({ subject: 'rule-6', source: 'Alerts', words: 'Firing, value 2' });
    renderWithProviders(
      <AttentionList rows={[same, { ...same, id: 'b' }, { ...same, id: 'c' }, row({ id: 'd' })]} complete notes={[]} />,
    );
    const list = screen.getByRole('list', { name: 'Needs attention' });
    expect(within(list).getAllByRole('listitem')).toHaveLength(2);
    expect(within(list).getByText('×3')).toBeVisible();
    expect(screen.getByText('4 items, most severe first')).toBeVisible();
  });
});
