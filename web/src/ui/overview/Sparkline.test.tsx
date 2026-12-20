import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { renderWithProviders } from '../../test/render.tsx';
import { Sparkline } from './Sparkline.tsx';
import { sparkPaths } from './sparkPaths.ts';

const runs = (d: string) => d.split('M').filter(Boolean).length;

describe('Sparkline', () => {
  it('describes the whole reading as an image', () => {
    renderWithProviders(
      <Sparkline values={[1, 2, 3]} description="Messages added over the last hour: latest 3, rising" />,
    );
    expect(
      screen.getByRole('img', { name: 'Messages added over the last hour: latest 3, rising' }),
    ).toBeInTheDocument();
  });

  it('keeps a missing sample a gap, never a zero: the line breaks there', () => {
    const { line, dots } = sparkPaths([1, 2, null, 3, 4]);
    expect(runs(line)).toBe(2);
    expect(dots).toBe('');
  });

  it('draws a sample alone between gaps as a dot, so sparse samples still show', () => {
    const { line, dots } = sparkPaths([null, 100, null, null, 150, null, 182.5]);
    expect(line).toBe('');
    expect(runs(dots)).toBe(3);
  });

  it('draws a flat series across the middle', () => {
    const { line } = sparkPaths([5, 5, 5]);
    expect(line).toBe('M0.00 12.00L50.00 12.00L100.00 12.00');
  });

  it('draws nothing from fewer than two known samples, and says so', () => {
    renderWithProviders(<Sparkline values={[null, 3, null]} description="d" caption="last hour" />);
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
    expect(screen.getByText('Not enough samples for a trend')).toBeVisible();
  });

  it('runs a faint line along the floor under each stretch of missing samples', () => {
    const { gaps } = sparkPaths([1, null, null, 3, null]);
    expect(runs(gaps)).toBe(2);
  });

  it('says how many samples it has when some are missing', () => {
    renderWithProviders(<Sparkline values={[1, null, 3, 4]} description="d" caption="last hour" />);
    expect(screen.getByText('3 of 4 samples')).toBeVisible();
  });

  it('reads each interval with the arrow keys, from the latest, as a slider whose value is the reading', async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <Sparkline
        values={[1, null, 3]}
        description="Messages added."
        caption="last hour"
        readouts={['11:00 · 1 msg/s', '11:02 · no sample', '11:04 · 3 msg/s']}
      />,
    );
    await user.tab();
    const plot = screen.getByRole('slider', { name: 'Messages added.' });
    expect(plot).toHaveFocus();
    expect(plot).toHaveAttribute('aria-valuetext', '11:04 · 3 msg/s');
    expect(screen.getAllByText('11:04 · 3 msg/s').length).toBeGreaterThan(0);
    await user.keyboard('{ArrowLeft}');
    expect(plot).toHaveAttribute('aria-valuetext', '11:02 · no sample');
    expect(screen.getAllByText('11:02 · no sample').length).toBeGreaterThan(0);
    await user.keyboard('{Home}');
    expect(screen.getAllByText('11:00 · 1 msg/s').length).toBeGreaterThan(0);
    await user.tab();
    expect(screen.getByText('2 of 3 samples')).toBeVisible();
  });
});
