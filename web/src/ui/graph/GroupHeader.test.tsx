import { describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { countsOf } from './state.ts';
import { GroupHeader } from './GroupHeader.tsx';

const group = {
  id: 'rack:c',
  kind: 'rack',
  label: 'Rack az-c',
  tone: 'danger',
  words: '1 broker down',
  quorum: null,
} as const;
const counts = countsOf([
  ...Array.from({ length: 18 }, () => ({ mark: null, tone: 'ok' as const })),
  { mark: null, tone: 'warn' as const },
  { mark: null, tone: 'danger' as const },
]);

function draw(open: boolean, onToggle = vi.fn(), over = {}) {
  renderWithProviders(
    <GroupHeader
      group={{ ...group, ...over }}
      counts={counts}
      nodeCount={20}
      open={open}
      controls="x"
      labelId="l"
      onToggle={onToggle}
    />,
  );
  return onToggle;
}

describe('GroupHeader', () => {
  it('states its tone in words, its aggregate by state and its own words', () => {
    draw(true);
    expect(screen.getByText('Critical')).toBeInTheDocument();
    expect(screen.getByText('18 serving, 1 out of sync, 1 down')).toBeInTheDocument();
    expect(screen.getByText('1 broker down')).toBeInTheDocument();
    expect(screen.getByText('Rack az-c')).toBeInTheDocument();
  });

  it('does not call a store with one node a pair, nor say its serving count twice', () => {
    renderWithProviders(
      <GroupHeader
        group={{ id: 'store:a', kind: 'pair', label: 'Broker', tone: 'ok', words: '1 of 1 node serving', quorum: null }}
        counts={countsOf([{ mark: null, tone: 'ok' }])}
        nodeCount={1}
        open
        controls="x"
        labelId="l"
        onToggle={vi.fn()}
      />,
    );
    expect(screen.queryByText('pair')).toBeNull();
    expect(screen.getAllByText(/1 of 1/)).toHaveLength(1);
  });

  it('names a healthy group by its count alone, and a collapsed one adds how many nodes it holds', () => {
    draw(false, vi.fn(), { tone: 'ok', words: null });
    expect(screen.queryByText('Healthy')).toBeNull();
    expect(screen.getByText('· 20 nodes')).toBeInTheDocument();
  });

  it('says brokers outside the cluster are outside it, and counts the ones no link reports as not linked', () => {
    renderWithProviders(
      <GroupHeader
        group={{ ...group, kind: 'external', label: 'Other brokers', tone: 'unknown', words: null }}
        counts={countsOf([{ mark: null, tone: 'unknown' }])}
        nodeCount={1}
        open
        controls="x"
        labelId="l"
        onToggle={vi.fn()}
      />,
    );
    expect(screen.getByText('Outside this cluster')).toBeInTheDocument();
    expect(screen.getByText('1 not linked')).toBeInTheDocument();
    expect(screen.queryByText('Not fully read')).toBeNull();
  });

  it('says how many nodes a collapsed group holds, on a button that says it is collapsed', async () => {
    const onToggle = draw(false);
    const button = screen.getByRole('button', { name: /Show 20 nodes in Rack az-c/ });
    expect(button).toHaveAttribute('aria-expanded', 'false');
    await userEvent.click(button);
    expect(onToggle).toHaveBeenCalledOnce();
  });

  it('says it is open when it is', () => {
    draw(true);
    expect(screen.getByRole('button', { name: /^Collapse Rack az-c$/ })).toHaveAttribute('aria-expanded', 'true');
  });

  it('says the verdict once, and fills the lines kept for words with its quiet facts when it has none', () => {
    renderWithProviders(
      <GroupHeader
        group={{ ...group, words: null, tone: 'warn' }}
        counts={counts}
        nodeCount={20}
        open
        controls="x"
        labelId="l"
        summary={['Busiest kafka-c07 · Disk used 69%', 'Version 3.7.0']}
        onToggle={vi.fn()}
      />,
    );
    expect(screen.getAllByText('Degraded')).toHaveLength(1);
    expect(screen.getByText('Busiest kafka-c07 · Disk used 69%')).toBeInTheDocument();
    expect(screen.getByText('Version 3.7.0')).toBeInTheDocument();
  });

  it('shows only the first fact when collapsed, and its own words instead of facts when it has them', () => {
    const { unmount } = renderWithProviders(
      <GroupHeader
        group={{ ...group, words: null, tone: 'ok' }}
        counts={counts}
        nodeCount={20}
        open={false}
        controls="x"
        labelId="l"
        summary={['Busiest kafka-c07 · Disk used 69%', 'Version 3.7.0']}
        onToggle={vi.fn()}
      />,
    );
    expect(screen.getByText('Busiest kafka-c07 · Disk used 69%')).toBeInTheDocument();
    expect(screen.queryByText('Version 3.7.0')).toBeNull();
    unmount();
    draw(true);
    expect(screen.getByText('1 broker down')).toBeInTheDocument();
  });

  it('never cuts the kind word, and drops it where the label says it', () => {
    draw(true, vi.fn(), { kind: 'pair', label: 'orders pair' });
    expect(screen.queryByText('pair')).toBeNull();
  });
});
