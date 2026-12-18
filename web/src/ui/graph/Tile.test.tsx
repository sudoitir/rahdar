import { describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { measure, node } from '../../test/topologyGraphs.ts';
import { Tile } from './Tile.tsx';

const alpha = node({
  id: 'a1',
  name: 'alpha',
  role: 'Primary',
  mark: 'live',
  state: 'Live, serving',
  measures: [measure({ key: 'disk', label: 'Disk used', value: 0.42, unit: 'ratio' })],
});

function draw(over: Partial<Parameters<typeof Tile>[0]> = {}) {
  const onSelect = vi.fn();
  renderWithProviders(
    <Tile node={alpha} tier="full" figure={alpha.measures[0]} selected={false} tabStop onSelect={onSelect} {...over} />,
  );
  return onSelect;
}

describe('Tile', () => {
  it('is one button that names the node, its state in words and its role', () => {
    draw();
    expect(screen.getByRole('button', { name: /^alpha\s*Live, serving\s*Primary/ })).toBeInTheDocument();
  });

  it.each(['full', 'compact', 'cell'] as const)(
    'keeps the name, the state and the role for a reader at tier %s',
    (tier) => {
      draw({ tier });
      const tile = screen.getByRole('button');
      expect(tile).toHaveTextContent('alpha');
      expect(tile).toHaveTextContent('Live, serving');
      expect(tile).toHaveTextContent('Primary');
      expect(tile).toHaveAttribute('data-tier', tier);
    },
  );

  it('states the one load figure as a labelled number', () => {
    draw();
    expect(screen.getByText('Disk used')).toBeInTheDocument();
    expect(screen.getByText('42%')).toBeInTheDocument();
  });

  it('says it has no figure rather than showing zero', () => {
    draw({ figure: null });
    expect(screen.getByText('No load figures reported')).toBeInTheDocument();
  });

  it('writes a word beside a cell whose node is not serving', () => {
    const down = node({ id: 'd', name: 'beta', mark: 'down', tone: 'danger', state: 'Not answering' });
    renderWithProviders(<Tile node={down} tier="cell" figure={null} selected={false} tabStop onSelect={vi.fn()} />);
    expect(screen.getByText('down')).toBeInTheDocument();
  });

  it('is the one tab stop only when it is told so, and says whether it is chosen', () => {
    draw({ tabStop: false, selected: true });
    const tile = screen.getByRole('button');
    expect(tile).toHaveAttribute('tabindex', '-1');
    expect(tile).toHaveAttribute('aria-pressed', 'true');
  });

  it('chooses its node on a click, and says whether a key did it', async () => {
    const onSelect = draw();
    await userEvent.click(screen.getByRole('button'));
    expect(onSelect).toHaveBeenLastCalledWith('a1', false);
    screen.getByRole('button').focus();
    await userEvent.keyboard('{Enter}');
    expect(onSelect).toHaveBeenLastCalledWith('a1', true);
  });
});
