import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';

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

  it('draws nothing from fewer than two known samples', () => {
    renderWithProviders(<Sparkline values={[null, 3, null]} description="d" />);
    expect(screen.queryByRole('img')).not.toBeInTheDocument();
  });
});
